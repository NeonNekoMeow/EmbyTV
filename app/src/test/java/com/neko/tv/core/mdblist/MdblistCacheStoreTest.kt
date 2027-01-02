package com.neko.tv.core.mdblist

import com.neko.tv.core.common.WallClock
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MdblistCacheStoreTest {

    @Test
    fun store_expiresExactly24hAfterWrite_andSurvivesRestart() = runBlocking {
        val file = tempFile()
        val start = 1_700_000_000_000L
        val clock = FakeWallClock(start)
        val store = MdblistCacheStore(file, clock, debounceMillis = 0L)
        val ratings = MdblistRatings(imdb = 8.6, tmdb = 8.2, rottenTomatoes = 94.0, metacritic = 78.0)
        store.putRatings("key", ratings)

        clock.now = start + MdblistCacheStore.TTL_MILLIS - 1_000L
        assertEquals(ratings, MdblistCacheStore(file, clock, debounceMillis = 0L).getRatings("key"))

        clock.now = start + MdblistCacheStore.TTL_MILLIS
        assertNull(MdblistCacheStore(file, clock, debounceMillis = 0L).getRatings("key"))
    }

    @Test
    fun store_rejectsClockRollback_evictsLru_andClearsDisk() = runBlocking {
        val file = tempFile()
        val clock = FakeWallClock(1_700_000_000_000L)
        val store = MdblistCacheStore(file, clock, debounceMillis = 0L)
        store.putRatings("key", MdblistRatings(imdb = 8.0))
        clock.now = 1_699_999_000_000L
        assertNull(MdblistCacheStore(file, clock, debounceMillis = 0L).getRatings("key"))
        clock.now = 1_700_000_000_000L

        val lruFile = tempFile()
        val fresh = MdblistCacheStore(lruFile, clock, debounceMillis = 0L)
        val total = MdblistCacheStore.MAX_ENTRIES + 1
        for (i in 0 until total) {
            fresh.putRatings("k:$i", MdblistRatings(imdb = i.toDouble()))
        }
        assertNull(fresh.getRatings("k:0"))
        assertTrue(fresh.getRatings("k:${total - 1}") != null)

        fresh.clear()
        assertNull(MdblistCacheStore(lruFile, clock, debounceMillis = 0L).getRatings("k:${total - 1}"))
        assertTrue(!lruFile.exists())
    }

    @Test
    fun store_ignoresCorruptOrUnknownVersionFiles() = runBlocking {
        val file = tempFile()
        val clock = FakeWallClock(1_700_000_000_000L)
        file.writeText("not-json")
        val corrupt = MdblistCacheStore(file, clock, debounceMillis = 0L)
        assertNull(corrupt.getRatings("key"))
        corrupt.putRatings("key", MdblistRatings(tmdb = 7.4))
        assertEquals(7.4, MdblistCacheStore(file, clock, debounceMillis = 0L).getRatings("key")?.tmdb!!, 0.0001)

        file.writeText("""{"version":99,"entries":[{"key":"key","storedAtEpochMs":1,"expiresAtEpochMs":2,"imdb":9.0}]}""")
        assertNull(MdblistCacheStore(file, clock, debounceMillis = 0L).getRatings("key"))
    }

    private fun tempFile(): File =
        File.createTempFile("mdblist-store-", ".json").also { it.delete() }

    private class FakeWallClock(var now: Long) : WallClock {
        override fun nowMillis(): Long = now
    }
}
