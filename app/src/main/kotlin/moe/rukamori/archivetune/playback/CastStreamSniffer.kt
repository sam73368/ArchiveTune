/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

object CastStreamSniffer {
    const val PEEK_BYTES = 192

    fun mimeTypeOf(
        head: ByteArray,
        length: Int,
    ): String? {
        val size = minOf(length, head.size)

        fun at(index: Int): Int = if (index in 0 until size) head[index].toInt() and 0xFF else -1

        fun ascii(
            offset: Int,
            text: String,
        ): Boolean = text.indices.all { at(offset + it) == text[it].code }

        return when {
            ascii(0, "fLaC") -> "audio/flac"
            at(0) == 0x1A && at(1) == 0x45 && at(2) == 0xDF && at(3) == 0xA3 -> "audio/webm"
            ascii(0, "OggS") -> "audio/ogg"
            ascii(4, "ftyp") || ascii(4, "styp") || ascii(4, "moof") || ascii(4, "sidx") || ascii(4, "moov") -> "audio/mp4"
            ascii(0, "RIFF") && ascii(8, "WAVE") -> "audio/wav"
            ascii(0, "ID3") -> "audio/mpeg"
            at(0) == 0x47 && at(188) == 0x47 -> "video/mp2t"
            at(0) == 0xFF && (at(1) and 0xF6) == 0xF0 -> "audio/aac"
            at(0) == 0xFF && (at(1) and 0xE0) == 0xE0 && (at(1) and 0x06) != 0 -> "audio/mpeg"
            else -> null
        }
    }
}
