package com.neko.tv.core.leaderboard

import com.neko.tv.core.common.WallClock
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LeaderboardCacheStoreTest {

    private fun item(id: String, rank: Int = 1) = LeaderboardItem(
        source = LeaderboardSource.DOUBAN,
        sourceId = id,
        lookupKey = "douban:$id",
        rank = rank,
        title = "Title $id",
        year = 2024,
        mediaType = "movie",
        rating = 8.1,
        coverUrl = "https://img9.doubanio.com/p$id.jpg",
        tag = LeaderboardTag.DOUBAN_MOVIE,
    )

    @Test
    fun store_expiresExactly24hAfterWrite_readsNeverRenew_andSurvivesRestart() = runBlocking {
        val file = tempFile()
        val start = 1_700_000_000_000L
        val clock = FakeWallClock(start)
        val store = LeaderboardCacheStore(file, clock)
        store.put(LeaderboardCacheStore.KEY_DOUBAN_MOVIES, listOf(item("1"), item("2", 2)))

        clock.now = start + LeaderboardCacheStore.TTL_MILLIS - 1_000L
        val reloaded = LeaderboardCacheStore(file, clock)
        assertEquals(listOf("1", "2"), reloaded.get(LeaderboardCacheStore.KEY_DOUBAN_MOVIES)?.map { it.sourceId })

        // Reading at mid-life does not extend the original 24h window.
        clock.now = start + LeaderboardCacheStore.TTL_MILLIS / 2
        assertEquals(2, reloaded.get(LeaderboardCacheStore.KEY_DOUBAN_MOVIES)?.size)
        clock.now = start + LeaderboardCacheStore.TTL_MILLIS
        assertNull(LeaderboardCacheStore(file, clock).get(LeaderboardCacheStore.KEY_DOUBAN_MOVIES))
    }

    @Test
    fun store_rejectsClockRollback_evictsLru_andClearsDisk() = runBlocking {
        val file = tempFile()
        val clock = FakeWallClock(1_700_000_000_000L)
        val store = LeaderboardCacheStore(file, clock)
        store.put("key", listOf(item("1")))
        clock.now = 1_699_999_000_000L
        assertNull(LeaderboardCacheStore(file, clock).get("key"))
        clock.now = 1_700_000_000_000L

        val lruFile = tempFile()
        val fresh = LeaderboardCacheStore(lruFile, clock)
        val total = LeaderboardCacheStore.MAX_ENTRIES + 1
        for (i in 0 until total) {
            fresh.put("k:$i", listOf(item("$i")))
        }
        assertNull(fresh.get("k:0"))
        assertTrue(fresh.get("k:${total - 1}") != null)

        fresh.clear()
        assertNull(LeaderboardCacheStore(lruFile, clock).get("k:${total - 1}"))
        assertTrue(!lruFile.exists())
    }

    @Test
    fun store_ignoresEmptyPut_corruptAndUnknownVersionFiles() = runBlocking {
        val file = tempFile()
        val clock = FakeWallClock(1_700_000_000_000L)
        val store = LeaderboardCacheStore(file, clock)
        store.put("empty", emptyList())
        assertNull(store.get("empty"))
        store.put(" ", listOf(item("1")))
        assertNull(store.get(" "))

        file.writeText("not-json")
        val corrupt = LeaderboardCacheStore(file, clock)
        assertNull(corrupt.get("key"))
        corrupt.put("key", listOf(item("1")))
        assertEquals(listOf("1"), LeaderboardCacheStore(file, clock).get("key")?.map { it.sourceId })

        file.writeText(
            """{"version":99,"entries":[{"key":"key","storedAtEpochMs":1,"expiresAtEpochMs":2,"items":[]}]}""",
        )
        assertNull(LeaderboardCacheStore(file, clock).get("key"))
    }

    private fun tempFile(): File =
        File.createTempFile("leaderboard-store-", ".json").also { it.delete() }

    private class FakeWallClock(var now: Long) : WallClock {
        override fun nowMillis(): Long = now
    }
}
