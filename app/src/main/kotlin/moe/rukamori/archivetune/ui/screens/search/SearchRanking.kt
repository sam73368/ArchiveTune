/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.screens.search

import moe.rukamori.archivetune.constants.SearchProvider
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.utils.AlbumKindCatalog

internal object SearchRanking {
    fun artistMatchTier(
        artistName: String,
        query: String,
    ): Int = normalizedMatchTier(AlbumKindCatalog.normalizeArtist(artistName).trim(), AlbumKindCatalog.normalizeArtist(query).trim())

    private fun normalizedMatchTier(
        name: String,
        wanted: String,
    ): Int {
        if (wanted.isEmpty() || name.isEmpty()) return 4
        return when {
            name == wanted -> 0
            name.startsWith(wanted) -> 1
            name.split(' ').any { it.startsWith(wanted) } || wanted.split(' ').all { word -> name.split(' ').any { it.startsWith(word) } } -> 2
            name.contains(wanted) -> 3
            else -> 4
        }
    }

    fun <T> rankByName(
        items: List<T>,
        query: String,
        nameOf: (T) -> String,
    ): List<T> {
        if (items.size < 2 || query.isBlank()) return items
        val wanted = AlbumKindCatalog.normalizeArtist(query).trim()
        return items
            .mapIndexed { index, item -> Triple(normalizedMatchTier(AlbumKindCatalog.normalizeArtist(nameOf(item)).trim(), wanted), index, item) }
            .sortedWith(compareBy<Triple<Int, Int, T>>({ it.first }, { it.second }))
            .map { it.third }
    }
}

internal fun List<ArtistItem>.rankedForQuery(query: String): List<ArtistItem> = SearchRanking.rankByName(this, query) { it.title }

internal object LiveSearchCache {
    private const val MAX_ENTRIES = 24
    private const val TTL_MS = 3 * 60_000L

    private class Entry(
        val results: LiveSearchResults,
        val storedAt: Long,
    )

    private val entries = LinkedHashMap<String, Entry>(MAX_ENTRIES, 0.75f, true)

    fun key(
        query: String,
        provider: SearchProvider,
        hideExplicit: Boolean,
        hideVideo: Boolean,
    ): String = "${provider.name}|$hideExplicit|$hideVideo|${query.trim().lowercase()}"

    @Synchronized
    fun get(key: String): LiveSearchResults? {
        val entry = entries[key] ?: return null
        if (System.currentTimeMillis() - entry.storedAt > TTL_MS) {
            entries.remove(key)
            return null
        }
        return entry.results
    }

    @Synchronized
    fun put(
        key: String,
        results: LiveSearchResults,
    ) {
        if (results.artists.isEmpty() && results.songs.isEmpty() && results.suggestions?.queries.isNullOrEmpty()) return
        entries[key] = Entry(results, System.currentTimeMillis())
        while (entries.size > MAX_ENTRIES) {
            val eldest = entries.keys.firstOrNull() ?: break
            entries.remove(eldest)
        }
    }
}

internal object PlexArtistListCache {
    private const val TTL_MS = 60_000L

    @Volatile
    private var cached: List<ArtistEntity>? = null

    @Volatile
    private var loadedAt = 0L

    suspend fun artists(database: MusicDatabase): List<ArtistEntity> {
        val current = cached
        if (current != null && System.currentTimeMillis() - loadedAt < TTL_MS) return current
        val loaded = runCatching { database.plexArtists() }.getOrDefault(emptyList())
        cached = loaded
        loadedAt = System.currentTimeMillis()
        return loaded
    }
}
