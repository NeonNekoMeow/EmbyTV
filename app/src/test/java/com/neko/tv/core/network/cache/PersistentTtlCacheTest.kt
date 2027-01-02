package com.neko.tv.core.network.cache

import com.neko.tv.core.common.WallClock
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PersistentTtlCacheTest {

    @Test
    fun cache_coalescesRapidPutsIntoSingleWrite_andPersistedEntriesReload() = runTest {
        val file = tempFile()
        val clock = FakeWallClock(START)
        val codec = TestCodec()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cache = PersistentTtlCache(
            file = AtomicJsonFile(file),
            wallClock = clock,
            codec = codec,
            maxEntries = 10,
            ttlMillis = TTL_MILLIS,
            ioDispatcher = dispatcher,
            debounceMillis = 500L,
            scope = scope,
        )

        repeat(5) { cache.put("k$it", "v$it") }
        assertEquals(0, codec.encodeCount)
        assertFalse(file.exists())

        advanceTimeBy(499L)
        runCurrent()
        assertEquals(0, codec.encodeCount)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, codec.encodeCount)
        assertTrue(file.exists())

        val restartedCodec = TestCodec()
        val restarted = newCache(file, clock, restartedCodec)
        repeat(5) { assertEquals("v$it", restarted.get("k$it")) }
        assertEquals(0, restartedCodec.encodeCount)
        scope.cancel()
    }

    @Test
    fun cache_debounceZeroWritesSynchronously_andFlushWritesPendingChangesImmediately() = runTest {
        val syncFile = tempFile()
        val clock = FakeWallClock(START)
        val syncCodec = TestCodec()
        val syncCache = newCache(syncFile, clock, syncCodec)
        syncCache.put("a", "1")
        syncCache.put("b", "2")
        assertEquals(2, syncCodec.encodeCount)
        assertEquals("1", newCache(syncFile, clock, TestCodec()).get("a"))
        assertEquals("2", newCache(syncFile, clock, TestCodec()).get("b"))

        val file = tempFile()
        val codec = TestCodec()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cache = PersistentTtlCache(
            file = AtomicJsonFile(file),
            wallClock = clock,
            codec = codec,
            maxEntries = 10,
            ttlMillis = TTL_MILLIS,
            ioDispatcher = dispatcher,
            debounceMillis = 5_000L,
            scope = scope,
        )
        cache.put("a", "1")
        cache.put("b", "2")
        assertEquals(0, codec.encodeCount)
        assertFalse(file.exists())

        cache.flush()
        assertEquals(1, codec.encodeCount)
        assertTrue(file.exists())

        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(1, codec.encodeCount)

        val restarted = newCache(file, clock, TestCodec())
        assertEquals("1", restarted.get("a"))
        assertEquals("2", restarted.get("b"))
        scope.cancel()
    }

    @Test
    fun cache_evictsOldestBeyondCapacity_andPersistsEviction() = runTest {
        val file = tempFile()
        val clock = FakeWallClock(START)
        val cache = newCache(file, clock, TestCodec(), maxEntries = 3)
        repeat(4) { cache.put("k$it", "v$it") }

        assertNull(cache.get("k0"))
        val restarted = newCache(file, clock, TestCodec(), maxEntries = 3)
        assertNull(restarted.get("k0"))
        assertEquals("v1", restarted.get("k1"))
        assertEquals("v2", restarted.get("k2"))
        assertEquals("v3", restarted.get("k3"))
    }

    @Test
    fun cache_expiresAtTtlBoundary_andReadsDoNotExtendTtl() = runTest {
        val file = tempFile()
        val start = 1_700_000_000_000L
        val clock = FakeWallClock(start)
        val cache = newCache(file, clock, TestCodec())

        cache.put("k", "v")
        clock.now = start + TTL_MILLIS - 1_000L
        assertEquals("v", newCache(file, clock, TestCodec()).get("k"))

        clock.now = start + TTL_MILLIS - 1_000L
        assertEquals("v", cache.get("k"))
        clock.now = start + TTL_MILLIS
        assertNull(cache.get("k"))
        assertNull(newCache(file, clock, TestCodec()).get("k"))
    }

    @Test
    fun cache_rejectsFutureRollbackAndTamperedExpiryOnLoad() = runTest {
        val clock = FakeWallClock(START)
        val futureFile = tempFile()
        futureFile.writeText(
            "version=1\nfuture\tv\t${START + 10L}\t${START + 10L + TTL_MILLIS}\n",
        )
        assertNull(newCache(futureFile, clock, TestCodec()).get("future"))

        val overlongFile = tempFile()
        overlongFile.writeText(
            "version=1\nlong\tv\t$START\t${START + TTL_MILLIS + 1L}\n",
        )
        assertNull(newCache(overlongFile, clock, TestCodec()).get("long"))

        val backwardsFile = tempFile()
        backwardsFile.writeText(
            "version=1\nback\tv\t$START\t${START - 1L}\n",
        )
        assertNull(newCache(backwardsFile, clock, TestCodec()).get("back"))
    }

    @Test
    fun cache_rebuildsSilentlyFromCorruptOrUnsupportedVersionFiles() = runTest {
        val clock = FakeWallClock(START)
        val corruptFile = tempFile()
        corruptFile.writeText("{broken")
        val corruptCodec = TestCodec()
        val corrupt = newCache(corruptFile, clock, corruptCodec)
        assertNull(corrupt.get("key"))
        corrupt.put("key", "value")
        assertEquals(1, corruptCodec.encodeCount)
        assertEquals("value", newCache(corruptFile, clock, TestCodec()).get("key"))

        val versionedFile = tempFile()
        versionedFile.writeText("version=99\nkey\tvalue\t$START\t${START + TTL_MILLIS}\n")
        val versioned = newCache(versionedFile, clock, TestCodec())
        assertNull(versioned.get("key"))
        versioned.put("key", "rebuilt")
        assertEquals("rebuilt", newCache(versionedFile, clock, TestCodec()).get("key"))
    }

    @Test
    fun cache_clearDeletesFileAndCancelsPendingDebounceWithoutWritingBack() = runTest {
        val file = tempFile()
        val clock = FakeWallClock(START)
        val codec = TestCodec()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cache = PersistentTtlCache(
            file = AtomicJsonFile(file),
            wallClock = clock,
            codec = codec,
            maxEntries = 10,
            ttlMillis = TTL_MILLIS,
            ioDispatcher = dispatcher,
            debounceMillis = 500L,
            scope = scope,
        )

        cache.put("a", "1")
        advanceTimeBy(500L)
        runCurrent()
        assertEquals(1, codec.encodeCount)
        assertTrue(file.exists())

        cache.put("b", "2")
        cache.clear()
        assertFalse(file.exists())
        assertEquals(1, codec.encodeCount)

        advanceTimeBy(5_000L)
        runCurrent()
        assertFalse(file.exists())
        assertEquals(1, codec.encodeCount)
        assertNull(cache.get("a"))
        scope.cancel()
    }

    @Test
    fun cache_closeAndScopeCancelDuringDebounceDoNotWriteDirtyData() = runTest {
        val clock = FakeWallClock(START)
        val dispatcher = UnconfinedTestDispatcher(testScheduler)

        val closedFile = tempFile()
        val closedCodec = TestCodec()
        val closedScope = CoroutineScope(SupervisorJob() + dispatcher)
        val closedCache = PersistentTtlCache(
            file = AtomicJsonFile(closedFile),
            wallClock = clock,
            codec = closedCodec,
            maxEntries = 10,
            ttlMillis = TTL_MILLIS,
            ioDispatcher = dispatcher,
            debounceMillis = 500L,
            scope = closedScope,
        )
        closedCache.put("a", "1")
        closedCache.close()
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(0, closedCodec.encodeCount)
        assertFalse(closedFile.exists())

        val cancelledFile = tempFile()
        val cancelledCodec = TestCodec()
        val cancelledScope = CoroutineScope(SupervisorJob() + dispatcher)
        val cancelledCache = PersistentTtlCache(
            file = AtomicJsonFile(cancelledFile),
            wallClock = clock,
            codec = cancelledCodec,
            maxEntries = 10,
            ttlMillis = TTL_MILLIS,
            ioDispatcher = dispatcher,
            debounceMillis = 500L,
            scope = cancelledScope,
        )
        cancelledCache.put("b", "2")
        cancelledScope.cancel()
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(0, cancelledCodec.encodeCount)
        assertFalse(cancelledFile.exists())

        cancelledCache.flush()
        assertEquals(1, cancelledCodec.encodeCount)
        assertEquals("2", newCache(cancelledFile, clock, TestCodec()).get("b"))
    }

    @Test
    fun cache_invalidateRemovesOnlyRequestedKeyAndPersists() = runTest {
        val file = tempFile()
        val clock = FakeWallClock(START)
        val cache = newCache(file, clock, TestCodec())
        cache.put("a", "1")
        cache.put("b", "2")

        assertTrue(cache.invalidate("a"))
        assertFalse(cache.invalidate("a"))

        val restarted = newCache(file, clock, TestCodec())
        assertNull(restarted.get("a"))
        assertEquals("2", restarted.get("b"))
    }

    private fun newCache(
        file: File,
        clock: FakeWallClock,
        codec: TestCodec,
        maxEntries: Int = 10,
        ttlMillis: Long = TTL_MILLIS,
        debounceMillis: Long = 0L,
        ioDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        scope: CoroutineScope? = null,
    ): PersistentTtlCache<String> = PersistentTtlCache(
        file = AtomicJsonFile(file),
        wallClock = clock,
        codec = codec,
        maxEntries = maxEntries,
        ttlMillis = ttlMillis,
        ioDispatcher = ioDispatcher,
        debounceMillis = debounceMillis,
        scope = scope,
    )

    private fun tempFile(): File =
        File.createTempFile("persistent-ttl-", ".json").also { it.delete() }

    private class FakeWallClock(var now: Long) : WallClock {
        override fun nowMillis(): Long = now
    }

    private class TestCodec : PersistentTtlCodec<String> {
        var encodeCount = 0
        var decodeCount = 0

        override fun encode(entries: List<PersistentTtlEntry<String>>): String {
            encodeCount++
            return buildString {
                append("version=1\n")
                entries.forEach { entry ->
                    append(entry.key)
                    append('\t')
                    append(entry.value)
                    append('\t')
                    append(entry.storedAtEpochMs)
                    append('\t')
                    append(entry.expiresAtEpochMs)
                    append('\n')
                }
            }
        }

        override fun decode(text: String): List<PersistentTtlEntry<String>>? {
            decodeCount++
            val lines = text.lines()
            if (lines.firstOrNull() != "version=1") return null
            val entries = mutableListOf<PersistentTtlEntry<String>>()
            for (line in lines.drop(1)) {
                if (line.isBlank()) continue
                val parts = line.split('\t')
                if (parts.size != 4) return null
                val storedAt = parts[2].toLongOrNull() ?: return null
                val expiresAt = parts[3].toLongOrNull() ?: return null
                entries += PersistentTtlEntry(parts[0], parts[1], storedAt, expiresAt)
            }
            return entries
        }
    }

    private companion object {
        const val START = 1_700_000_000_000L
        const val TTL_MILLIS = 24L * 60L * 60L * 1000L
    }
}
