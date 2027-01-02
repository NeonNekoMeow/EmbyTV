package com.neko.tv.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsStoreTest {

    @Test
    fun snapshot_afterCollectorLoaded_readsMemoryWithoutReachingDataStoreAgain() = runTest {
        val initial = emptyPreferences().toMutablePreferences().apply {
            this[stringPreferencesKey("kernel")] = KernelPreference.MPV.preferenceValue
            this[stringPreferencesKey("default_speed")] = "1.5"
        }.toPreferences()
        val dataStore = CountingPreferencesDataStore(initial)
        val store = PreferencesSettingsStore(dataStore, backgroundScope)
        runCurrent()

        // The collector has already published the first emission.
        assertEquals(1, dataStore.dataCollections.get())
        val snapshot = store.snapshot()
        assertEquals(SettingsPreferencesMapping.toAppSettings(initial), snapshot)
        assertEquals(KernelPreference.MPV, snapshot.kernel)
        assertEquals(1.5f, snapshot.defaultSpeed, 0.0001f)
        assertEquals(1, dataStore.dataCollections.get())

        repeat(5) { assertEquals(snapshot, store.snapshot()) }
        assertEquals(1, dataStore.dataCollections.get())
    }

    @Test
    fun snapshot_firstLoad_readsOnce_thenReturnsMemoryValue() = runTest {
        val initial = emptyPreferences().toMutablePreferences().apply {
            this[stringPreferencesKey("kernel")] = KernelPreference.MPV.preferenceValue
        }.toPreferences()
        val dataStore = CountingPreferencesDataStore(initial)
        val store = PreferencesSettingsStore(dataStore, backgroundScope)

        val first = store.snapshot()
        val readsAfterFirstLoad = dataStore.dataCollections.get()
        assertEquals(1, readsAfterFirstLoad)
        assertEquals(KernelPreference.MPV, first.kernel)

        val second = store.snapshot()
        assertEquals(first, second)
        assertEquals(readsAfterFirstLoad, dataStore.dataCollections.get())
    }

    private class CountingPreferencesDataStore(
        initial: Preferences,
    ) : DataStore<Preferences> {
        private val state = MutableStateFlow(initial)
        val dataCollections = AtomicInteger(0)
        val writes = AtomicInteger(0)

        override val data: Flow<Preferences> = flow {
            dataCollections.incrementAndGet()
            emitAll(state)
        }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            writes.incrementAndGet()
            val updated = transform(state.value)
            state.value = updated
            return updated
        }
    }
}
