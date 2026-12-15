package com.n3sensei.app.data.importing

import android.content.Context
import com.n3sensei.app.domain.listening.ListeningContentPack
import com.n3sensei.app.domain.listening.PackStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Whether the files a pack declares are on the device: APK assets (bundled fixture) or the app's own storage (installed packs). */
fun interface ListeningMediaFiles {
    /** The [paths] of [pack] that are missing or empty. */
    suspend fun missing(pack: ListeningContentPack, paths: Collection<String>): Set<String>
}

class AndroidListeningMediaFiles(context: Context) : ListeningMediaFiles {
    private val appContext = context.applicationContext

    override suspend fun missing(pack: ListeningContentPack, paths: Collection<String>): Set<String> = withContext(Dispatchers.IO) {
        paths.filterNot { present(pack, it) }.toSet()
    }

    private fun present(pack: ListeningContentPack, path: String): Boolean = runCatching {
        if (".." in path) return@runCatching false
        when (pack.storage) {
            PackStorage.FILE -> File(pack.rootPath, path).let { it.isFile && it.length() > 0 }
            PackStorage.ASSET -> appContext.assets.open("${pack.rootPath.trimEnd('/')}/$path").use { it.read() >= 0 }
        }
    }.getOrDefault(false)
}
