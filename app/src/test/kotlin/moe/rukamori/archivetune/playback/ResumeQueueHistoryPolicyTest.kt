/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.PersistQueue
import moe.rukamori.archivetune.models.ResumeQueueEntry
import moe.rukamori.archivetune.models.ResumeQueueHistoryPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeQueueHistoryPolicyTest {
    private fun song(id: String) = MediaMetadata(id = id, title = id, artists = emptyList(), duration = 200)

    private fun queue(
        vararg ids: String,
        index: Int = 0,
        position: Long = 0L,
    ) = PersistQueue(title = null, items = ids.map(::song), mediaItemIndex = index, position = position)

    private fun entry(
        id: String,
        savedAt: Long,
        queue: PersistQueue,
    ) = ResumeQueueEntry(id = id, queue = queue, savedAt = savedAt)

    @Test
    fun pushKeepsNewestFirstAndCapsAtFive() {
        var entries = emptyList<ResumeQueueEntry>()
        (1..7).forEach { n -> entries = ResumeQueueHistoryPolicy.push(entries, entry("e$n", n.toLong(), queue("a$n", "b$n"))) }
        assertEquals(listOf("e7", "e6", "e5", "e4", "e3"), entries.map { it.id })
    }

    @Test
    fun pushReplacesTheSameQueueWithTheNewerPosition() {
        val old = entry("old", 1L, queue("a", "b", "c", index = 0))
        val other = entry("other", 2L, queue("x", "y"))
        val newer = entry("new", 3L, queue("a", "b", "c", index = 2))
        val entries = ResumeQueueHistoryPolicy.push(listOf(other, old), newer)
        assertEquals(listOf("new", "other"), entries.map { it.id })
        assertEquals(2, entries.first().queue.mediaItemIndex)
    }

    @Test
    fun singleSongQueuesAreNotKept() {
        val entries = ResumeQueueHistoryPolicy.push(emptyList(), entry("one", 1L, queue("a")))
        assertTrue(entries.isEmpty())
    }

    @Test
    fun finishedOnlyOnTheLastSongNearItsEnd() {
        assertFalse(ResumeQueueHistoryPolicy.isFinished(queue("a", "b", index = 0, position = 199_000L), 200_000L, ended = false))
        assertFalse(ResumeQueueHistoryPolicy.isFinished(queue("a", "b", index = 1, position = 60_000L), 200_000L, ended = false))
        assertTrue(ResumeQueueHistoryPolicy.isFinished(queue("a", "b", index = 1, position = 195_000L), 200_000L, ended = false))
        assertTrue(ResumeQueueHistoryPolicy.isFinished(queue("a", "b", index = 1, position = 0L), null, ended = true))
    }

    @Test
    fun mergeOrdersByDateAndDropsDuplicates() {
        val live = listOf(entry("live", 10L, queue("a", "b")))
        val loaded = listOf(entry("disk-dup", 5L, queue("a", "b")), entry("disk", 7L, queue("c", "d")))
        assertEquals(listOf("live", "disk"), ResumeQueueHistoryPolicy.merge(live, loaded).map { it.id })
    }
}
