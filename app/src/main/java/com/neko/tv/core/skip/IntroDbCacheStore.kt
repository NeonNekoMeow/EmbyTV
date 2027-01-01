package com.neko.tv.core.skip

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.cache.AtomicJsonFile
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
    private val entries = LinkedHashMap<String, StoredIntroDbEntry>(16, 0.75f, true)
    private var loaded = false

    suspend fun get(key: String): CachedSkipLookup? = mutex.withLock {
        ensureLoadedLocked()
        val stored = entries[key] ?: return@withLock null
        if (!isFresh(stored, wallClock.nowMillis())) {
            entries.remove(key)
            null
        } else {
            CachedSkipLookup(
                segments = stored.segments.mapNotNull { it.toModel() },
                noData = stored.noData,
            )
        }
    }

    suspend fun put(key: String, segments: List<SkipSegment>) {
        write(key, segments, noData = false)
    }

    suspend fun putNoData(key: String) {
        write(key, emptyList(), noData = true)
    }

    private suspend fun write(key: String, segments: List<SkipSegment>, noData: Boolean) {
        mutex.withLock {
            ensureLoadedLocked()
            val now = wallClock.nowMillis()
            val ttl = if (noData) NO_DATA_TTL_MILLIS else TTL_MILLIS
            val expiresAt = if (now > Long.MAX_VALUE - ttl) Long.MAX_VALUE else now + ttl
            entries[key] = StoredIntroDbEntry(
                segments = segments.take(MAX_SEGMENTS_PER_ENTRY).map { it.toStored() },
                noData = noData,
                storedAtEpochMs = now,
                expiresAtEpochMs = expiresAt,
            )
            trimToCapacityLocked()
            persistLocked()
        }
    }

    private suspend fun ensureLoadedLocked() {
        if (loaded) return
        val text = withContext(ioDispatcher) { file.readTextOrNull() }
        if (!text.isNullOrBlank()) {
            val parsed = runCatching {
                json.decodeFromString(IntroDbCacheFile.serializer(), text)
            }.getOrNull()
            if (parsed != null && parsed.version == VERSION) {
                val now = wallClock.nowMillis()
                parsed.entries.forEach { entry ->
                    if (entry.key.isBlank()) return@forEach
                    if (!isFresh(entry, now)) return@forEach
                    entries[entry.key] = entry.copy(
                        segments = entry.segments.take(MAX_SEGMENTS_PER_ENTRY),
                    )
                }
                trimToCapacityLocked()
            }
        }
        loaded = true
    }

    private suspend fun persistLocked() {
        val record = IntroDbCacheFile(
            version = VERSION,
            entries = entries.map { (key, stored) -> stored.copy(key = key) },
        )
        val payload = json.encodeToString(IntroDbCacheFile.serializer(), record)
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

    private fun isFresh(entry: StoredIntroDbEntry, now: Long): Boolean {
        if (entry.storedAtEpochMs < 0L || entry.storedAtEpochMs > now) return false
        if (entry.expiresAtEpochMs <= entry.storedAtEpochMs) return false
        val maxTtl = if (entry.noData) NO_DATA_TTL_MILLIS else TTL_MILLIS
        if (entry.expiresAtEpochMs - entry.storedAtEpochMs > maxTtl) return false
        if (now - entry.storedAtEpochMs >= maxTtl) return false
        return now < entry.expiresAtEpochMs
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

    companion object {
        const val FILE_RELATIVE_PATH = "external_cache/introdb_v1.json"
        const val VERSION = 1
        const val TTL_MILLIS: Long = 24L * 60L * 60L * 1000L
        const val NO_DATA_TTL_MILLIS: Long = 60L * 60L * 1000L
        const val MAX_ENTRIES = 500
        const val MAX_SEGMENTS_PER_ENTRY = 16
    }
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
