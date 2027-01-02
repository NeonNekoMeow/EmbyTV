package com.neko.tv.core.player

import com.neko.tv.core.network.ThumbnailInfoDto
import com.neko.tv.core.network.ThumbnailSetDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeekPreviewModelsTest {

    @Test
    fun fromDto_filtersInvalid_sortsDedupes_andFallsBackTo16By9() {
        val parsed = SeekPreviewThumbnailSet.fromDto(
            ThumbnailSetDto(
                aspectRatio = 0.0,
                thumbnails = listOf(
                    ThumbnailInfoDto(positionTicks = 200_000_000L, imageTag = "tag-b"),
                    ThumbnailInfoDto(positionTicks = -1L, imageTag = "bad-position"),
                    ThumbnailInfoDto(positionTicks = 100_000_000L, imageTag = ""),
                    ThumbnailInfoDto(positionTicks = 0L, imageTag = "tag-a"),
                    ThumbnailInfoDto(positionTicks = 200_000_000L, imageTag = "tag-b"),
                ),
            ),
        )
        assertEquals(16f / 9f, parsed!!.aspectRatio, 0.0001f)
        assertEquals(listOf(0L, 200_000_000L), parsed.thumbnails.map { it.positionTicks })
        assertEquals(listOf("tag-a", "tag-b"), parsed.thumbnails.map { it.imageTag })

        assertNull(SeekPreviewThumbnailSet.fromDto(ThumbnailSetDto()))
        assertNull(
            SeekPreviewThumbnailSet.fromDto(
                ThumbnailSetDto(
                    aspectRatio = 16.0 / 9.0,
                    thumbnails = listOf(ThumbnailInfoDto(positionTicks = 0L, imageTag = "")),
                ),
            ),
        )
        val customAspect = SeekPreviewThumbnailSet.fromDto(
            ThumbnailSetDto(
                aspectRatio = 1.5,
                thumbnails = listOf(ThumbnailInfoDto(positionTicks = 0L, imageTag = "t")),
            ),
        )
        assertEquals(1.5f, customAspect!!.aspectRatio, 0.0001f)
    }

    @Test
    fun frameFor_clampsBeforeFirst_andSelectsClosestFloorFrame() {
        val set = SeekPreviewThumbnailSet(
            thumbnails = listOf(
                SeekPreviewThumbnail(0L, "zero"),
                SeekPreviewThumbnail(100_000_000L, "ten"),
                SeekPreviewThumbnail(200_000_000L, "twenty"),
            ),
        )
        assertEquals("zero", set.frameFor(0L)!!.imageTag)
        assertEquals("zero", set.frameFor(9_999L)!!.imageTag)
        assertEquals("ten", set.frameFor(10_000L)!!.imageTag)
        assertEquals("ten", set.frameFor(19_999L)!!.imageTag)
        assertEquals("twenty", set.frameFor(20_000L)!!.imageTag)
        assertEquals("twenty", set.frameFor(999_000L)!!.imageTag)
        assertNull(SeekPreviewThumbnailSet().frameFor(5_000L))
    }

    @Test
    fun repeatedSeekStepTracker_acceleratesWithinWindow_andResetsOnGapOrDirection() {
        val tracker = RepeatedSeekStepTracker(windowMs = 750L)
        assertEquals(10_000L, tracker.nextStepMs(1, 10_000L, 0L))
        assertEquals(30_000L, tracker.nextStepMs(1, 10_000L, 500L))
        assertEquals(60_000L, tracker.nextStepMs(1, 10_000L, 1_000L))
        assertEquals(100_000L, tracker.nextStepMs(1, 10_000L, 1_500L))
        assertEquals(10_000L, tracker.nextStepMs(1, 10_000L, 2_500L))
        assertEquals(10_000L, tracker.nextStepMs(-1, 10_000L, 3_000L))
        assertEquals(30_000L, tracker.nextStepMs(-1, 10_000L, 3_500L))
        assertEquals(10_000L, tracker.nextStepMs(1, 10_000L, 4_500L))
        assertEquals(
            listOf(1, 3, 6, 10, 10),
            (1..5).map { RepeatedSeekStepTracker.seekStepMultiplierForPressCount(it) },
        )
        val tinyBase = RepeatedSeekStepTracker()
        assertEquals(1_000L, tinyBase.nextStepMs(1, 100L, 0L))
    }
}
