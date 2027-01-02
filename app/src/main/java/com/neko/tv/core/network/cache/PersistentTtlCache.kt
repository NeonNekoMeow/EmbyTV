package com.neko.tv.core.network.cache

import com.neko.tv.core.common.WallClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One persisted entry: [key], its domain [value], and the absolute write/expiry timestamps. */
data class PersistentTtlEntry<V>(
    val key: String,
    val value: V,
    val storedAtEpochMs: Long,
    val expiresAtEpochMs: Long,
)

/**
 * Domain adapter that preserves the on-disk JSON schema and version of a persistent cache.
 * [decode] returns `null` for corrupted or unsupported-version files so the cache can rebuild.
 */
interface PersistentTtlCodec<V> {
    fun encode(entries: List<PersistentTtlEntry<V>>): String
    fun decode(text: String): List<PersistentTtlEntry<V>>?
}

/**
 * Bounded disk-backed TTL cache shared by the external metadata caches.
 *
 * Entries expire a fixed amount of time after their write timestamp; reads never extend the TTL
 * and clock rollback entries (stored in the future) are dropped. Writes to [file] are coalesced
 * with a trailing debounce of [debounceMillis] so bursty callers cause a single atomic snapshot
 * write; [debounceMillis] <= 0 writes synchronously on every mutation. [flush] forces pending
 * changes to disk immediately, while [clear] cancels any pending write and removes the file.
 */
internal class PersistentTtlCache<V>(
    private val file: AtomicJsonFile,
    private val wallClock: WallClock,
    private val codec: PersistentTtlCodec<V>,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    ttlMillis: Long = DEFAULT_TTL_MILLIS,
    private val ttlForValue: (V) -> Long = { ttlMillis },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
    scope: CoroutineScope? = null,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be > 0, was $maxEntries" }
        require(ttlMillis > 0L) { "ttlMillis must be > 0, was $ttlMillis" }
    }

    private val defaultTtlMillis: Long = ttlMillis
    private val mutex = Mutex()

    // accessOrder = true keeps the least-recently-used entry at the head for capacity eviction.
    private val entries = LinkedHashMap<String, StoredValue<V>>(16, 0.75f, true)
    private val ownsScope = scope == null
    private val cacheScope = scope ?: CoroutineScope(SupervisorJob() + ioDispatcher)
    private var loaded = false
    private var dirty = false

    @Volatile
    private var debounceJob: Job? = null

    @Volatile
    private var closed = false

    suspend fun get(key: String): V? = mutex.withLock {
        ensureLoadedLocked()
        val stored = entries[key] ?: return@withLock null
        val ttlMillis = ttlForValue(stored.value)
        if (!isEntryFresh(stored.storedAtEpochMs, stored.expiresAtEpochMs, ttlMillis, wallClock.nowMillis())) {
            entries.remove(key)
            null
        } else {
            stored.value
        }
    }

    suspend fun put(key: String, value: V, ttlMillis: Long = defaultTtlMillis) {
        mutex.withLock {
            ensureLoadedLocked()
            val now = wallClock.nowMillis()
            entries[key] = StoredValue(
                value = value,
                storedAtEpochMs = now,
                expiresAtEpochMs = saturatedExpiry(now, ttlMillis),
            )
            trimToCapacityLocked()
            dirty = true
            if (debounceMillis <= 0L) {
                persistLocked()
                dirty = false
            } else {
                scheduleDebouncedPersistLocked()
            }
        }
    }

    suspend fun invalidate(key: String): Boolean = mutex.withLock {
        ensureLoadedLocked()
        val removed = entries.remove(key) != null
        if (removed) {
            dirty = true
            if (debounceMillis <= 0L) {
                persistLocked()
                dirty = false
            } else {
                scheduleDebouncedPersistLocked()
            }
        }
        removed
    }

    suspend fun clear() {
        mutex.withLock {
            ensureLoadedLocked()
            debounceJob?.cancel()
            debounceJob = null
            entries.clear()
            dirty = false
            withContext(ioDispatcher) {
                if (!file.delete()) {
                    file.writeText(codec.encode(emptyList()))
                }
            }
        }
    }

    /** Writes any pending changes immediately, cancelling the debounce timer first. */
    suspend fun flush() {
        mutex.withLock {
            debounceJob?.cancel()
            debounceJob = null
            if (!dirty) return@withLock
            persistLocked()
            dirty = false
        }
    }

    /** Cancels any pending debounced write and releases the internally owned coroutine scope. */
    fun close() {
        closed = true
        val job = debounceJob
        debounceJob = null
        job?.cancel()
        if (ownsScope) cacheScope.cancel()
    }

    private suspend fun ensureLoadedLocked() {
        if (loaded) return
        val text = withContext(ioDispatcher) { file.readTextOrNull() }
        if (!text.isNullOrBlank()) {
            val decoded = runCatching { codec.decode(text) }.getOrNull()
            if (decoded != null) {
                val now = wallClock.nowMillis()
                decoded.forEach { entry ->
                    if (entry.key.isBlank()) return@forEach
                    val ttlMillis = ttlForValue(entry.value)
                    if (!isEntryFresh(entry.storedAtEpochMs, entry.expiresAtEpochMs, ttlMillis, now)) {
                        return@forEach
                    }
                    entries[entry.key] = StoredValue(
                        value = entry.value,
                        storedAtEpochMs = entry.storedAtEpochMs,
                        expiresAtEpochMs = entry.expiresAtEpochMs,
                    )
                }
                trimToCapacityLocked()
            }
        }
        loaded = true
    }

    private suspend fun persistLocked() {
        val snapshot = entries.map { (key, stored) ->
            PersistentTtlEntry(
                key = key,
                value = stored.value,
                storedAtEpochMs = stored.storedAtEpochMs,
                expiresAtEpochMs = stored.expiresAtEpochMs,
            )
        }
        val payload = codec.encode(snapshot)
        withContext(ioDispatcher) { file.writeText(payload) }
    }

    private fun scheduleDebouncedPersistLocked() {
        if (closed) return
        if (debounceJob?.isActive == true) return
        if (!cacheScope.isActive) return
        val job = cacheScope.launch {
            delay(debounceMillis)
            val self = coroutineContext[Job]
            mutex.withLock {
                if (dirty && !closed) {
                    try {
                        persistLocked()
                        dirty = false
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Keep dirty so a later flush or put retries the write.
                    }
                }
                if (debounceJob === self) debounceJob = null
            }
        }
        debounceJob = job
    }

    private fun trimToCapacityLocked() {
        while (entries.size > maxEntries) {
            val iterator = entries.entries.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }

    private fun isEntryFresh(storedAt: Long, expiresAt: Long, ttlMillis: Long, now: Long): Boolean {
        if (storedAt < 0L || storedAt > now) return false
        if (expiresAt <= storedAt) return false
        if (expiresAt - storedAt > ttlMillis) return false
        if (now - storedAt >= ttlMillis) return false
        return now < expiresAt
    }

    private fun saturatedExpiry(now: Long, ttlMillis: Long): Long =
        if (now > Long.MAX_VALUE - ttlMillis) Long.MAX_VALUE else now + ttlMillis

    private data class StoredValue<V>(
        val value: V,
        val storedAtEpochMs: Long,
        val expiresAtEpochMs: Long,
    )

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 500
        const val DEFAULT_TTL_MILLIS: Long = 24L * 60L * 60L * 1000L
        const val DEFAULT_DEBOUNCE_MILLIS: Long = 500L
    }
}
