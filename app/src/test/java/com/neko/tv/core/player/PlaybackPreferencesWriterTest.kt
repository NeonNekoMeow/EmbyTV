package com.neko.tv.core.player

import com.neko.tv.core.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackPreferencesWriterTest {

    private fun buildWriter(
        scope: CoroutineScope,
        store: PlaybackPreferenceStore,
        state: MutableStateFlow<PlayerSessionState>,
        settings: () -> AppSettings = { AppSettings() },
        fastForwardSpeedBeforeHold: () -> Float? = { null },
        hasPreferredSubtitleSelection: () -> Boolean = { false },
        preferredSubtitleEmbyIndex: () -> Int? = { null },
    ) = PlaybackPreferencesWriter(
        scope = scope,
        store = store,
        state = state,
        settings = settings,
        fastForwardSpeedBeforeHold = fastForwardSpeedBeforeHold,
        hasPreferredSubtitleSelection = hasPreferredSubtitleSelection,
        preferredSubtitleEmbyIndex = preferredSubtitleEmbyIndex,
    )

    private fun plan(subtitles: List<PlaybackStream> = emptyList()) = PlaybackSessionPlan(
        itemId = "item-1",
        userId = "user-1",
        serverUrl = "http://emby.invalid",
        itemTitle = "Movie",
        streamUrl = "http://emby.invalid/Videos/item-1/stream.mkv?Static=true",
        isDirectPlay = true,
        playSessionId = "ps-1",
        mediaSourceId = "source-1",
        subtitleStreams = subtitles,
    )

    @Test
    fun scheduleSave_persistsLatestPreferencesImmediately() = runTest {
        val store = InMemoryPlaybackPreferenceStore()
        val state = MutableStateFlow(
            PlayerSessionState(
                playbackSpeed = 1.25f,
                selectedAudioTrack = PlayerTrack(2, 2, "Audio 2", "eng"),
            ),
        )
        val writer = buildWriter(scope = backgroundScope, store = store, state = state)
        writer.beginScope("key-1", null)

        writer.scheduleSave()
        runCurrent()
        val first = store.get("key-1")
        assertNotNull(first)
        assertEquals(2, first?.audioEmbyIndex)
        assertEquals(1.25f, first?.playbackSpeed ?: 0f, 0.0001f)
        assertEquals(first, writer.saved)

        state.value = state.value.copy(playbackSpeed = 2.0f)
        writer.scheduleSave()
        runCurrent()
        val second = store.get("key-1")
        assertNotNull(second)
        assertEquals(2.0f, second?.playbackSpeed ?: 0f, 0.0001f)
        assertEquals(second, writer.saved)
        assertEquals("key-1", writer.currentKey)
    }

    @Test
    fun scheduleSave_clampsHeldSpeed_andKeepsPreviousAudioFallback() = runTest {
        val store = InMemoryPlaybackPreferenceStore()
        val state = MutableStateFlow(PlayerSessionState(playbackSpeed = 1.0f))
        val writer = buildWriter(
            scope = backgroundScope,
            store = store,
            state = state,
            fastForwardSpeedBeforeHold = { 9.0f },
        )
        writer.beginScope(
            "key-1",
            StoredPlaybackPreferences(audioEmbyIndex = 7),
        )

        writer.scheduleSave()
        runCurrent()
        val saved = store.get("key-1")
        assertEquals(4.0f, saved?.playbackSpeed ?: 0f, 0.0001f)
        assertEquals(7, saved?.audioEmbyIndex)
    }

    @Test
    fun localDownloadedSubtitle_keepsPreviousPersistedSubtitleSelection() = runTest {
        val store = InMemoryPlaybackPreferenceStore()
        val localStream = PlaybackStream(
            embyIndex = 5,
            type = "Subtitle",
            codec = "srt",
            displayTitle = "Local",
            isExternal = true,
            deliveryUrl = "file:///tmp/local.srt",
        )
        val state = MutableStateFlow(
            PlayerSessionState(
                plan = plan(subtitles = listOf(localStream)),
                selectedSubtitleTrack = PlayerTrack(5, 5, "Local"),
                selectedAudioTrack = PlayerTrack(4, 4, "Audio"),
            ),
        )
        val writer = buildWriter(
            scope = backgroundScope,
            store = store,
            state = state,
            hasPreferredSubtitleSelection = { true },
            preferredSubtitleEmbyIndex = { 5 },
        )
        writer.beginScope(
            "key-1",
            StoredPlaybackPreferences(
                audioEmbyIndex = 4,
                hasSubtitleSelection = false,
                subtitleEmbyIndex = null,
            ),
        )

        writer.scheduleSave()
        runCurrent()
        val saved = store.get("key-1")
        assertNotNull(saved)
        assertTrue(saved?.hasSubtitleSelection == false)
        assertNull(saved?.subtitleEmbyIndex)
        assertEquals(4, saved?.audioEmbyIndex)
    }

    @Test
    fun saveLanguageMemory_writesAndLoadReadsTrackLanguages() = runTest {
        val store = InMemoryPlaybackPreferenceStore()
        val state = MutableStateFlow(PlayerSessionState())
        val writer = buildWriter(scope = backgroundScope, store = store, state = state)
        val key = trackLanguageMemoryKey("user-1", "http://emby.invalid")

        writer.saveLanguageMemory(
            key,
            StoredPlaybackPreferences(
                lastAudioLanguage = "eng",
                lastSubtitleLanguage = "chi",
            ),
        )
        runCurrent()
        val loaded = writer.load(key)
        assertNotNull(loaded)
        assertEquals("eng", loaded?.lastAudioLanguage)
        assertEquals("chi", loaded?.lastSubtitleLanguage)
        assertNull(writer.load("missing-key"))
    }

    @Test
    fun flush_commitsLatestSnapshot_whenScopeCancelsBeforeSaveJobRuns() = runTest {
        val store = RecordingPreferenceStore()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val state = MutableStateFlow(PlayerSessionState(playbackSpeed = 1.75f))
        val writer = buildWriter(scope = scope, store = store, state = state)
        writer.beginScope("key-1", null)

        writer.scheduleSave()
        scope.cancel()
        runCurrent()

        assertTrue(writer.flush())
        assertEquals(1.75f, store.entries["key-1"]?.playbackSpeed ?: 0f, 0.0001f)
        assertEquals(1, store.flushCalls)
    }

    private class RecordingPreferenceStore : PlaybackPreferenceStore {
        val entries = mutableMapOf<String, StoredPlaybackPreferences>()
        var flushCalls: Int = 0

        override suspend fun get(key: String): StoredPlaybackPreferences? = entries[key]

        override suspend fun save(key: String, preferences: StoredPlaybackPreferences) {
            entries[key] = preferences
        }

        override suspend fun flush(): Boolean {
            flushCalls += 1
            return true
        }
    }

    @Test
    fun resetSession_clearsScope_andMakesScheduleSaveNoOp() = runTest {
        val store = InMemoryPlaybackPreferenceStore()
        val state = MutableStateFlow(PlayerSessionState(playbackSpeed = 1.5f))
        val writer = buildWriter(scope = backgroundScope, store = store, state = state)

        writer.scheduleSave()
        runCurrent()
        assertNull(store.get("key-1"))

        writer.beginScope("key-1", null)
        writer.scheduleSave()
        runCurrent()
        assertNotNull(store.get("key-1"))

        writer.resetSession()
        assertNull(writer.currentKey)
        assertNull(writer.saved)
        state.value = state.value.copy(playbackSpeed = 2.0f)
        writer.scheduleSave()
        runCurrent()
        assertEquals(1.5f, store.get("key-1")?.playbackSpeed ?: 0f, 0.0001f)
    }
}
