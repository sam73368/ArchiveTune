/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.models

import java.io.Serializable

data class ResumeQueueEntry(
    val id: String,
    val queue: PersistQueue,
    val savedAt: Long,
) : Serializable {
    companion object {
        private const val serialVersionUID = 1L
    }
}

data class ResumeQueueHistory(
    val entries: List<ResumeQueueEntry>,
) : Serializable {
    companion object {
        private const val serialVersionUID = 1L
    }
}

object ResumeQueueHistoryPolicy {
    const val MAX_ENTRIES = 5
    const val FINISHED_TAIL_MS = 10_000L

    fun isResumable(queue: PersistQueue): Boolean = queue.items.size >= 2 && queue.mediaItemIndex in queue.items.indices

    fun isFinished(
        queue: PersistQueue,
        durationMs: Long?,
        ended: Boolean,
    ): Boolean {
        if (queue.mediaItemIndex < queue.items.lastIndex) return false
        if (ended) return true
        val duration = durationMs?.takeIf { it > 0L } ?: return false
        return queue.position >= duration - FINISHED_TAIL_MS
    }

    fun sameQueue(
        first: PersistQueue,
        second: PersistQueue,
    ): Boolean = first.items.size == second.items.size && first.items.map { it.id } == second.items.map { it.id }

    fun push(
        entries: List<ResumeQueueEntry>,
        entry: ResumeQueueEntry,
    ): List<ResumeQueueEntry> {
        if (!isResumable(entry.queue)) return entries
        return (listOf(entry) + entries.filterNot { sameQueue(it.queue, entry.queue) }).take(MAX_ENTRIES)
    }

    fun merge(
        current: List<ResumeQueueEntry>,
        loaded: List<ResumeQueueEntry>,
    ): List<ResumeQueueEntry> {
        val result = ArrayList<ResumeQueueEntry>(MAX_ENTRIES)
        (current + loaded)
            .filter { isResumable(it.queue) }
            .sortedByDescending { it.savedAt }
            .forEach { candidate ->
                if (result.size < MAX_ENTRIES && result.none { sameQueue(it.queue, candidate.queue) }) {
                    result += candidate
                }
            }
        return result
    }

    fun remove(
        entries: List<ResumeQueueEntry>,
        id: String,
    ): List<ResumeQueueEntry> = entries.filterNot { it.id == id }
}
