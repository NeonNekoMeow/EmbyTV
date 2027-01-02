package com.neko.tv.core.player

import com.neko.tv.core.settings.AudioLanguagePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackSelectionPolicyTest {

    private fun audio(index: Int, language: String?, title: String = "Audio $index", isDefault: Boolean = false) =
        PlaybackStream(
            embyIndex = index,
            type = "Audio",
            codec = "aac",
            displayTitle = title,
            language = language,
            isDefault = isDefault,
        )

    private fun subtitle(index: Int, language: String?, forced: Boolean = false, external: Boolean = false) =
        PlaybackStream(
            embyIndex = index,
            type = "Subtitle",
            codec = "srt",
            format = "srt",
            language = language,
            isForced = forced,
            isExternal = external,
        )

    @Test
    fun normalizeLanguage_mapsCommonEmbyTags() {
        assertEquals("zh-hans", TrackSelectionPolicy.normalizeLanguage("chi"))
        assertEquals("zh-hans", TrackSelectionPolicy.normalizeLanguage("zh_CN"))
        assertEquals("zh-hant", TrackSelectionPolicy.normalizeLanguage("zh-TW"))
        assertEquals("zh-hant", TrackSelectionPolicy.normalizeLanguage("cht"))
        assertEquals("en", TrackSelectionPolicy.normalizeLanguage("eng"))
        assertEquals("ja", TrackSelectionPolicy.normalizeLanguage("jpn"))
        assertNull(TrackSelectionPolicy.normalizeLanguage(null))
        assertNull(TrackSelectionPolicy.normalizeLanguage("und"))
        assertNull(TrackSelectionPolicy.normalizeLanguage("  "))
    }

    @Test
    fun preferredAudioLanguage_winsOverDefaultTrack() {
        val streams = listOf(
            audio(0, "zho", isDefault = true),
            audio(2, "eng"),
        )
        val picked = TrackSelectionPolicy.pickAudioStream(
            streams = streams,
            defaultStream = streams.first(),
            preference = AudioLanguagePreference.PREFER_ENGLISH,
            rememberedLanguage = null,
            preferEmbedded = true,
        )
        assertEquals(2, picked?.embyIndex)
    }

    @Test
    fun autoPreference_usesRememberedLanguageThenDefault() {
        val streams = listOf(
            audio(0, "chi", isDefault = true),
            audio(2, "jpn"),
        )
        val remembered = TrackSelectionPolicy.pickAudioStream(
            streams = streams,
            defaultStream = streams.first(),
            preference = AudioLanguagePreference.AUTO,
            rememberedLanguage = "Japanese",
            preferEmbedded = true,
        )
        assertEquals(2, remembered?.embyIndex)
        val fallback = TrackSelectionPolicy.pickAudioStream(
            streams = streams,
            defaultStream = streams.first(),
            preference = AudioLanguagePreference.AUTO,
            rememberedLanguage = "eng",
            preferEmbedded = true,
        )
        assertEquals(0, fallback?.embyIndex)
    }

    @Test
    fun commentaryTrack_isOnlyUsedWhenNoRegularTrackMatches() {
        val streams = listOf(
            audio(0, "eng", title = "Director's Commentary"),
            audio(2, "chi"),
        )
        val picked = TrackSelectionPolicy.pickAudioStream(
            streams = streams,
            defaultStream = streams.first(),
            preference = AudioLanguagePreference.PREFER_ENGLISH,
            rememberedLanguage = null,
            preferEmbedded = true,
        )
        assertEquals(0, picked?.embyIndex)
        val noCommentary = listOf(
            audio(0, "eng", title = "English 5.1"),
            audio(2, "jpn"),
        )
        assertEquals(
            0,
            TrackSelectionPolicy.pickAudioStream(
                streams = noCommentary,
                defaultStream = noCommentary.last(),
                preference = AudioLanguagePreference.PREFER_ENGLISH,
                rememberedLanguage = null,
                preferEmbedded = true,
            )?.embyIndex,
        )
    }

    @Test
    fun preferredChinesePrefersHansOrderBeforeHant() {
        val streams = listOf(
            audio(0, "zh-Hant"),
            audio(2, "zh-Hans"),
        )
        val picked = TrackSelectionPolicy.pickAudioStream(
            streams = streams,
            defaultStream = streams.first(),
            preference = AudioLanguagePreference.PREFER_CHINESE,
            rememberedLanguage = null,
            preferEmbedded = true,
        )
        assertEquals(2, picked?.embyIndex)
    }

    @Test
    fun subtitleLanguagePick_respectsForcedAndEmbeddedPreference() {
        val streams = listOf(
            subtitle(1, "eng", external = true),
            subtitle(2, "eng", external = false),
            subtitle(3, "chi", forced = true),
        )
        val embedded = TrackSelectionPolicy.pickSubtitleStreamByLanguage(
            streams = streams,
            prefixes = listOf("en"),
            includeForced = false,
            preferEmbedded = true,
        )
        assertEquals(2, embedded?.embyIndex)
        val externalFirst = TrackSelectionPolicy.pickSubtitleStreamByLanguage(
            streams = streams,
            prefixes = listOf("en"),
            includeForced = false,
            preferEmbedded = false,
        )
        assertEquals(1, externalFirst?.embyIndex)
        val forcedAllowed = TrackSelectionPolicy.pickSubtitleStreamByLanguage(
            streams = streams,
            prefixes = listOf("zh"),
            includeForced = true,
            preferEmbedded = true,
        )
        assertEquals(3, forcedAllowed?.embyIndex)
        assertTrue(
            TrackSelectionPolicy.pickSubtitleStreamByLanguage(
                streams = streams,
                prefixes = listOf("zh"),
                includeForced = false,
                preferEmbedded = true,
            ) == null,
        )
    }
}
