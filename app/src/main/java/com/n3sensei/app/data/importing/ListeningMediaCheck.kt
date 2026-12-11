package com.n3sensei.app.data.importing

import java.io.File
import java.io.RandomAccessFile

/**
 * Light checks that a pack's media file is what its extension says and can be played (no decoding):
 * container signature, and for Ogg Opus the stream header and the duration from the last page's
 * granule position, compared with the duration pack.json declares.
 */
internal object ListeningMediaCheck {

    sealed interface Result {
        data object Ok : Result

        data class Bad(val reason: String) : Result
    }

    private const val OPUS_RATE = 48_000L

    fun audio(file: File, declaredDurationMs: Long): Result {
        val head = head(file, 512)
        return when (file.extension.lowercase()) {
            "opus", "ogg" -> ogg(file, head, declaredDurationMs)
            "m4a" -> if (head.size >= 12 && String(head, 4, 4, Charsets.US_ASCII) == "ftyp") Result.Ok else Result.Bad("not an MP4/M4A file")
            "mp3" -> if (head.size >= 3 && (String(head, 0, 3, Charsets.US_ASCII) == "ID3" || (head[0] == 0xFF.toByte() && (head[1].toInt() and 0xE0) == 0xE0))) Result.Ok
            else Result.Bad("not an MP3 file")
            else -> Result.Bad("unsupported audio type")
        }
    }

    fun image(file: File): Result {
        val h = head(file, 16)
        val ok = when (file.extension.lowercase()) {
            "png" -> h.size >= 8 && h[0] == 0x89.toByte() && String(h, 1, 3, Charsets.US_ASCII) == "PNG"
            "jpg" -> h.size >= 3 && h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() && h[2] == 0xFF.toByte()
            "webp" -> h.size >= 12 && String(h, 0, 4, Charsets.US_ASCII) == "RIFF" && String(h, 8, 4, Charsets.US_ASCII) == "WEBP"
            else -> false
        }
        return if (ok) Result.Ok else Result.Bad("not a ${file.extension} picture")
    }

    private fun ogg(file: File, head: ByteArray, declaredDurationMs: Long): Result {
        if (head.size < 47 || String(head, 0, 4, Charsets.US_ASCII) != "OggS") return Result.Bad("not an Ogg file")
        val segments = head[26].toInt() and 0xFF
        val packet = 27 + segments
        if (head.size < packet + 19) return Result.Bad("truncated Ogg header")
        val codec = String(head, packet, 8, Charsets.US_ASCII)
        if (codec != "OpusHead") {
            return if (file.extension.lowercase() == "ogg" && String(head, packet + 1, 6, Charsets.US_ASCII) == "vorbis") Result.Ok
            else Result.Bad("Ogg stream is not Opus")
        }
        val channels = head[packet + 9].toInt() and 0xFF
        if (channels !in 1..2) return Result.Bad("$channels channels")
        val preSkip = (head[packet + 10].toInt() and 0xFF) or ((head[packet + 11].toInt() and 0xFF) shl 8)
        val granule = lastGranule(file) ?: return Result.Bad("no final Ogg page (truncated file)")
        val durationMs = (granule - preSkip) * 1000 / OPUS_RATE
        val tolerance = maxOf(250L, declaredDurationMs / 50)
        if (kotlin.math.abs(durationMs - declaredDurationMs) > tolerance) {
            return Result.Bad("plays ${durationMs} ms, pack.json says $declaredDurationMs ms")
        }
        return Result.Ok
    }

    /** Granule position of the last Ogg page (pages are at most 65 307 bytes). */
    private fun lastGranule(file: File): Long? {
        RandomAccessFile(file, "r").use { raf ->
            val size = raf.length()
            val n = minOf(size, 65_307L + 27).toInt()
            val buf = ByteArray(n)
            raf.seek(size - n)
            raf.readFully(buf)
            for (i in n - 27 downTo 0) {
                if (buf[i] == 'O'.code.toByte() && buf[i + 1] == 'g'.code.toByte() && buf[i + 2] == 'g'.code.toByte() && buf[i + 3] == 'S'.code.toByte()) {
                    var g = 0L
                    for (k in 7 downTo 0) g = (g shl 8) or (buf[i + 6 + k].toLong() and 0xFF)
                    return g.takeIf { it >= 0 }
                }
            }
        }
        return null
    }

    private fun head(file: File, n: Int): ByteArray = file.inputStream().use { input ->
        val buf = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = input.read(buf, read, n - read)
            if (r < 0) break
            read += r
        }
        buf.copyOf(read)
    }
}
