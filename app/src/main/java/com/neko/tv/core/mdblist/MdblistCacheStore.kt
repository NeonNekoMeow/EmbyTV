package com.neko.tv.core.mdblist

import android.content.Context
import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.cache.AtomicJsonFile
import com.neko.tv.core.network.cache.PersistentTtlCache
import com.neko.tv.core.network.cache.PersistentTtlCodec
import com.neko.tv.core.network.cache.PersistentTtlEntry
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Disk-backed 24h cache for MDBList ratings. Entries expire 24h after their write timestamp
 * (reads never extend the TTL) and survive process restarts under `filesDir/external_cache/`.
 * No API key or request URL is ever stored.
 */
class MdblistCacheStore internal constructor(
    file: AtomicJsonFile,
    wallClock: WallClock,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    debounceMillis: Long = PersistentTtlCache.DEFAULT_DEBOUNCE_MILLIS,
) {
    internal constructor(
        file: File,
        wallClock: WallClock,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        debounceMillis: Long = PersistentTtlCache.DEFAULT_DEBOUNCE_MILLIS,
    ) : this(AtomicJsonFile(file), wallClock, ioDispatcher, debounceMillis)

    private val cache = PersistentTtlCache(
        file = file,
        wallClock = wallClock,
        codec = MdblistCacheCodec,
        maxEntries = MAX_ENTRIES,
        ttlMillis = TTL_MILLIS,
        ioDispatcher = ioDispatcher,
        debounceMillis = debounceMillis,
    )

    suspend fun getRatings(key: String): MdblistRatings? = cache.get(key)

    suspend fun putRatings(key: String, ratings: MdblistRatings) {
        cache.put(key, ratings)
    }

    suspend fun clear() {
        cache.clear()
    }

    suspend fun flush() {
        cache.flush()
    }

    companion object {
        const val FILE_RELATIVE_PATH = "external_cache/mdblist_v1.json"
        const val VERSION = 1
        const val TTL_MILLIS: Long = 24L * 60L * 60L * 1000L
        const val MAX_ENTRIES = 500
    }
}

private object MdblistCacheCodec : PersistentTtlCodec<MdblistRatings> {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    override fun encode(entries: List<PersistentTtlEntry<MdblistRatings>>): String =
        json.encodeToString(
            MdblistCacheFile.serializer(),
            MdblistCacheFile(
                version = MdblistCacheStore.VERSION,
                entries = entries.map { entry ->
                    MdblistCacheEntry(
                        key = entry.key,
                        storedAtEpochMs = entry.storedAtEpochMs,
                        expiresAtEpochMs = entry.expiresAtEpochMs,
                        imdb = entry.value.imdb,
                        tmdb = entry.value.tmdb,
                        rottenTomatoes = entry.value.rottenTomatoes,
                        metacritic = entry.value.metacritic,
                    )
                },
            ),
        )

    override fun decode(text: String): List<PersistentTtlEntry<MdblistRatings>>? {
        val parsed = runCatching {
            json.decodeFromString(MdblistCacheFile.serializer(), text)
        }.getOrNull() ?: return null
        if (parsed.version != MdblistCacheStore.VERSION) return null
        return parsed.entries.map { entry ->
            PersistentTtlEntry(
                key = entry.key,
                value = MdblistRatings(
                    imdb = entry.imdb,
                    tmdb = entry.tmdb,
                    rottenTomatoes = entry.rottenTomatoes,
                    metacritic = entry.metacritic,
                ),
                storedAtEpochMs = entry.storedAtEpochMs,
                expiresAtEpochMs = entry.expiresAtEpochMs,
            )
        }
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
