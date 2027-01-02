package com.neko.tv.core.player

import com.neko.tv.core.skip.SkipSegment
import com.neko.tv.core.skip.SkipSegmentKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NextEpisodePromptPolicyTest {

    private val credits = SkipSegment(
        id = "credits:1",
        kind = SkipSegmentKind.CREDITS,
        startMs = 500_000L,
        endMs = 560_000L,
    )

    @Test
    fun showsInLast30SecondsOrAtKnownCreditsStart() {
        assertTrue(NextEpisodePromptPolicy.shouldShow(571_000L, 600_000L, null))
        assertTrue(NextEpisodePromptPolicy.shouldShow(500_000L, 600_000L, credits))
        assertTrue(NextEpisodePromptPolicy.shouldShow(559_999L, 600_000L, credits))
        assertFalse(NextEpisodePromptPolicy.shouldShow(499_999L, 600_000L, credits))
        assertFalse(NextEpisodePromptPolicy.shouldShow(560_000L, 600_000L, credits))
        assertFalse(NextEpisodePromptPolicy.shouldShow(400_000L, 600_000L, null))
    }

    @Test
    fun openEndedCreditsUseDurationAsEnd() {
        val open = SkipSegment("c2", SkipSegmentKind.CREDITS, 550_000L, null)
        assertTrue(NextEpisodePromptPolicy.shouldShow(550_000L, 600_000L, open))
        assertTrue(NextEpisodePromptPolicy.shouldShow(599_999L, 600_000L, open))
        assertFalse(NextEpisodePromptPolicy.shouldShow(549_000L, 600_000L, open))
    }

    @Test
    fun ignoresInvalidDurationOrIntroSegment() {
        val intro = SkipSegment("i1", SkipSegmentKind.INTRO, 100_000L, 130_000L)
        assertFalse(NextEpisodePromptPolicy.shouldShow(120_000L, 600_000L, intro))
        assertFalse(NextEpisodePromptPolicy.shouldShow(100_000L, 0L, credits))
        assertFalse(NextEpisodePromptPolicy.shouldShow(-1L, 600_000L, credits))
    }
}
