package com.neko.tv.core.network.cache

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TtlCacheTest {

    private val clock = FakeClock(startMillis = 1_000L)

    private fun <V : Any> cache(maxEntries: Int = TtlCache.DEFAULT_MAX_ENTRIES): TtlCache<String, V> =
        TtlCache(maxEntries = maxEntries, clock = clock::now)

    @Test
    fun value_isReturnedUntilTtlBoundary_andExpiresExactlyAtDeadline() {
        val cache = cache<String>()
        cache.put("home:resume:u1", "resume-payload", ttlMillis = 60_000L)

        clock.advanceBy(59_999L)
        assertEquals("resume-payload", cache.get("home:resume:u1"))

        clock.advanceBy(1L)
        assertNull(cache.get("home:resume:u1"))
        assertEquals(0, cache.size)
    }

    @Test
    fun get_doesNotExtendTtl() {
        val cache = cache<String>()
        cache.put("views:u1", "views", ttlMillis = 1_000L)

        clock.advanceBy(600L)
        assertEquals("views", cache.get("views:u1"))

        // 600ms read + 400ms later = original 1000ms TTL, not 1600ms.
        clock.advanceBy(400L)
        assertNull(cache.get("views:u1"))
    }

    @Test
    fun put_overwritesValue_andRestartsTtl() {
        val cache = cache<String>()
        cache.put("system:info", "stale", ttlMillis = 1_000L)
        clock.advanceBy(900L)

        cache.put("system:info", "fresh", ttlMillis = 1_000L)
        clock.advanceBy(999L)
        assertEquals("fresh", cache.get("system:info"))

        clock.advanceBy(1L)
        assertNull(cache.get("system:info"))
    }

    @Test
    fun capacityLimit_evictsLeastRecentlyUsedEntry() {
        val cache = cache<String>(maxEntries = 2)
        cache.put("a", "A", 60_000L)
        cache.put("b", "B", 60_000L)

        // Touch "a" so "b" becomes the least recently used entry.
        assertEquals("A", cache.get("a"))

        cache.put("c", "C", 60_000L)

        assertEquals(2, cache.size)
        assertNotNull(cache.get("a"))
        assertNull(cache.get("b"))
        assertEquals("C", cache.get("c"))
    }

    @Test
    fun expiredEntries_arePurgedBeforeCapacityEviction() {
        val cache = cache<String>(maxEntries = 2)
        cache.put("short-lived", "A", ttlMillis = 100L)
        cache.put("long-lived", "B", ttlMillis = 5_000L)
        clock.advanceBy(100L)

        cache.put("new", "C", ttlMillis = 1_000L)

        assertEquals(2, cache.size)
        assertNull(cache.get("short-lived"))
        assertEquals("B", cache.get("long-lived"))
        assertEquals("C", cache.get("new"))
    }

    @Test
    fun invalidate_removesExactlyOneKey() {
        val cache = cache<String>()
        listOf(
            "home:resume:u1",
            "home:nextup:u1",
            "views:u1",
            "system:info",
        ).forEach { key -> cache.put(key, "value:$key", 60_000L) }

        assertTrue(cache.invalidate("home:resume:u1"))
        assertFalse(cache.invalidate("home:resume:u1"))

        assertNull(cache.get("home:resume:u1"))
        assertEquals("value:home:nextup:u1", cache.get("home:nextup:u1"))
        assertEquals("value:views:u1", cache.get("views:u1"))
        assertEquals("value:system:info", cache.get("system:info"))
        assertEquals(3, cache.size)
    }

    @Test
    fun invalidate_expiredButUnpurgedEntry_returnsFalse_andRemovesIt() {
        val cache = cache<String>()
        cache.put("home:resume:u1", "resume-payload", ttlMillis = 100L)
        clock.advanceBy(100L)

        // No get() call, so the expired entry is still physically present.
        assertFalse(cache.invalidate("home:resume:u1"))
        assertNull(cache.get("home:resume:u1"))
        assertEquals(0, cache.size)

        cache.put("home:resume:u1", "fresh", ttlMillis = 100L)
        assertTrue(cache.invalidate("home:resume:u1"))
        assertFalse(cache.invalidate("home:resume:u1"))
    }

    @Test
    fun invalidateByPrefix_removesOnlyMatchingKeys_andKeepsSiblingPrefixes() {
        val cache = cache<String>()
        val keys = listOf(
            "home:resume:u1",
            "home:resume:u2",
            "home:nextup:u1",
            "views:u1",
            "item:detail:42",
            "item:details:42",
            "item:seasons:42",
            "system:info",
        )
        keys.forEach { key -> cache.put(key, "value:$key", 60_000L) }

        val removedResume = cache.invalidateByPrefix("home:resume:")

        assertEquals(2, removedResume)
        assertNull(cache.get("home:resume:u1"))
        assertNull(cache.get("home:resume:u2"))
        // Other home rows and every non-matching key survive untouched.
        assertEquals("value:home:nextup:u1", cache.get("home:nextup:u1"))
        assertEquals("value:views:u1", cache.get("views:u1"))
        assertEquals("value:item:detail:42", cache.get("item:detail:42"))
        assertEquals("value:item:details:42", cache.get("item:details:42"))
        assertEquals("value:item:seasons:42", cache.get("item:seasons:42"))
        assertEquals("value:system:info", cache.get("system:info"))
        assertEquals(6, cache.size)

        // "item:detail:" must not invalidate "item:details:42".
        val removedDetail = cache.invalidateByPrefix("item:detail:")
        assertEquals(1, removedDetail)
        assertNull(cache.get("item:detail:42"))
        assertNotNull(cache.get("item:details:42"))
        assertNotNull(cache.get("item:seasons:42"))
        assertEquals(5, cache.size)

        // Invalidation of an absent prefix changes nothing.
        assertEquals(0, cache.invalidateByPrefix("search:"))
        assertEquals(5, cache.size)
    }

    @Test
    fun invalidateByPrefix_supportsCustomKeySelector_forNonStringKeys() {
        data class CacheKey(val namespace: String, val id: String)

        val cache = TtlCache<CacheKey, String>(clock = clock::now)
        val resume = CacheKey("home:resume", "u1")
        val detail = CacheKey("item:detail", "42")
        val views = CacheKey("views", "u1")
        cache.put(resume, "resume", 60_000L)
        cache.put(detail, "detail", 60_000L)
        cache.put(views, "views", 60_000L)

        val removed = cache.invalidateByPrefix("home:resume") { "${it.namespace}:${it.id}" }

        assertEquals(1, removed)
        assertNull(cache.get(resume))
        assertEquals("detail", cache.get(detail))
        assertEquals("views", cache.get(views))
    }

    @Test
    fun removeExpired_dropsOnlyExpiredEntries() {
        val cache = cache<String>()
        cache.put("expired", "A", ttlMillis = 100L)
        cache.put("alive", "B", ttlMillis = 500L)
        clock.advanceBy(100L)

        val removed = cache.removeExpired()

        assertEquals(1, removed)
        assertNull(cache.get("expired"))
        assertEquals("B", cache.get("alive"))
        assertEquals(1, cache.size)
    }

    @Test
    fun clear_removesEveryEntry() {
        val cache = cache<String>()
        cache.put("a", "A", 60_000L)
        cache.put("b", "B", 60_000L)

        cache.clear()

        assertEquals(0, cache.size)
        assertNull(cache.get("a"))
        assertNull(cache.get("b"))
    }

    @Test
    fun clear_bumpsGeneration_andPutIfGenerationRejectsStaleWriters() {
        val cache = cache<String>()
        val beforeClear = cache.generation
        assertTrue(cache.putIfGeneration("fresh", "value", 60_000L, beforeClear))
        assertEquals("value", cache.get("fresh"))

        cache.clear()
        assertEquals(beforeClear + 1L, cache.generation)
        assertFalse(cache.putIfGeneration("stale", "value", 60_000L, beforeClear))
        assertNull(cache.get("stale"))

        assertTrue(cache.putIfGeneration("fresh", "value", 60_000L, cache.generation))
        assertEquals("value", cache.get("fresh"))
    }

    @Test
    fun defaultCapacity_isOneHundred_andBoundsInsertedEntries() {
        val cache = cache<Int>()
        assertEquals(100, TtlCache.DEFAULT_MAX_ENTRIES)

        repeat(150) { index -> cache.put("key:$index", index, ttlMillis = 60_000L) }

        assertEquals(100, cache.size)
        repeat(50) { index -> assertNull(cache.get("key:$index")) }
        repeat(50) { index -> assertEquals(index + 50, cache.get("key:${index + 50}")) }
    }

    @Test
    fun invalidArguments_areRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            TtlCache<String, String>(maxEntries = 0, clock = clock::now)
        }
        val cache = cache<String>()
        assertThrows(IllegalArgumentException::class.java) {
            cache.put("key", "value", ttlMillis = 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            cache.put("key", "value", ttlMillis = -5L)
        }
        assertEquals(0, cache.size)
    }

    @Test
    fun concurrentPutsAndGets_respectCapacityLimit() {
        val cache = cache<Int>(maxEntries = 50)
        val threads = 8
        val executor = Executors.newFixedThreadPool(threads)
        val startGate = CountDownLatch(1)
        try {
            val futures = (0 until threads).map { thread ->
                executor.submit {
                    startGate.await()
                    repeat(300) { index ->
                        val key = "key:${(thread * 31 + index) % 120}"
                        cache.put(key, index, ttlMillis = 60_000L)
                        cache.get("key:${(index * 7) % 120}")
                    }
                }
            }
            startGate.countDown()
            futures.forEach { future -> future.get(15, TimeUnit.SECONDS) }
            assertTrue(cache.size in 1..50)
        } finally {
            executor.shutdownNow()
        }
    }

    private class FakeClock(startMillis: Long) {
        private val currentMillis = AtomicLong(startMillis)

        fun now(): Long = currentMillis.get()

        fun advanceBy(deltaMillis: Long) {
            currentMillis.addAndGet(deltaMillis)
        }
    }
}
