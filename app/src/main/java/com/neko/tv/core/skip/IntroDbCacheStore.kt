package com.neko.tv.core.skip

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.cache.AtomicJsonFile
import com.neko.tv.core.network.cache.PersistentTtlCache
import com.neko.tv.core.network.cache.PersistentTtlCodec
import com.neko.tv.core.network.cache.PersistentTtlEntry
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A cached IntroDB answer: segments, or an explicit "no accepted submissions" marker. */
data class CachedSkipLookup(
    val segments: List<SkipSegment>,
    val noData: Boolean,
)

/**
 * Bounded disk cache for IntroDB answers. Positive entries live 24h, confirmed no-data answers
 * 1h; failures are never written. Reads never extend the TTL and no title/URL/account is stored.
 */
class IntroDbCacheStore internal constructor(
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
        codec = IntroDbCacheCodec,
        maxEntries = MAX_ENTRIES,
        ttlMillis = TTL_MILLIS,
        ttlForValue = { if (it.noData) NO_DATA_TTL_MILLIS else TTL_MILLIS },
        ioDispatcher = ioDispatcher,
        debounceMillis = debounceMillis,
    )

    suspend fun get(key: String): CachedSkipLookup? = cache.get(key)

    suspend fun put(key: String, segments: List<SkipSegment>) {
        cache.put(
            key = key,
            value = CachedSkipLookup(
                segments = segments
                    .take(MAX_SEGMENTS_PER_ENTRY)
                    .mapNotNull { it.toStored().toModel() },
                noData = false,
            ),
            ttlMillis = TTL_MILLIS,
        )
    }

    suspend fun putNoData(key: String) {
        cache.put(
            key = key,
            value = CachedSkipLookup(segments = emptyList(), noData = true),
            ttlMillis = NO_DATA_TTL_MILLIS,
        )
    }

    suspend fun flush() {
        cache.flush()
    }

    companion object {
        const val FILE_RELATIVE_PATH = "external_cache/introdb_v1.json"
        const val VERSION = 1
        const val TTL_MILLIS: Long = 24L * 60L * 60L * 1000L
        const val NO_DATA_TTL_MILLIS: Long = 60L * 60L * 1000L
        const val MAX_ENTRIES = 500
        const val MAX_SEGMENTS_PER_ENTRY = 16
    }
}

private object IntroDbCacheCodec : PersistentTtlCodec<CachedSkipLookup> {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    override fun encode(entries: List<PersistentTtlEntry<CachedSkipLookup>>): String =
        json.encodeToString(
            IntroDbCacheFile.serializer(),
            IntroDbCacheFile(
                version = IntroDbCacheStore.VERSION,
                entries = entries.map { entry ->
                    StoredIntroDbEntry(
                        key = entry.key,
                        segments = entry.value.segments
                            .take(IntroDbCacheStore.MAX_SEGMENTS_PER_ENTRY)
                            .map { it.toStored() },
                        noData = entry.value.noData,
                        storedAtEpochMs = entry.storedAtEpochMs,
                        expiresAtEpochMs = entry.expiresAtEpochMs,
                    )
                },
            ),
        )

    override fun decode(text: String): List<PersistentTtlEntry<CachedSkipLookup>>? {
        val parsed = runCatching {
            json.decodeFromString(IntroDbCacheFile.serializer(), text)
        }.getOrNull() ?: return null
        if (parsed.version != IntroDbCacheStore.VERSION) return null
        return parsed.entries.map { entry ->
            PersistentTtlEntry(
                key = entry.key,
                value = CachedSkipLookup(
                    segments = entry.segments
                        .take(IntroDbCacheStore.MAX_SEGMENTS_PER_ENTRY)
                        .mapNotNull { it.toModel() },
                    noData = entry.noData,
                ),
                storedAtEpochMs = entry.storedAtEpochMs,
                expiresAtEpochMs = entry.expiresAtEpochMs,
            )
        }
    }
}

private fun SkipSegment.toStored() = StoredSkipSegment(
    id = id,
    kind = kind.name,
    startMs = startMs,
    endMs = endMs,
)

private fun StoredSkipSegment.toModel(): SkipSegment? {
    val parsedKind = runCatching { SkipSegmentKind.valueOf(kind) }.getOrNull() ?: return null
    if (startMs < 0L) return null
    if (endMs != null && endMs <= startMs) return null
    return SkipSegment(id = id, kind = parsedKind, startMs = startMs, endMs = endMs)
}

@Serializable
internal data class IntroDbCacheFile(
    val version: Int = IntroDbCacheStore.VERSION,
    val entries: List<StoredIntroDbEntry> = emptyList(),
)

@Serializable
internal data class StoredIntroDbEntry(
    val key: String = "",
    val segments: List<StoredSkipSegment> = emptyList(),
    val noData: Boolean = false,
    val storedAtEpochMs: Long = 0L,
    val expiresAtEpochMs: Long = 0L,
)

@Serializable
internal data class StoredSkipSegment(
    val id: String = "",
    val kind: String = "",
    val startMs: Long = 0L,
    val endMs: Long? = null,
)
