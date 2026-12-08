/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CastStreamSnifferTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun sniff(head: ByteArray) = CastStreamSniffer.mimeTypeOf(head, head.size)

    @Test
    fun detectsContainers() {
        assertEquals("audio/flac", sniff("fLaC".toByteArray() + ByteArray(8)))
        assertEquals("audio/webm", sniff(bytes(0x1A, 0x45, 0xDF, 0xA3, 0x01)))
        assertEquals("audio/ogg", sniff("OggS".toByteArray() + ByteArray(8)))
        assertEquals("audio/mp4", sniff(bytes(0, 0, 0, 0x18) + "ftypdash".toByteArray()))
        assertEquals("audio/wav", sniff("RIFF".toByteArray() + bytes(0, 0, 0, 0) + "WAVE".toByteArray()))
        assertEquals("audio/mpeg", sniff("ID3".toByteArray() + bytes(4, 0, 0)))
        assertEquals("audio/aac", sniff(bytes(0xFF, 0xF1, 0x50, 0x80)))
        assertEquals("audio/mpeg", sniff(bytes(0xFF, 0xFB, 0x90, 0x64)))
    }

    @Test
    fun detectsTransportStreamOnlyWithTwoSyncBytes() {
        val ts = ByteArray(CastStreamSniffer.PEEK_BYTES)
        ts[0] = 0x47
        ts[188] = 0x47
        assertEquals("video/mp2t", sniff(ts))
        assertNull(sniff(bytes(0x47, 0x00, 0x11)))
    }

    @Test
    fun unknownOrShortHeadsGiveNull() {
        assertNull(sniff(ByteArray(0)))
        assertNull(sniff("hello world".toByteArray()))
        assertNull(CastStreamSniffer.mimeTypeOf("fLaC".toByteArray(), 2))
    }
}
