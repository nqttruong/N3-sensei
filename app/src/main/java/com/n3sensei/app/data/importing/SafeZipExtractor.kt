package com.n3sensei.app.data.importing

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * Unzips an untrusted archive into [target] (an empty private directory) without ever writing
 * outside it:
 *
 * - entry names must match [allowedName] exactly (a closed list of shapes: no "..", no absolute path,
 *   no backslash, no drive letter, no hidden or nested directory); anything else fails the archive;
 * - every resolved file is checked to stay under [target] (canonical path);
 * - the bytes actually written are counted (sizes in the zip headers are not trusted): one file, the
 *   whole archive and the number of entries are capped (zip bombs);
 * - a name seen twice fails the archive (no overwrite inside the staging directory either);
 * - files are created new; nothing existing is replaced.
 *
 * Each file's size and SHA-256 are computed while it is written.
 */
class SafeZipExtractor(private val limits: Limits) {

    data class Limits(
        val maxEntries: Int = 4_096,
        val maxFileBytes: Long = 64L * 1024 * 1024,
        val maxTotalBytes: Long = 512L * 1024 * 1024,
        val maxJsonBytes: Long = 16L * 1024 * 1024,
    )

    data class Entry(val bytes: Long, val sha256: String)

    sealed interface Result {
        data class Ok(val files: Map<String, Entry>, val order: List<String>) : Result

        data class Failed(val code: Code, val name: String?, val detail: String?) : Result
    }

    enum class Code { NOT_A_ZIP, UNSAFE_PATH, UNEXPECTED_FILE, DUPLICATE_ENTRY, TOO_MANY_FILES, TOO_LARGE, STORAGE_ERROR }

    fun extract(input: InputStream, target: File, onBytes: (Long) -> Unit = {}): Result {
        val root = target.canonicalFile
        if (!root.isDirectory || (root.list()?.isNotEmpty() == true)) return Result.Failed(Code.STORAGE_ERROR, null, "staging directory not empty")
        val files = LinkedHashMap<String, Entry>()
        var total = 0L
        var entries = 0
        val buffer = ByteArray(64 * 1024)
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    if (++entries > limits.maxEntries) return Result.Failed(Code.TOO_MANY_FILES, null, "more than ${limits.maxEntries} entries")
                    if (entry.isDirectory) {
                        if (name !in ALLOWED_DIRS) return Result.Failed(if (unsafe(name)) Code.UNSAFE_PATH else Code.UNEXPECTED_FILE, name, null)
                        continue
                    }
                    if (unsafe(name)) return Result.Failed(Code.UNSAFE_PATH, name, null)
                    if (!allowedName(name)) return Result.Failed(Code.UNEXPECTED_FILE, name, null)
                    if (name in files) return Result.Failed(Code.DUPLICATE_ENTRY, name, null)
                    val out = File(root, name).canonicalFile
                    if (!out.path.startsWith(root.path + File.separator)) return Result.Failed(Code.UNSAFE_PATH, name, "outside the staging directory")
                    out.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("cannot create ${it.name}") }
                    if (!out.createNewFile()) return Result.Failed(Code.DUPLICATE_ENTRY, name, "exists")
                    val cap = if (name.endsWith(".json")) limits.maxJsonBytes else limits.maxFileBytes
                    val digest = MessageDigest.getInstance("SHA-256")
                    var size = 0L
                    out.outputStream().use { os ->
                        while (true) {
                            val r = zip.read(buffer)
                            if (r < 0) break
                            size += r
                            total += r
                            if (size > cap) return Result.Failed(Code.TOO_LARGE, name, "over $cap bytes")
                            if (total > limits.maxTotalBytes) return Result.Failed(Code.TOO_LARGE, null, "archive unpacks to over ${limits.maxTotalBytes} bytes")
                            os.write(buffer, 0, r)
                            digest.update(buffer, 0, r)
                        }
                    }
                    onBytes(total)
                    files[name] = Entry(size, digest.digest().joinToString("") { "%02x".format(it) })
                }
            }
        } catch (e: ZipException) {
            return Result.Failed(Code.NOT_A_ZIP, null, e.message)
        } catch (e: IllegalArgumentException) {
            // ZipInputStream throws it for malformed entry names (bad UTF-8).
            return Result.Failed(Code.NOT_A_ZIP, null, e.message)
        } catch (e: IOException) {
            return Result.Failed(Code.STORAGE_ERROR, null, e.message)
        }
        if (files.isEmpty()) return Result.Failed(Code.NOT_A_ZIP, null, "no file in the archive")
        return Result.Ok(files, files.keys.toList())
    }

    companion object {
        private val ALLOWED_DIRS = setOf("audio/", "images/")
        private val NAME = Regex("^(manifest\\.json|pack\\.json|audio/[a-z0-9][a-z0-9._-]{0,119}\\.(opus|ogg|m4a|mp3)|images/[a-z0-9][a-z0-9._-]{0,119}\\.(webp|png|jpg))$")

        fun allowedName(name: String): Boolean = NAME.matches(name)

        fun unsafe(name: String): Boolean =
            name.isEmpty() || name.startsWith("/") || name.contains('\\') || name.contains(':') || name.contains('\u0000') ||
                name.split('/').any { it == ".." || it == "." }
    }
}
