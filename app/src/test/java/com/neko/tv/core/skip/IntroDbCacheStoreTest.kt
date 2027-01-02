package com.neko.tv.core.skip

import com.neko.tv.core.common.WallClock
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntroDbCacheStoreTest {

    @Test
    fun store_expiresPositiveAfter24h_andNoDataAfter1h_withoutExtendingOnRead() = runBlocking {
        val file = tempFile()
        val start = 1_700_000_000_000L
        val clock = FakeWallClock(start)
        val store = IntroDbCacheStore(file, clock, debounceMillis = 0L)
        val segment = SkipSegment("intro:0:30000:90000", SkipSegmentKind.INTRO, 30_000L, 90_000L)
        store.put("positive", listOf(segment))
        store.putNoData("none")

        clock.now = start + IntroDbCacheStore.NO_DATA_TTL_MILLIS - 1_000L
        val restarted = IntroDbCacheStore(file, clock, debounceMillis = 0L)
        assertEquals(CachedSkipLookup(listOf(segment), noData = false), restarted.get("positive"))
        assertEquals(CachedSkipLookup(emptyList(), noData = true), restarted.get("none"))
        assertEquals(CachedSkipLookup(listOf(segment), noData = false), restarted.get("positive"))

        clock.now = start + IntroDbCacheStore.NO_DATA_TTL_MILLIS
        assertNull(IntroDbCacheStore(file, clock, debounceMillis = 0L).get("none"))
        assertNotNull(IntroDbCacheStore(file, clock, debounceMillis = 0L).get("positive"))

        clock.now = start + IntroDbCacheStore.TTL_MILLIS
        assertNull(IntroDbCacheStore(file, clock, debounceMillis = 0L).get("positive"))
    }

    @Test
    fun store_dropsInvalidSegments_andCapsSegmentsPerEntry() = runBlocking {
        val file = tempFile()
        val clock = FakeWallClock(1_700_000_000_000L)
        val store = IntroDbCacheStore(file, clock, debounceMillis = 0L)
        val valid = SkipSegment("intro", SkipSegmentKind.INTRO, 10_000L, 20_000L)
        val noEnd = SkipSegment("credits", SkipSegmentKind.CREDITS, 50_000L, null)
        val invalidEnd = SkipSegment("bad-end", SkipSegmentKind.CREDITS, 30_000L, 20_000L)
        val negativeStart = SkipSegment("bad-start", SkipSegmentKind.INTRO, -1L, 20_000L)
        store.put("mixed", listOf(valid, invalidEnd, negativeStart, noEnd))

        val loaded = IntroDbCacheStore(file, clock, debounceMillis = 0L).get("mixed")
        assertEquals(listOf(valid, noEnd), loaded?.segments)
        assertFalse(loaded?.noData ?: true)

        val many = (0 until IntroDbCacheStore.MAX_SEGMENTS_PER_ENTRY + 4).map {
            SkipSegment("s$it", SkipSegmentKind.INTRO, it.toLong() * 1_000L, it.toLong() * 1_000L + 500L)
        }
        store.put("many", many)
        assertEquals(
            many.take(IntroDbCacheStore.MAX_SEGMENTS_PER_ENTRY),
            IntroDbCacheStore(file, clock, debounceMillis = 0L).get("many")?.segments,
        )
    }

    @Test
    fun store_rejectsFutureTimestampsAndEvictsOldestBeyondCapacity() = runBlocking {
        val file = tempFile()
        val start = 1_700_000_000_000L
        val clock = FakeWallClock(start)
        val store = IntroDbCacheStore(file, clock, debounceMillis = 0L)
        val segment = SkipSegment("intro", SkipSegmentKind.INTRO, 1_000L, 2_000L)
        store.put("key", listOf(segment))

        clock.now = start - 1L
        assertNull(IntroDbCacheStore(file, clock, debounceMillis = 0L).get("key"))
        clock.now = start

        val lruFile = tempFile()
        val fresh = IntroDbCacheStore(lruFile, clock, debounceMillis = 0L)
        val total = IntroDbCacheStore.MAX_ENTRIES + 1
        for (i in 0 until total) {
            fresh.put("k:$i", listOf(SkipSegment("s$i", SkipSegmentKind.INTRO, i.toLong(), i.toLong() + 1L)))
        }
        val restarted = IntroDbCacheStore(lruFile, clock, debounceMillis = 0L)
        assertNull(restarted.get("k:0"))
        assertNotNull(restarted.get("k:${total - 1}"))
    }

    @Test
    fun store_rebuildsFromCorruptOrUnknownVersionFiles() = runBlocking {
        val file = tempFile()
        val clock = FakeWallClock(1_700_000_000_000L)
        val segment = SkipSegment("intro", SkipSegmentKind.INTRO, 1_000L, 2_000L)
        file.writeText("not-json")

        val corrupt = IntroDbCacheStore(file, clock, debounceMillis = 0L)
        assertNull(corrupt.get("key"))
        corrupt.put("key", listOf(segment))
        assertEquals(
            listOf(segment),
            IntroDbCacheStore(file, clock, debounceMillis = 0L).get("key")?.segments,
        )

        file.writeText(
            """{"version":99,"entries":[{"key":"key","segments":[],"noData":true,"storedAtEpochMs":1,"expiresAtEpochMs":2}]}""",
        )
        assertNull(IntroDbCacheStore(file, clock, debounceMillis = 0L).get("key"))
    }

    @Test
    fun store_debouncesWritesAndFlushPersistsImmediately() = runBlocking {
        val file = tempFile()
        val clock = FakeWallClock(1_700_000_000_000L)
        val segment = SkipSegment("intro", SkipSegmentKind.INTRO, 1_000L, 2_000L)
        val store = IntroDbCacheStore(file, clock, debounceMillis = 60_000L)

        store.put("key", listOf(segment))
        assertFalse(file.exists())
        assertTrue(store.get("key")?.segments == listOf(segment))

        store.flush()
        assertTrue(file.exists())
        assertEquals(
            listOf(segment),
            IntroDbCacheStore(file, clock, debounceMillis = 0L).get("key")?.segments,
        )
    }

    private fun tempFile(): File =
        File.createTempFile("introdb-store-", ".json").also { it.delete() }

    private class FakeWallClock(var now: Long) : WallClock {
        override fun nowMillis(): Long = now
    }
}
