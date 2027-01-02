package com.neko.tv.core.player

import com.neko.tv.core.skip.SkipSegment
import com.neko.tv.core.skip.SkipSegmentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipBarMarkersTest {

    private fun segment(kind: SkipSegmentKind, start: Long, end: Long?) =
        SkipSegment(id = "$kind:$start:$end", kind = kind, startMs = start, endMs = end)

    @Test
    fun build_mapsIntroAndCreditsToFractions() {
        val markers = SkipBarMarkers.build(
            durationMs = 1_000_000L,
            segments = listOf(
                segment(SkipSegmentKind.INTRO, 100_000L, 190_000L),
                segment(SkipSegmentKind.CREDITS, 900_000L, null),
            ),
        )
        assertEquals(2, markers.size)
        assertEquals(SkipSegmentKind.INTRO, markers[0].kind)
        assertEquals(0.1f, markers[0].startFraction, 0.0001f)
        assertEquals(0.19f, markers[0].endFraction, 0.0001f)
        assertEquals(SkipSegmentKind.CREDITS, markers[1].kind)
        assertEquals(0.9f, markers[1].startFraction, 0.0001f)
        assertEquals(1f, markers[1].endFraction, 0.0001f)
    }

    @Test
    fun build_clampsEventsAndDropsInvalidOrShortSegments() {
        val markers = SkipBarMarkers.build(
            durationMs = 100_000L,
            segments = listOf(
                segment(SkipSegmentKind.INTRO, 90_000L, 120_000L),
                segment(SkipSegmentKind.INTRO, 10_000L, 11_000L),
                segment(SkipSegmentKind.CREDITS, 100_000L, null),
                segment(SkipSegmentKind.INTRO, -5_000L, 20_000L),
            ),
        )
        assertEquals(1, markers.size)
        assertEquals(0.9f, markers[0].startFraction, 0.0001f)
        assertEquals(1f, markers[0].endFraction, 0.0001f)
        assertTrue(SkipBarMarkers.build(0L, listOf(segment(SkipSegmentKind.INTRO, 0L, 10_000L))).isEmpty())
        assertTrue(SkipBarMarkers.build(100_000L, emptyList()).isEmpty())
    }
}
