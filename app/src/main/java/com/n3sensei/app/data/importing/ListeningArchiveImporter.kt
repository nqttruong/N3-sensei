package com.n3sensei.app.data.importing

import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.validation.ListeningIssue
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode
import com.n3sensei.app.domain.listening.validation.ListeningSeverity
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningImportOptions
import com.n3sensei.app.domain.repository.ListeningImportProgress
import com.n3sensei.app.domain.repository.ListeningImportReport
import com.n3sensei.app.domain.repository.ListeningPackInstaller
import com.n3sensei.app.domain.repository.ListeningPackSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Installs a listening content pack archive (.n3lpack, docs/listening/listening-archive.schema.json).
 * Pure JVM (no Android types): unit-tested on the JVM, wrapped by [AndroidListeningArchiveInstaller].
 *
 * Storage, all under [baseDir] (the app's private files):
 * - `staging/<random>/`: one import being unpacked; deleted on any failure and at the next start;
 * - `packs/<packId>/<contentVersion>-<random>/`: the files of an installed pack version.
 *
 * Steps (any failure: staging deleted, nothing else changed):
 * 1. unzip into staging with [SafeZipExtractor] (path checks, size and entry limits);
 * 2. manifest: format, archiveVersion, packFormatVersion; production (test packs only when
 *    [allowTestPacks], i.e. debug builds); every file listed is present with the listed size and
 *    SHA-256 and no unlisted file exists;
 * 3. pack.json parsed: same pack id and content version as the manifest; every audio file / picture it
 *    references is in the archive with the SHA-256 and size pack.json declares and passes
 *    [ListeningMediaCheck] (signature, Opus header, duration);
 * 4. same or older version already installed: stop (UP_TO_DATE / OLDER_VERSION) unless allowed;
 * 5. staging renamed to its final directory (same file system: one atomic rename);
 * 6. pack.json imported by [ListeningPackInstaller] in ONE Room transaction (production packs must have
 *    only APPROVED lessons). Failure: the new directory is deleted, the previous version's rows and
 *    files are untouched. Success: the previous version's directory is deleted.
 *
 * A crash between 5 and 6 leaves a directory no pack points to: [cleanUp] (run before each import)
 * removes it. Learner data is never touched (see [ListeningPackImporter]).
 */
class ListeningArchiveImporter(
    private val baseDir: File,
    private val packInstaller: ListeningPackInstaller,
    private val content: ListeningContentRepository,
    private val allowTestPacks: Boolean,
    private val limits: SafeZipExtractor.Limits = SafeZipExtractor.Limits(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val stagingRoot get() = File(baseDir, "staging")
    private val packsRoot get() = File(baseDir, "packs")

    suspend fun install(
        open: () -> InputStream,
        totalBytes: Long?,
        allowSameOrOlderVersion: Boolean = false,
        onProgress: (ListeningImportProgress) -> Unit = {},
    ): ListeningImportReport = mutex.withLock {
        withContext(io) { cleanUpLocked() }
        val staging = File(stagingRoot, UUID.randomUUID().toString())
        var keepStaging = false
        try {
            onProgress(ListeningImportProgress(ListeningImportProgress.Stage.READING, 0, totalBytes))
            val prepared = withContext(io) { prepare(open, totalBytes, staging, onProgress) }
            if (prepared is Prepared.Failed) return@withLock failed(prepared.issues, prepared.packId, prepared.version)
            prepared as Prepared.Ok

            val installed = content.pack(prepared.packId)
            fun report(outcome: ListeningImportReport.Outcome) =
                ListeningImportReport(outcome, prepared.packId, prepared.version, installed?.contentVersion, emptyList())
            if (installed != null && !allowSameOrOlderVersion) {
                if (prepared.version == installed.contentVersion) {
                    // Installing the same archive again repairs it: files deleted or damaged since are copied back.
                    val restored = if (installed.storage == PackStorage.FILE) withContext(io) { restoreFiles(staging, File(installed.rootPath)) } else 0
                    return@withLock report(if (restored > 0) ListeningImportReport.Outcome.REPAIRED else ListeningImportReport.Outcome.UP_TO_DATE)
                }
                if (prepared.version < installed.contentVersion) return@withLock report(ListeningImportReport.Outcome.OLDER_VERSION)
            }

            onProgress(ListeningImportProgress(ListeningImportProgress.Stage.SAVING, totalBytes ?: 0, totalBytes))
            val target = File(File(packsRoot, prepared.packId), "${prepared.version}-${UUID.randomUUID().toString().take(8)}")
            try {
                withContext(io) {
                    target.parentFile!!.mkdirs()
                    Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                }
            } catch (e: IOException) {
                return@withLock failed(listOf(issue(ListeningIssueCode.STORAGE_ERROR, "", e.message)), prepared.packId, prepared.version)
            }
            keepStaging = true // moved: [target] is now the one to clean on failure
            val result = try {
                packInstaller.import(
                    prepared.packJson,
                    ListeningPackSource(PackStorage.FILE, target.absolutePath),
                    ListeningImportOptions(requireApproved = prepared.production, allowSameOrOlderVersion = allowSameOrOlderVersion),
                )
            } catch (e: Exception) {
                ListeningImportReport(ListeningImportReport.Outcome.FAILED, prepared.packId, prepared.version, installed?.contentVersion, emptyList(), databaseError = e.javaClass.simpleName + ": " + e.message)
            }
            withContext(io) {
                if (result.outcome == ListeningImportReport.Outcome.IMPORTED) {
                    // The old version's files: only once the new rows are committed.
                    installed?.takeIf { it.storage == PackStorage.FILE }?.let { old -> deleteIfOurs(File(old.rootPath), keep = target) }
                } else {
                    target.deleteRecursively()
                }
            }
            result
        } finally {
            if (!keepStaging) withContext(io) { staging.deleteRecursively() }
        }
    }

    /**
     * Same version again: when the archive's pack.json is the installed one (byte for byte), copies each of its
     * files that is missing or of another size in [installed]; returns how many. A different pack.json under the
     * same version is left alone (its files might not match the stored rows).
     */
    private fun restoreFiles(staging: File, installed: File): Int {
        val packJson = File(installed, "pack.json")
        if (!installed.isDirectory || !packJson.isFile || !packJson.readBytes().contentEquals(File(staging, "pack.json").readBytes())) return 0
        var restored = 0
        staging.walkTopDown().filter { it.isFile }.forEach { src ->
            val rel = src.relativeTo(staging).path
            val dst = File(installed, rel)
            if (!dst.canonicalPath.startsWith(installed.canonicalPath + File.separator)) return@forEach
            if (dst.isFile && dst.length() == src.length()) return@forEach
            dst.parentFile?.mkdirs()
            val tmp = File(dst.parentFile, dst.name + ".restore")
            src.copyTo(tmp, overwrite = true)
            Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            restored++
        }
        return restored
    }

    /** Removes interrupted imports and pack directories no installed pack points to. */
    suspend fun cleanUp() = mutex.withLock { withContext(io) { cleanUpLocked() } }

    private suspend fun cleanUpLocked() {
        stagingRoot.listFiles()?.forEach { it.deleteRecursively() }
        val live = content.observePacks().first().filter { it.storage == PackStorage.FILE }.map { File(it.rootPath).canonicalPath }.toSet()
        packsRoot.listFiles()?.forEach { packDir ->
            packDir.listFiles()?.forEach { version -> if (version.canonicalPath !in live) version.deleteRecursively() }
            if (packDir.list()?.isEmpty() == true) packDir.delete()
        }
    }

    private fun deleteIfOurs(dir: File, keep: File) {
        val root = packsRoot.canonicalPath + File.separator
        val path = dir.canonicalPath
        if (path.startsWith(root) && path != keep.canonicalPath) dir.deleteRecursively()
    }

    private sealed interface Prepared {
        data class Ok(val packId: String, val version: Int, val production: Boolean, val packJson: String) : Prepared

        data class Failed(val issues: List<ListeningIssue>, val packId: String? = null, val version: Int? = null) : Prepared
    }

    private fun prepare(open: () -> InputStream, totalBytes: Long?, staging: File, onProgress: (ListeningImportProgress) -> Unit): Prepared {
        if (!staging.mkdirs()) return Prepared.Failed(listOf(issue(ListeningIssueCode.STORAGE_ERROR, "", "cannot create the staging directory")))
        val extracted = try {
            open().use { input ->
                SafeZipExtractor(limits).extract(input, staging) { done ->
                    onProgress(ListeningImportProgress(ListeningImportProgress.Stage.READING, done, totalBytes))
                }
            }
        } catch (e: IOException) {
            return Prepared.Failed(listOf(issue(ListeningIssueCode.STORAGE_ERROR, "", e.message)))
        } catch (e: SecurityException) {
            return Prepared.Failed(listOf(issue(ListeningIssueCode.STORAGE_ERROR, "", e.message)))
        }
        if (extracted is SafeZipExtractor.Result.Failed) {
            val code = when (extracted.code) {
                SafeZipExtractor.Code.NOT_A_ZIP -> ListeningIssueCode.NOT_A_ZIP
                SafeZipExtractor.Code.UNSAFE_PATH -> ListeningIssueCode.UNSAFE_PATH
                SafeZipExtractor.Code.UNEXPECTED_FILE -> ListeningIssueCode.UNEXPECTED_FILE
                SafeZipExtractor.Code.DUPLICATE_ENTRY -> ListeningIssueCode.DUPLICATE_ENTRY
                SafeZipExtractor.Code.TOO_MANY_FILES -> ListeningIssueCode.TOO_MANY_FILES
                SafeZipExtractor.Code.TOO_LARGE -> ListeningIssueCode.TOO_LARGE
                SafeZipExtractor.Code.STORAGE_ERROR -> ListeningIssueCode.STORAGE_ERROR
            }
            return Prepared.Failed(listOf(issue(code, extracted.name ?: "", extracted.detail)))
        }
        val files = (extracted as SafeZipExtractor.Result.Ok).files
        onProgress(ListeningImportProgress(ListeningImportProgress.Stage.VERIFYING, totalBytes ?: 0, totalBytes))

        // Manifest
        if ("manifest.json" !in files) return Prepared.Failed(listOf(issue(ListeningIssueCode.MISSING_MANIFEST, "manifest.json")))
        val manifest = try {
            json.decodeFromString(ArchiveManifest.serializer(), File(staging, "manifest.json").readText(Charsets.UTF_8))
        } catch (e: SerializationException) {
            return Prepared.Failed(listOf(issue(ListeningIssueCode.INVALID_MANIFEST, "manifest.json", e.message)))
        } catch (e: IllegalArgumentException) {
            return Prepared.Failed(listOf(issue(ListeningIssueCode.INVALID_MANIFEST, "manifest.json", e.message)))
        }
        val id = manifest.packId
        val version = manifest.contentVersion
        fun fail(vararg issues: ListeningIssue) = Prepared.Failed(issues.toList(), id, version)
        if (manifest.format != ARCHIVE_FORMAT) return fail(issue(ListeningIssueCode.INVALID_MANIFEST, "format", manifest.format))
        if (manifest.archiveVersion != ARCHIVE_VERSION) return fail(issue(ListeningIssueCode.UNSUPPORTED_ARCHIVE_VERSION, "archiveVersion", manifest.archiveVersion.toString()))
        if (manifest.packFormatVersion != ListeningPackParser.FORMAT_VERSION) {
            return fail(issue(ListeningIssueCode.UNSUPPORTED_FORMAT, "packFormatVersion", manifest.packFormatVersion.toString()))
        }
        if (!PACK_ID.matches(id) || version < 1) return fail(issue(ListeningIssueCode.INVALID_MANIFEST, "packId", id))
        if (!manifest.production && !allowTestPacks) return fail(issue(ListeningIssueCode.TEST_PACK_REFUSED, "production"))

        val problems = mutableListOf<ListeningIssue>()
        val listed = HashMap<String, ManifestFile>()
        for (f in manifest.files) {
            if (!SafeZipExtractor.allowedName(f.path) || f.path == "manifest.json") problems += issue(ListeningIssueCode.INVALID_MANIFEST, "files", f.path)
            else if (listed.put(f.path, f) != null) problems += issue(ListeningIssueCode.INVALID_MANIFEST, "files", "${f.path} listed twice")
        }
        if ("pack.json" !in listed) problems += issue(ListeningIssueCode.INVALID_MANIFEST, "files", "pack.json not listed")
        for ((path, f) in listed) {
            val got = files[path]
            when {
                got == null -> problems += issue(ListeningIssueCode.MISSING_FILE, path)
                got.bytes != f.bytes -> problems += issue(ListeningIssueCode.SIZE_MISMATCH, path, "${got.bytes} ≠ ${f.bytes}")
                got.sha256 != f.sha256.lowercase() -> problems += issue(ListeningIssueCode.CHECKSUM_MISMATCH, path)
            }
        }
        (files.keys - listed.keys - "manifest.json").sorted().forEach { problems += issue(ListeningIssueCode.UNLISTED_FILE, it) }
        if (problems.isNotEmpty()) return Prepared.Failed(problems, id, version)

        // pack.json and the media it references
        val packJson = File(staging, "pack.json").readText(Charsets.UTF_8)
        val parsed = ListeningPackParser.parse(packJson)
        val draft = parsed.draft ?: return Prepared.Failed(parsed.issues, id, version)
        if (draft.info.id != id || draft.info.contentVersion != version) {
            return fail(issue(ListeningIssueCode.MANIFEST_PACK_MISMATCH, "pack", "${draft.info.id} v${draft.info.contentVersion} ≠ $id v$version"))
        }
        val checked = HashSet<String>()
        for (lesson in draft.lessons) {
            for (audio in lesson.audio) {
                val entry = files[audio.path]
                val where = "${lesson.id}/${audio.path}"
                when {
                    entry == null -> problems += issue(ListeningIssueCode.AUDIO_NOT_IN_ARCHIVE, where)
                    entry.sha256 != audio.sha256 -> problems += issue(ListeningIssueCode.CHECKSUM_MISMATCH, where, "differs from pack.json")
                    entry.bytes != audio.bytes -> problems += issue(ListeningIssueCode.SIZE_MISMATCH, where, "differs from pack.json")
                    checked.add(audio.path) -> (ListeningMediaCheck.audio(File(staging, audio.path), audio.durationMs) as? ListeningMediaCheck.Result.Bad)
                        ?.let { problems += issue(ListeningIssueCode.INCOMPATIBLE_AUDIO, where, it.reason) }
                }
            }
            for (image in lesson.images) {
                val entry = files[image.path]
                val where = "${lesson.id}/${image.path}"
                when {
                    entry == null -> problems += issue(ListeningIssueCode.MISSING_FILE, where)
                    entry.sha256 != image.sha256 -> problems += issue(ListeningIssueCode.CHECKSUM_MISMATCH, where, "differs from pack.json")
                    checked.add(image.path) -> (ListeningMediaCheck.image(File(staging, image.path)) as? ListeningMediaCheck.Result.Bad)
                        ?.let { problems += issue(ListeningIssueCode.INCOMPATIBLE_IMAGE, where, it.reason) }
                }
            }
        }
        if (problems.isNotEmpty()) return Prepared.Failed(problems, id, version)
        return Prepared.Ok(id, version, manifest.production, packJson)
    }

    private fun failed(issues: List<ListeningIssue>, packId: String?, version: Int?) =
        ListeningImportReport(ListeningImportReport.Outcome.FAILED, packId, version, null, issues)

    private fun issue(code: ListeningIssueCode, path: String, detail: String? = null) =
        ListeningIssue(code, ListeningSeverity.ERROR, path, detail?.take(300))

    @Serializable
    private data class ManifestFile(val path: String, val bytes: Long, val sha256: String)

    @Serializable
    private data class ArchiveManifest(
        val format: String,
        val archiveVersion: Int,
        val packFormatVersion: Int,
        val packId: String,
        val contentVersion: Int,
        val production: Boolean,
        val createdBy: String? = null,
        val files: List<ManifestFile>,
    )

    companion object {
        const val ARCHIVE_FORMAT = "n3sensei-listening-archive"
        const val ARCHIVE_VERSION = 1
        const val FILE_SUFFIX = ".n3lpack"
        private val PACK_ID = Regex("^[a-z0-9][a-z0-9-]{1,79}$")
        private val json = Json { ignoreUnknownKeys = false; explicitNulls = false }
    }
}
