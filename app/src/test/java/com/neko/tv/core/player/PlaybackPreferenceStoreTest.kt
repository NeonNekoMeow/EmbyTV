package com.neko.tv.core.player

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackPreferenceStoreTest {

    @Test
    fun consecutiveSavesWithinDebounceWindow_coalesceIntoOneDataStoreWrite() = runTest {
        val file = FakePreferencesFile()
        val dataStore = FakePreferencesDataStore(file)
        val store = DataStorePlaybackPreferenceStore(dataStore, backgroundScope)

        store.save("key", StoredPlaybackPreferences(playbackSpeed = 1.0f))
        advanceTimeBy(100)
        store.save("key", StoredPlaybackPreferences(playbackSpeed = 1.25f))
        advanceTimeBy(100)
        store.save("key", StoredPlaybackPreferences(playbackSpeed = 1.5f))

        advanceTimeBy(299)
        runCurrent()
        assertEquals(0, file.writes.get())

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, file.writes.get())
        assertEquals(1.5f, store.get("key")?.playbackSpeed ?: 0f, 0.0001f)

        val rebuilt = DataStorePlaybackPreferenceStore(
            FakePreferencesDataStore(file),
            backgroundScope,
        )
        assertEquals(1.5f, rebuilt.get("key")?.playbackSpeed ?: 0f, 0.0001f)
    }

    @Test
    fun flush_persistsPendingSave_forRebuiltStoreOverSameFile() = runTest {
        val file = FakePreferencesFile()
        val dataStore = FakePreferencesDataStore(file)
        val store = DataStorePlaybackPreferenceStore(dataStore, backgroundScope)
        val key = playbackPreferenceKey("user-1", "http://server/emby", "movie-1", false, null)
        val preferences = StoredPlaybackPreferences(
            audioEmbyIndex = 2,
            hasSubtitleSelection = true,
            subtitleEmbyIndex = null,
            playbackSpeed = 1.5f,
            aspect = "4_3",
        )

        store.save(key, preferences)
        assertEquals(0, file.writes.get())

        store.flush()
        assertEquals(1, file.writes.get())

        val rebuilt = DataStorePlaybackPreferenceStore(
            FakePreferencesDataStore(file),
            backgroundScope,
        )
        assertEquals(preferences, rebuilt.get(key))

        // The debounce timer was cancelled by flush, so no duplicate write ever happens.
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, file.writes.get())
    }

    @Test
    fun saveBeforeFirstRead_preservesPersistedEntries_andEmptyPreferencesRemovesEntry() = runTest {
        val file = FakePreferencesFile()
        val seedStore = DataStorePlaybackPreferenceStore(
            FakePreferencesDataStore(file),
            backgroundScope,
        )
        seedStore.save("keep", StoredPlaybackPreferences(audioEmbyIndex = 1))
        seedStore.save("remove-me", StoredPlaybackPreferences(audioEmbyIndex = 3))
        seedStore.flush()

        // New store saves before it has ever read the persisted table.
        val store = DataStorePlaybackPreferenceStore(
            FakePreferencesDataStore(file),
            backgroundScope,
        )
        store.save("new", StoredPlaybackPreferences(playbackSpeed = 2.0f))
        store.flush()

        val rebuilt = DataStorePlaybackPreferenceStore(
            FakePreferencesDataStore(file),
            backgroundScope,
        )
        assertEquals(1, rebuilt.get("keep")?.audioEmbyIndex)
        assertEquals(2.0f, rebuilt.get("new")?.playbackSpeed ?: 0f, 0.0001f)
        assertEquals(3, rebuilt.get("remove-me")?.audioEmbyIndex)

        val removingStore = DataStorePlaybackPreferenceStore(
            FakePreferencesDataStore(file),
            backgroundScope,
        )
        removingStore.save("remove-me", StoredPlaybackPreferences())
        removingStore.flush()

        val finalStore = DataStorePlaybackPreferenceStore(
            FakePreferencesDataStore(file),
            backgroundScope,
        )
        assertNull(finalStore.get("remove-me"))
        assertEquals(1, finalStore.get("keep")?.audioEmbyIndex)
        assertEquals(2.0f, finalStore.get("new")?.playbackSpeed ?: 0f, 0.0001f)
    }

    @Test
    fun repeatedGetsAfterFirstLoad_doNotReadDataStoreAgain() = runTest {
        val file = FakePreferencesFile()
        val seedStore = DataStorePlaybackPreferenceStore(
            FakePreferencesDataStore(file),
            backgroundScope,
        )
        seedStore.save("a", StoredPlaybackPreferences(playbackSpeed = 1.5f))
        seedStore.flush()

        val dataStore = FakePreferencesDataStore(file)
        val store = DataStorePlaybackPreferenceStore(dataStore, backgroundScope)
        assertEquals(1.5f, store.get("a")?.playbackSpeed ?: 0f, 0.0001f)
        assertEquals(1, dataStore.dataCollections.get())

        repeat(3) {
            assertEquals(1.5f, store.get("a")?.playbackSpeed ?: 0f, 0.0001f)
            assertNull(store.get("missing"))
        }
        assertEquals(1, dataStore.dataCollections.get())
    }

    @Test
    fun writeFailure_keepsPendingValues_forLaterFlushRetry() = runTest {
        val file = FakePreferencesFile()
        val dataStore = FakePreferencesDataStore(file)
        dataStore.failuresRemaining = 1
        val store = DataStorePlaybackPreferenceStore(dataStore, backgroundScope)

        store.save("key", StoredPlaybackPreferences(playbackSpeed = 0.75f))
        store.flush()
        assertEquals(0, file.writes.get())
        assertEquals(0.75f, store.get("key")?.playbackSpeed ?: 0f, 0.0001f)

        store.flush()
        assertEquals(1, file.writes.get())
        val rebuilt = DataStorePlaybackPreferenceStore(
            FakePreferencesDataStore(file),
            backgroundScope,
        )
        assertEquals(0.75f, rebuilt.get("key")?.playbackSpeed ?: 0f, 0.0001f)
    }

    @Test
    fun flush_returnsFalse_whenPersistFails_thenTrueOnRetry() = runTest {
        val file = FakePreferencesFile()
        val dataStore = FakePreferencesDataStore(file)
        dataStore.failuresRemaining = 1
        val store = DataStorePlaybackPreferenceStore(dataStore, backgroundScope)

        store.save("key", StoredPlaybackPreferences(playbackSpeed = 0.75f))
        assertFalse(store.flush())
        assertEquals(0, file.writes.get())

        assertTrue(store.flush())
        assertEquals(1, file.writes.get())
        val rebuilt = DataStorePlaybackPreferenceStore(FakePreferencesDataStore(file), backgroundScope)
        assertEquals(0.75f, rebuilt.get("key")?.playbackSpeed ?: 0f, 0.0001f)
    }

    @Test
    fun store_ownsOneLongLivedWriterCoroutine_acrossSaveBursts() = runTest {
        val file = FakePreferencesFile()
        val dataStore = FakePreferencesDataStore(file)
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val store = DataStorePlaybackPreferenceStore(dataStore, scope)
            val parentJob = scope.coroutineContext[Job]!!
            val writer = parentJob.children.single()
            repeat(5) { index ->
                store.save("key-$index", StoredPlaybackPreferences(playbackSpeed = 1.0f + index))
            }
            runCurrent()
            // Saves signal the existing writer instead of launching per-save writer jobs.
            assertEquals(listOf(writer), parentJob.children.toList())

            advanceTimeBy(300)
            runCurrent()
            assertEquals(1, file.writes.get())
            assertEquals(listOf(writer), parentJob.children.toList())

            store.flush()
            assertEquals(listOf(writer), parentJob.children.toList())
            assertEquals(1, file.writes.get())
        } finally {
            scope.cancel()
            runCurrent()
        }
    }

    @Test
    fun saveDuringFirstLoad_doesNotBlockOnDataStore_andMergesLoadedTable() = runTest {
        val file = FakePreferencesFile()
        val seedStore = DataStorePlaybackPreferenceStore(
            FakePreferencesDataStore(file),
            backgroundScope,
        )
        seedStore.save("persisted", StoredPlaybackPreferences(audioEmbyIndex = 1))
        seedStore.flush()
        assertEquals(1, file.writes.get())

        val loadGate = CompletableDeferred<Unit>()
        val dataStore = FakePreferencesDataStore(file, loadGate)
        val store = DataStorePlaybackPreferenceStore(dataStore, backgroundScope)
        val loadingGet = async { store.get("persisted") }
        runCurrent()
        assertEquals(0, dataStore.dataCollections.get())

        // DataStore reads are still gated, but save/flush only update memory and the writer edit.
        store.save("new", StoredPlaybackPreferences(playbackSpeed = 2.0f))
        store.flush()
        assertEquals(2, file.writes.get())

        loadGate.complete(Unit)
        runCurrent()
        assertEquals(1, loadingGet.await()?.audioEmbyIndex)
        assertEquals(2.0f, store.get("new")?.playbackSpeed ?: 0f, 0.0001f)
        assertEquals(2, file.writes.get())
    }

    private class FakePreferencesFile(initial: Preferences = emptyPreferences()) {
        val state = MutableStateFlow(initial)
        val writes = AtomicInteger(0)
    }

    private class FakePreferencesDataStore(
        private val file: FakePreferencesFile,
        private val loadGate: CompletableDeferred<Unit>? = null,
    ) : DataStore<Preferences> {
        val dataCollections = AtomicInteger(0)
        var failuresRemaining: Int = 0

        override val data: Flow<Preferences> = flow {
            loadGate?.await()
            dataCollections.incrementAndGet()
            emitAll(file.state)
        }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            if (failuresRemaining > 0) {
                failuresRemaining -= 1
                throw IOException("write failed")
            }
            val updated = transform(file.state.value)
            file.state.value = updated
            file.writes.incrementAndGet()
            return updated
        }
    }
}
