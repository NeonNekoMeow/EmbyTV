package com.neko.tv.core.network.cache

import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe, bounded, in-memory TTL cache used to protect the Emby server from redundant
 * requests (home rows, library views, detail pages, server info, ...).
 *
 * Guarantees:
 * - At most [maxEntries] live entries are retained; least-recently-used entries are evicted
 *   first to keep memory bounded and prevent OOM.
 * - Every entry expires [ttlMillis] after insertion. Reads never extend the TTL.
 * - [invalidate] removes exactly one key; [invalidateByPrefix] removes exactly the keys whose
 *   selected string representation starts with the supplied prefix.
 * - All operations are serialized on an internal lock, so the cache can be shared between
 *   OkHttp threads, view models and coroutines without external synchronization.
 *
 * Keys are normally descriptive strings such as `"home:resume:<userId>"` or
 * `"views:<userId>"`; string prefixes should end with a delimiter (`"home:"`, `"item:42:"`)
 * so prefix invalidation stays precise.
 *
 * @param maxEntries hard capacity limit, 100 by default
 * @param clock monotonic time source in milliseconds; injectable for deterministic tests
 */
class TtlCache<K : Any, V : Any>(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    init {
        require(maxEntries > 0) { "maxEntries must be > 0, was $maxEntries" }
    }

    private val lock = Any()

    private val clearGeneration = AtomicLong(0L)

    // accessOrder = true keeps the least-recently-used entry at the head for capacity eviction.
    private val entries = LinkedHashMap<K, CacheEntry<V>>(16, 0.75f, true)

    /** Monotonic counter bumped on every [clear] so in-flight writers can reject stale puts. */
    val generation: Long
        get() = clearGeneration.get()

    /** Number of live (non-expired) entries currently held. */
    val size: Int
        get() = synchronized(lock) {
            purgeExpiredLocked(clock())
            entries.size
        }

    /** Returns the cached value if present and not expired; expired entries are dropped. */
    fun get(key: K): V? = synchronized(lock) {
        val entry = entries[key] ?: return null
        if (entry.isExpired(clock())) {
            entries.remove(key)
            null
        } else {
            entry.value
        }
    }

    /**
     * Stores [value] under [key] for [ttlMillis]. Overwrites any previous entry and restarts
     * its TTL. Expired entries are purged and LRU entries evicted when over capacity.
     */
    fun put(key: K, value: V, ttlMillis: Long) {
        require(ttlMillis > 0L) { "ttlMillis must be > 0, was $ttlMillis" }
        synchronized(lock) {
            putLocked(key, value, ttlMillis)
        }
    }

    /**
     * Stores [value] only when no [clear] happened after [expectedGeneration] was captured.
     * Returns true when the entry was written, false when it was rejected as stale.
     */
    fun putIfGeneration(
        key: K,
        value: V,
        ttlMillis: Long,
        expectedGeneration: Long,
    ): Boolean {
        require(ttlMillis > 0L) { "ttlMillis must be > 0, was $ttlMillis" }
        return synchronized(lock) {
            if (clearGeneration.get() != expectedGeneration) return@synchronized false
            putLocked(key, value, ttlMillis)
            true
        }
    }

    private fun putLocked(key: K, value: V, ttlMillis: Long) {
        val now = clock()
        purgeExpiredLocked(now)
        entries[key] = CacheEntry(
            value = value,
            expiresAtMillis = saturatedExpiry(now, ttlMillis),
        )
        while (entries.size > maxEntries) {
            val iterator = entries.entries.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }

    /** Removes exactly [key]. Returns true only if a live (non-expired) entry was present. */
    fun invalidate(key: K): Boolean = synchronized(lock) {
        val entry = entries[key] ?: return@synchronized false
        val expired = entry.isExpired(clock())
        entries.remove(key)
        !expired
    }

    /**
     * Removes every entry whose [keySelector] starts with [prefix] and returns how many were
     * removed. Unrelated keys are untouched. For string keys [keySelector] defaults to the
     * key itself, so `invalidateByPrefix("home:resume:")` only drops resume rows.
     */
    fun invalidateByPrefix(
        prefix: String,
        keySelector: (K) -> String = { it.toString() },
    ): Int = synchronized(lock) {
        var removed = 0
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (keySelector(entry.key).startsWith(prefix)) {
                iterator.remove()
                removed++
            }
        }
        removed
    }

    /** Drops all expired entries and returns how many were removed. */
    fun removeExpired(): Int = synchronized(lock) {
        purgeExpiredLocked(clock())
    }

    /** Removes every entry and bumps [generation]. */
    fun clear() = synchronized(lock) {
        clearGeneration.incrementAndGet()
        entries.clear()
    }

    private fun purgeExpiredLocked(now: Long): Int {
        var removed = 0
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().value.isExpired(now)) {
                iterator.remove()
                removed++
            }
        }
        return removed
    }

    private fun saturatedExpiry(now: Long, ttlMillis: Long): Long =
        if (now > Long.MAX_VALUE - ttlMillis) Long.MAX_VALUE else now + ttlMillis

    private data class CacheEntry<V : Any>(
        val value: V,
        val expiresAtMillis: Long,
    ) {
        fun isExpired(now: Long): Boolean = now >= expiresAtMillis
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 100
    }
}
