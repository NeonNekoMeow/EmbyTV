package com.neko.tv.core.mdblist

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
 * Disk-backed 24h cache for MDBList ratings. Entries expire 24h after their write timestamp
 * (reads never extend the TTL) and survive process restarts under `filesDir/external_cache/`.
 * No API key or request URL is ever stored.
 */
class MdblistCacheStore internal constructor(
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
    private val entries = LinkedHashMap<String, StoredMdblist>(16, 0.75f, true)
    private var loaded = false

    suspend fun getRatings(key: String): MdblistRatings? = mutex.withLock {
        ensureLoadedLocked()
        val stored = entries[key] ?: return@withLock null
        if (!isEntryFresh(stored.storedAtEpochMs, stored.expiresAtEpochMs, wallClock.nowMillis())) {
            entries.remove(key)
            null
        } else {
            stored.ratings
        }
    }

    suspend fun putRatings(key: String, ratings: MdblistRatings) {
        mutex.withLock {
            ensureLoadedLocked()
            val now = wallClock.nowMillis()
            val expiresAt = if (now > Long.MAX_VALUE - TTL_MILLIS) Long.MAX_VALUE else now + TTL_MILLIS
            entries[key] = StoredMdblist(ratings, now, expiresAt)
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
                        MdblistCacheFile.serializer(),
                        MdblistCacheFile(version = VERSION, entries = emptyList()),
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
                json.decodeFromString(MdblistCacheFile.serializer(), text)
            }.getOrNull()
            if (parsed != null && parsed.version == VERSION) {
                val now = wallClock.nowMillis()
                parsed.entries.forEach { entry ->
                    if (entry.key.isBlank()) return@forEach
                    if (!isEntryFresh(entry.storedAtEpochMs, entry.expiresAtEpochMs, now)) return@forEach
                    entries[entry.key] = StoredMdblist(
                        MdblistRatings(
                            imdb = entry.imdb,
                            tmdb = entry.tmdb,
                            rottenTomatoes = entry.rottenTomatoes,
                            metacritic = entry.metacritic,
                        ),
                        entry.storedAtEpochMs,
                        entry.expiresAtEpochMs,
                    )
                }
                trimToCapacityLocked()
            }
        }
        loaded = true
    }

    private suspend fun persistLocked() {
        val record = MdblistCacheFile(
            version = VERSION,
            entries = entries.map { (key, stored) ->
                MdblistCacheEntry(
                    key = key,
                    storedAtEpochMs = stored.storedAtEpochMs,
                    expiresAtEpochMs = stored.expiresAtEpochMs,
                    imdb = stored.ratings.imdb,
                    tmdb = stored.ratings.tmdb,
                    rottenTomatoes = stored.ratings.rottenTomatoes,
                    metacritic = stored.ratings.metacritic,
                )
            },
        )
        val payload = json.encodeToString(MdblistCacheFile.serializer(), record)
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

    private data class StoredMdblist(
        val ratings: MdblistRatings,
        val storedAtEpochMs: Long,
        val expiresAtEpochMs: Long,
    )

    companion object {
        const val FILE_RELATIVE_PATH = "external_cache/mdblist_v1.json"
        const val VERSION = 1
        const val TTL_MILLIS: Long = 24L * 60L * 60L * 1000L
        const val MAX_ENTRIES = 500
    }
}

@Serializable
internal data class MdblistCacheFile(
    val version: Int = MdblistCacheStore.VERSION,
    val entries: List<MdblistCacheEntry> = emptyList(),
)

@Serializable
internal data class MdblistCacheEntry(
    val key: String = "",
    val storedAtEpochMs: Long = 0L,
    val expiresAtEpochMs: Long = 0L,
    val imdb: Double? = null,
    val tmdb: Double? = null,
    val rottenTomatoes: Double? = null,
    val metacritic: Double? = null,
)

@Module
@InstallIn(SingletonComponent::class)
object MdblistCacheModule {
    @Provides
    @Singleton
    fun provideMdblistCacheStore(
        @ApplicationContext context: Context,
        wallClock: WallClock,
    ): MdblistCacheStore = MdblistCacheStore(
        AtomicJsonFile(File(context.filesDir, MdblistCacheStore.FILE_RELATIVE_PATH)),
        wallClock,
        Dispatchers.IO,
    )
}
