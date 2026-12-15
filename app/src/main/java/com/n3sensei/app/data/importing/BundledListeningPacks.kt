package com.n3sensei.app.data.importing

import android.content.Context
import android.util.Log
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningPackInfo
import com.n3sensei.app.domain.repository.ListeningArchiveInstaller
import com.n3sensei.app.domain.repository.ListeningArchiveSource
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningImportReport
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Installs the listening packs shipped in the APK (assets/listening-packs/) without the learner doing anything: at
 * start, each bundled pack that is not installed, older on the device, or installed with files now missing is
 * installed through the normal archive installer (every check, one transaction, learner history kept). A pack
 * already up to date costs one read of its manifest. A pack the build refuses (a test pack on a release build) or
 * that fails its checks changes nothing.
 */
class BundledListeningPacks(
    private val context: Context,
    private val installer: ListeningArchiveInstaller,
    private val content: ListeningContentRepository,
) {
    /** Tests turn this off so they see only the content they set up (like the bundled vocabulary packs). */
    internal var enabled: Boolean = true

    data class Head(val packId: String, val contentVersion: Int, val mockAudio: Boolean)

    suspend fun sync(): List<ListeningImportReport> {
        if (!enabled) return emptyList()
        val out = mutableListOf<ListeningImportReport>()
        for (name in runCatching { installer.bundledArchives() }.getOrDefault(emptyList())) {
            val head = withContext(Dispatchers.IO) { head(name) } ?: continue
            // Mock-tone audio is never installed on its own: such a QA pack is installed by hand from the Listening screen.
            if (head.mockAudio) continue
            val installed = content.pack(head.packId)
            val repair = installed != null && installed.contentVersion == head.contentVersion && filesMissing(head.packId)
            if (installed != null && installed.contentVersion >= head.contentVersion && !repair) continue
            val report = runCatching { installer.install(ListeningArchiveSource.Bundled(name)) }.getOrNull() ?: continue
            Log.i(TAG, "bundled $name: ${report.outcome} (${report.packId} v${report.contentVersion}, was v${report.previousVersion})")
            out += report
        }
        return out
    }

    private suspend fun filesMissing(packId: String): Boolean =
        content.lessons(ListeningLessonFilter(packId = packId, scope = LessonScope.ALL)).any { s ->
            content.lesson(s.id)?.let { content.missingMedia(it).isNotEmpty() } == true
        }

    /**
     * packId and contentVersion from the archive's manifest.json (its first entry), and whether pack.json's generator
     * is the mock provider; audio and pictures are not read. The installer checks everything again.
     */
    private fun head(name: String): Head? = runCatching {
        ZipInputStream(context.assets.open("${AndroidListeningArchiveInstaller.BUNDLED_DIR}/$name").buffered()).use { zip ->
            val first = zip.nextEntry ?: return null
            if (first.name != "manifest.json") return null
            val m = Json.parseToJsonElement(read(zip)).jsonObject
            var mock: Boolean? = null
            while (mock == null) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "pack.json") {
                    val pack = Json.parseToJsonElement(read(zip)).jsonObject.getValue("pack").jsonObject
                    mock = ListeningPackInfo.mockGenerator(pack["generator"]?.toString().orEmpty())
                }
            }
            Head(m.getValue("packId").jsonPrimitive.content, m.getValue("contentVersion").jsonPrimitive.int, mock ?: return null)
        }
    }.getOrNull()

    private fun read(zip: ZipInputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            require(out.size() <= MAX_JSON_BYTES) { "json entry too large" }
        }
        return out.toByteArray().decodeToString()
    }

    companion object {
        const val TAG = "N3ListeningPacks"
        private const val MAX_JSON_BYTES = 16 * 1024 * 1024
    }
}
