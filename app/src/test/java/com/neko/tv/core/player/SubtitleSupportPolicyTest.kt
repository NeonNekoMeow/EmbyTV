package com.neko.tv.core.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleSupportPolicyTest {

    private fun stream(format: String, external: Boolean = false) = PlaybackStream(
        embyIndex = 1,
        type = "Subtitle",
        codec = format,
        format = format,
        isExternal = external,
    )

    @Test
    fun unsupportedAssHint_trueForMedia3WithAssOrSsa_includingEmbeddedAndCaseInsensitive() {
        assertTrue(
            SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                PlayerEngineType.MEDIA3,
                listOf(stream("srt"), stream("ass")),
            ),
        )
        assertTrue(
            SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                PlayerEngineType.MEDIA3,
                listOf(stream("SSA", external = true)),
            ),
        )
        assertTrue(
            SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                PlayerEngineType.MEDIA3,
                listOf(stream("Ass", external = false)),
            ),
        )
    }

    @Test
    fun unsupportedAssHint_falseForNonAssPlansAndForMpv() {
        assertFalse(
            SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                PlayerEngineType.MEDIA3,
                listOf(stream("srt"), stream("vtt")),
            ),
        )
        assertFalse(
            SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                PlayerEngineType.MEDIA3,
                emptyList(),
            ),
        )
        assertFalse(
            SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                PlayerEngineType.MPV,
                listOf(stream("ass"), stream("ssa", external = true)),
            ),
        )
        assertFalse(SubtitleSupportPolicy.containsAssOrSsa(listOf(stream("subrip"))))
        assertTrue(SubtitleSupportPolicy.containsAssOrSsa(listOf(stream("ssa"))))
    }

    @Test
    fun mpvSwitchOffer_requiresMedia3AndSelectedAssOrSsa() {
        assertTrue(SubtitleSupportPolicy.shouldOfferMpvSwitch(PlayerEngineType.MEDIA3, "ass"))
        assertTrue(SubtitleSupportPolicy.shouldOfferMpvSwitch(PlayerEngineType.MEDIA3, "SSA"))
        assertFalse(SubtitleSupportPolicy.shouldOfferMpvSwitch(PlayerEngineType.MEDIA3, "srt"))
        assertFalse(SubtitleSupportPolicy.shouldOfferMpvSwitch(PlayerEngineType.MEDIA3, null))
        assertFalse(SubtitleSupportPolicy.shouldOfferMpvSwitch(PlayerEngineType.MPV, "ass"))
    }
}
