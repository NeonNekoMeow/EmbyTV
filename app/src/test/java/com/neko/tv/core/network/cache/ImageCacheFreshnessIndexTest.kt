package com.neko.tv.core.network.cache

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageCacheFreshnessIndexTest {

    @Test
    fun policy_freshUntil24h_doesNotExtendOnRead_andForcesRefreshAtBoundary() {
        val start = 1_700_000_000_000L
        val ttl = ImageCacheFreshnessPolicy.TTL_MILLIS
        assertFalse(ImageCacheFreshnessPolicy.isFresh(start, null))
        assertFalse(ImageCacheFreshnessPolicy.shouldForceRefresh(start, null))
        assertTrue(ImageCacheFreshnessPolicy.isFresh(start, start))
        assertTrue(ImageCacheFreshnessPolicy.isFresh(start + ttl - 1L, start))
        assertFalse(ImageCacheFreshnessPolicy.isFresh(start + ttl, start))
        assertTrue(ImageCacheFreshnessPolicy.shouldForceRefresh(start + ttl, start))
        // Clock moved backwards: treat as stale so the next fetch repairs the timestamp.
        assertFalse(ImageCacheFreshnessPolicy.isFresh(start - 1L, start))
        assertTrue(ImageCacheFreshnessPolicy.shouldForceRefresh(start - 1L, start))
    }

    @Test
    fun index_persistsAcrossRestart_storesOnlyHashes_andClearDeletesFile() = runBlocking {
        val file = tempFile()
        val url = "https://image.tmdb.org/t/p/w500/poster.jpg"
        val index = ImageCacheFreshnessIndex(file, autoPersist = false)
        assertNull(index.get(url))
        index.markFetched(url, 1_000L)
        assertEquals(1_000L, index.get(url))
        index.flush()
        assertTrue(file.exists())
        val raw = file.readText()
        assertFalse(raw.contains("image.tmdb.org"))
        assertTrue(raw.contains(ImageCacheFreshnessIndex.keyFor(url)))

        val restarted = ImageCacheFreshnessIndex(file, autoPersist = false)
        assertEquals(1_000L, restarted.get(url))
        restarted.clear()
        assertFalse(file.exists())
        val cleared = ImageCacheFreshnessIndex(file, autoPersist = false)
        assertNull(cleared.get(url))
    }

    @Test
    fun index_refreshReplacesTimestamp_andLruEvictsOldestAtCapacity() = runBlocking {
        val file = tempFile()
        val index = ImageCacheFreshnessIndex(file, autoPersist = false)
        val url = "https://example.com/a.jpg"
        index.markFetched(url, 1_000L)
        index.markFetched(url, 5_000L)
        assertEquals(5_000L, index.get(url))

        val overflow = ImageCacheFreshnessIndex.MAX_ENTRIES + 1
        for (i in 0 until overflow) {
            index.markFetched("https://example.com/$i.jpg", i.toLong())
        }
        index.flush()
        val restarted = ImageCacheFreshnessIndex(file, autoPersist = false)
        assertNull(restarted.get("https://example.com/a.jpg"))
        assertNull(restarted.get("https://example.com/0.jpg"))
        assertEquals((overflow - 1).toLong(), restarted.get("https://example.com/${overflow - 1}.jpg"))
    }

    @Test
    fun index_ignoresCorruptOrUnknownVersionFiles_andRebuilds() = runBlocking {
        val file = tempFile()
        file.writeText("{not valid json")
        val corrupt = ImageCacheFreshnessIndex(file, autoPersist = false)
        assertNull(corrupt.get("https://example.com/a.jpg"))
        corrupt.markFetched("https://example.com/a.jpg", 42L)
        corrupt.flush()
        assertEquals(42L, ImageCacheFreshnessIndex(file, autoPersist = false).get("https://example.com/a.jpg"))

        file.writeText("""{"version":99,"entries":[{"hash":"x","fetchedAtEpochMs":1}]}""")
        val wrongVersion = ImageCacheFreshnessIndex(file, autoPersist = false)
        assertNull(wrongVersion.get("https://example.com/a.jpg"))
    }

    private fun tempFile(): File =
        File.createTempFile("image-freshness-", ".json").also { it.delete() }
}
