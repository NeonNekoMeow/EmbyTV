package com.neko.tv.core.player

import com.neko.tv.core.skip.SkipSegment
import com.neko.tv.core.skip.SkipSegmentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipSegmentPolicyTest {

    private val kinds = setOf(SkipSegmentKind.INTRO, SkipSegmentKind.CREDITS)
    private val intro = SkipSegment("intro", SkipSegmentKind.INTRO, 30_000L, 90_000L)
    private val creditsOpen = SkipSegment("credits-open", SkipSegmentKind.CREDITS, 500_000L, null)
    private val creditsClosed = SkipSegment("credits-closed", SkipSegmentKind.CREDITS, 500_000L, 560_000L)

    @Test
    fun effectiveSegments_clampsCreditsToDuration_dropsMalformedAndWrongRelease() {
        val segments = listOf(
            SkipSegment("bad-start", SkipSegmentKind.INTRO, -1L, 10_000L),
            SkipSegment("no-end", SkipSegmentKind.INTRO, 10_000L, null),
            SkipSegment("short", SkipSegmentKind.INTRO, 10_000L, 11_000L),
            SkipSegment("clamp", SkipSegmentKind.CREDITS, 90_000L, 110_000L),
            SkipSegment("far-over", SkipSegmentKind.CREDITS, 95_000L, 200_000L),
            SkipSegment("past", SkipSegmentKind.INTRO, 101_000L, 110_000L),
        )
        val result = SkipSegmentPolicy.effectiveSegments(segments, 100_000L, kinds)
        assertEquals(listOf("clamp"), result.map { it.id })
        assertEquals(100_000L, result.single().endMs)

        val open = SkipSegmentPolicy.effectiveSegments(listOf(creditsOpen), 600_000L, kinds)
        assertEquals(600_000L, open.single().endMs)
    }

    @Test
    fun eligibleSegment_requiresInsideInterval_remainingTime_notHandled_andEnabledKind() {
        assertEquals(
            "intro",
            SkipSegmentPolicy.eligibleSegment(listOf(intro), 30_000L, 600_000L, kinds, emptySet())?.id,
        )
        assertEquals(
            "intro",
            SkipSegmentPolicy.eligibleSegment(listOf(intro), 80_000L, 600_000L, kinds, emptySet())?.id,
        )
        assertNull(SkipSegmentPolicy.eligibleSegment(listOf(intro), 88_000L, 600_000L, kinds, emptySet()))
        assertNull(SkipSegmentPolicy.eligibleSegment(listOf(intro), 29_999L, 600_000L, kinds, emptySet()))
        assertNull(SkipSegmentPolicy.eligibleSegment(listOf(intro), 30_000L, 600_000L, kinds, setOf("intro")))
        assertNull(
            SkipSegmentPolicy.eligibleSegment(
                listOf(intro),
                30_000L,
                600_000L,
                setOf(SkipSegmentKind.CREDITS),
                emptySet(),
            ),
        )
    }

    @Test
    fun skipTargets_skipIntroToEnd_andCreditsToEndOrEof() {
        assertEquals(90_000L, SkipSegmentPolicy.skipTargetMs(intro, 600_000L, 40_000L))
        assertEquals(600_000L, SkipSegmentPolicy.skipTargetMs(creditsOpen, 600_000L, 520_000L))
        assertEquals(560_000L, SkipSegmentPolicy.skipTargetMs(creditsClosed, 600_000L, 520_000L))
        assertNull(SkipSegmentPolicy.skipTargetMs(intro, 600_000L, 90_000L))
        assertTrue(SkipSegmentPolicy.isNearEnd(600_000L, 600_000L))
        assertTrue(SkipSegmentPolicy.isNearEnd(599_600L, 600_000L))
        assertFalse(SkipSegmentPolicy.isNearEnd(560_000L, 600_000L))
        assertEquals(599_500L, SkipSegmentPolicy.endSeekTargetMs(600_000L, 560_000L))
        assertEquals(596_000L, SkipSegmentPolicy.endSeekTargetMs(600_000L, 596_000L))
    }
}
