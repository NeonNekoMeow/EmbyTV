package com.neko.tv.core.leaderboard

import android.content.Context
import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.cache.AtomicJsonFile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Disk-backed 24h cache for external search leaderboards. Entries expire 24h after their write
 * timestamp (reads never extend the TTL) and survive process restarts under
 * `filesDir/external_cache/`. Only display metadata is stored; never API keys, tokens or request
 * URLs.
 */
class LeaderboardCacheStore internal constructor(
    private val file: AtomicJsonFile,
    private val wallClock: WallClock,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    internal constructor(
        file: File,
        wallClock: WallClock,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(AtomicJsonFile(file), wallClock, ioDispatcher)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }
    private val mutex = Mutex()
    private val entries = LinkedHashMap<String, StoredLeaderboard>(8, 0.75f, true)
    private var loaded = false

    suspend fun get(key: String): List<LeaderboardItem>? = mutex.withLock {
        ensureLoadedLocked()
        val stored = entries[key] ?: return@withLock null
        if (!isEntryFresh(stored.storedAtEpochMs, stored.expiresAtEpochMs, wallClock.nowMillis())) {
            entries.remove(key)
            null
        } else {
            stored.items
        }
    }

    suspend fun put(key: String, items: List<LeaderboardItem>) {
        if (key.isBlank() || items.isEmpty()) return
        mutex.withLock {
            ensureLoadedLocked()
            val now = wallClock.nowMillis()
            val expiresAt = if (now > Long.MAX_VALUE - TTL_MILLIS) Long.MAX_VALUE else now + TTL_MILLIS
            entries[key] = StoredLeaderboard(items, now, expiresAt)
            trimToCapacityLocked()
            persistLocked()
        }
    }

    suspend fun clear() {
        mutex.withLock {
            ensureLoadedLocked()
            entries.clear()
            withContext(ioDispatcher) {
                if (!file.delete()) {
                    val empty = json.encodeToString(
                        LeaderboardCacheFile.serializer(),
                        LeaderboardCacheFile(version = VERSION, entries = emptyList()),
                    )
                    file.writeText(empty)
                }
            }
        }
    }

    private suspend fun ensureLoadedLocked() {
        if (loaded) return
        val text = withContext(ioDispatcher) { file.readTextOrNull() }
        if (!text.isNullOrBlank()) {
            val parsed = runCatching {
                json.decodeFromString(LeaderboardCacheFile.serializer(), text)
            }.getOrNull()
            if (parsed != null && parsed.version == VERSION) {
                val now = wallClock.nowMillis()
                parsed.entries.forEach { entry ->
                    if (entry.key.isBlank()) return@forEach
                    if (!isEntryFresh(entry.storedAtEpochMs, entry.expiresAtEpochMs, now)) return@forEach
                    val items = entry.items.mapNotNull { it.toDomain() }
                    if (items.isNotEmpty()) {
                        entries[entry.key] = StoredLeaderboard(
                            items = items,
                            storedAtEpochMs = entry.storedAtEpochMs,
                            expiresAtEpochMs = entry.expiresAtEpochMs,
                        )
                    }
                }
                trimToCapacityLocked()
            }
        }
        loaded = true
    }

    private suspend fun persistLocked() {
        val record = LeaderboardCacheFile(
            version = VERSION,
            entries = entries.map { (key, stored) ->
                LeaderboardCacheEntry(
                    key = key,
                    storedAtEpochMs = stored.storedAtEpochMs,
                    expiresAtEpochMs = stored.expiresAtEpochMs,
                    items = stored.items.map { it.toSnapshot() },
                )
            },
        )
        val payload = json.encodeToString(LeaderboardCacheFile.serializer(), record)
        withContext(ioDispatcher) { file.writeText(payload) }
    }

    private fun trimToCapacityLocked() {
        while (entries.size > MAX_ENTRIES) {
            val iterator = entries.entries.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }

    private fun isEntryFresh(storedAt: Long, expiresAt: Long, now: Long): Boolean {
        if (storedAt < 0L || storedAt > now) return false
        if (expiresAt <= storedAt) return false
        if (expiresAt - storedAt > TTL_MILLIS) return false
        if (now - storedAt >= TTL_MILLIS) return false
        return now < expiresAt
    }

    private data class StoredLeaderboard(
        val items: List<LeaderboardItem>,
        val storedAtEpochMs: Long,
        val expiresAtEpochMs: Long,
    )

    companion object {
        const val FILE_RELATIVE_PATH = "external_cache/leaderboards_v1.json"
        const val VERSION = 2
        const val TTL_MILLIS: Long = 24L * 60L * 60L * 1000L
        const val MAX_ENTRIES = 20

        const val KEY_DOUBAN_MOVIES = "douban_movies"
        const val KEY_DOUBAN_SERIES = "douban_series"
        const val KEY_TRAKT_MOVIES = "trakt_movies"
        const val KEY_TRAKT_SERIES = "trakt_series"
    }
}

@Serializable
internal data class LeaderboardCacheFile(
    val version: Int = LeaderboardCacheStore.VERSION,
    val entries: List<LeaderboardCacheEntry> = emptyList(),
)

@Serializable
internal data class LeaderboardCacheEntry(
    val key: String = "",
    val storedAtEpochMs: Long = 0L,
    val expiresAtEpochMs: Long = 0L,
    val items: List<LeaderboardItemSnapshot> = emptyList(),
)

@Serializable
internal data class LeaderboardItemSnapshot(
    val source: String = "",
    val sourceId: String = "",
    val lookupKey: String = "",
    val rank: Int = 0,
    val title: String = "",
    val originalTitle: String? = null,
    val year: Int? = null,
    val mediaType: String = "movie",
    val rating: Double? = null,
    val extra: String? = null,
    val coverUrl: String? = null,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
    val tag: String? = null,
)

private fun LeaderboardItem.toSnapshot(): LeaderboardItemSnapshot = LeaderboardItemSnapshot(
    source = source.name,
    sourceId = sourceId,
    lookupKey = lookupKey,
    rank = rank,
    title = title,
    originalTitle = originalTitle,
    year = year,
    mediaType = mediaType,
    rating = rating,
    extra = extra,
    coverUrl = coverUrl,
    tmdbId = tmdbId,
    imdbId = imdbId,
    tag = tag?.name,
)

private fun LeaderboardItemSnapshot.toDomain(): LeaderboardItem? {
    val parsedSource = runCatching { LeaderboardSource.valueOf(source) }.getOrNull() ?: return null
    if (sourceId.isBlank() || lookupKey.isBlank() || title.isBlank()) return null
    val parsedTag = tag?.let { runCatching { LeaderboardTag.valueOf(it) }.getOrNull() }
    return LeaderboardItem(
        source = parsedSource,
        sourceId = sourceId,
        lookupKey = lookupKey,
        rank = rank.coerceAtLeast(0),
        title = title,
        originalTitle = originalTitle,
        year = year,
        mediaType = if (mediaType.equals("tv", ignoreCase = true)) "tv" else "movie",
        rating = rating,
        extra = extra,
        coverUrl = coverUrl,
        tmdbId = tmdbId,
        imdbId = imdbId,
        tag = parsedTag,
    )
}

@Module
@InstallIn(SingletonComponent::class)
object LeaderboardCacheModule {
    @Provides
    @Singleton
    fun provideLeaderboardCacheStore(
        @ApplicationContext context: Context,
        wallClock: WallClock,
    ): LeaderboardCacheStore = LeaderboardCacheStore(
        AtomicJsonFile(File(context.filesDir, LeaderboardCacheStore.FILE_RELATIVE_PATH)),
        wallClock,
        Dispatchers.IO,
    )
}
