package com.neko.tv.core.player

import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AspectSetting
import com.neko.tv.core.settings.AudioOutputChannels
import com.neko.tv.core.settings.BufferStrategy
import com.neko.tv.core.settings.HwDecMode
import com.neko.tv.core.settings.MpvScaleAlgorithm
import com.neko.tv.core.settings.MpvTonemapMode
import com.neko.tv.core.settings.ResolutionCap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackPreferencesTest {

    @Test
    fun applyToSettings_mergesStoredQualityFieldsOverGlobalDefaults() {
        val base = AppSettings()
        val stored = StoredPlaybackPreferences(
            aspect = "4_3",
            zoomPercent = 120,
            resolution = "p720",
            hwDec = "software",
            bufferStrategy = "smooth",
            mpvTonemap = "clip",
            mpvScale = "nearest",
            audioChannels = "stereo",
            media3AudioPassthrough = false,
            mpvAudioPassthrough = true,
            nightMode = true,
        )
        val merged = stored.applyToSettings(base)
        assertEquals(AspectSetting.RATIO_4_3, merged.aspect)
        assertEquals(120, merged.zoomPercent)
        assertEquals(ResolutionCap.P720, merged.resolution)
        assertEquals(HwDecMode.SOFTWARE, merged.hwDec)
        assertEquals(BufferStrategy.SMOOTH, merged.bufferStrategy)
        assertEquals(MpvTonemapMode.CLIP, merged.mpvTonemap)
        assertEquals(MpvScaleAlgorithm.NEAREST, merged.mpvScaleAlgorithm)
        assertEquals(AudioOutputChannels.STEREO, merged.audioOutputChannels)
        assertFalse(merged.media3AudioPassthrough)
        assertTrue(merged.mpvAudioPassthrough)
        assertTrue(merged.nightMode)
        // Untouched playback settings keep their defaults.
        assertEquals(base.playbackQuality, merged.playbackQuality)
        assertEquals(base.subtitlePreference, merged.subtitlePreference)
    }

    @Test
    fun emptyStoredPreferences_applyToSettings_noChanges() {
        val base = AppSettings()
        val merged = StoredPlaybackPreferences().applyToSettings(base)
        assertEquals(base, merged)
        assertTrue(StoredPlaybackPreferences().isEmpty)
        assertFalse(StoredPlaybackPreferences(playbackSpeed = 1.5f).isEmpty)
    }

    @Test
    fun preferenceKey_separatesSeriesEpisodesAndMoviesAndServers() {
        val episodeA = playbackPreferenceKey("user-1", "http://server/emby", "ep-1", true, "series-1")
        val episodeB = playbackPreferenceKey("user-1", "http://server/emby", "ep-2", true, "series-1")
        val movie = playbackPreferenceKey("user-1", "http://server/emby", "movie-1", false, null)
        val otherUser = playbackPreferenceKey("user-2", "http://server/emby", "ep-2", true, "series-1")
        assertEquals(episodeA, episodeB)
        assertTrue(episodeA != movie)
        assertTrue(episodeA != otherUser)
        assertTrue(episodeA.contains("series:series-1"))
        assertTrue(movie.contains("item:movie-1"))
    }

    @Test
    fun inMemoryStore_roundTripsValuesPerKey() = runBlocking {
        val store = InMemoryPlaybackPreferenceStore()
        val prefs = StoredPlaybackPreferences(
            audioEmbyIndex = 2,
            hasSubtitleSelection = true,
            subtitleEmbyIndex = null,
            playbackSpeed = 1.5f,
        )
        assertNull(store.get("a"))
        store.save("a", prefs)
        store.save("b", StoredPlaybackPreferences(playbackSpeed = 0.75f))
        assertEquals(prefs, store.get("a"))
        assertEquals(0.75f, store.get("b")?.playbackSpeed ?: 0f, 0.0001f)
        assertNotNull(store.get("a"))
    }
}
