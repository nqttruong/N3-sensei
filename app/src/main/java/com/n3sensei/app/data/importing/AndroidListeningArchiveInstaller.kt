package com.n3sensei.app.data.importing

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.n3sensei.app.domain.repository.ListeningArchiveInstaller
import com.n3sensei.app.domain.repository.ListeningArchiveSource
import com.n3sensei.app.domain.repository.ListeningImportProgress
import com.n3sensei.app.domain.repository.ListeningImportReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * Android side of [ListeningArchiveImporter]: opens a picked file through the ContentResolver (Storage
 * Access Framework: read access to that one file, no storage permission) or an archive shipped in
 * `assets/listening-packs/`. Files land in the app's private `filesDir/listening/`.
 */
class AndroidListeningArchiveInstaller(
    private val context: Context,
    private val importer: ListeningArchiveImporter,
) : ListeningArchiveInstaller {

    override suspend fun bundledArchives(): List<String> = withContext(Dispatchers.IO) {
        context.assets.list(BUNDLED_DIR).orEmpty().filter { it.endsWith(ListeningArchiveImporter.FILE_SUFFIX) }.sorted()
    }

    override suspend fun install(
        source: ListeningArchiveSource,
        allowSameOrOlderVersion: Boolean,
        onProgress: (ListeningImportProgress) -> Unit,
    ): ListeningImportReport {
        val (open, size) = when (source) {
            is ListeningArchiveSource.LocalFile -> {
                val uri = Uri.parse(source.uri)
                val open: () -> InputStream = { context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(source.uri) }
                open to withContext(Dispatchers.IO) { sizeOf(uri) }
            }
            is ListeningArchiveSource.Bundled -> {
                require('/' !in source.name && source.name.endsWith(ListeningArchiveImporter.FILE_SUFFIX)) { "bad bundled name" }
                val path = "$BUNDLED_DIR/${source.name}"
                val size = withContext(Dispatchers.IO) { runCatching { context.assets.openFd(path).use { it.length } }.getOrNull() }
                val open: () -> InputStream = { context.assets.open(path) }
                open to size
            }
        }
        return importer.install(open, size, allowSameOrOlderVersion, onProgress)
    }

    private fun sizeOf(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

    companion object {
        const val BUNDLED_DIR = "listening-packs"
    }
}
