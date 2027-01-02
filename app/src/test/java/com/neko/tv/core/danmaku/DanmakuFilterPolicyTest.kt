package com.neko.tv.core.danmaku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuFilterPolicyTest {

    private fun comment(
        id: Long,
        text: String,
        mode: DanmakuCommentMode = DanmakuCommentMode.ROLLING,
        color: Int = 0xFFFFFFFF.toInt(),
        userId: Long? = null,
        timeMs: Long = 1_000L,
    ) = DanmakuComment(
        id = id,
        timeMs = timeMs,
        text = text,
        mode = mode,
        color = color,
        userId = userId,
    )

    @Test
    fun modeColorUserKeywordAndRegexFilters_applyLocally() {
        val comments = listOf(
            comment(1, "普通弹幕"),
            comment(2, "顶部弹幕", mode = DanmakuCommentMode.TOP),
            comment(3, "红色弹幕", color = 0xFFFF0000.toInt()),
            comment(4, "用户弹幕", userId = 42L),
            comment(5, "含剧透内容"),
            comment(6, "广告123"),
        )
        val config = DanmakuConfig(
            blockedKeywords = listOf("剧透"),
            modeFilter = DanmakuModeFilter.ROLLING_ONLY,
            blockedColors = listOf(0xFFFF0000.toInt()),
            blockedUsers = listOf("42"),
            blockedRegexes = listOf("^广告\\d+$", "[invalid"),
        )
        val result = DanmakuFilterPolicy.filter(comments, config)
        assertEquals(listOf(1L), result.map { it.id })
        assertTrue(DanmakuFilterPolicy.compileRegexes(listOf("[invalid", "ok")).size == 1)
    }

    @Test
    fun timeOffset_shiftsAndDropsNegativeTimes() {
        val comments = listOf(
            comment(1, "early", timeMs = 300L),
            comment(2, "late", timeMs = 2_000L),
        )
        val shifted = DanmakuFilterPolicy.filter(comments, DanmakuConfig(timeOffsetMs = -500))
        assertEquals(1, shifted.size)
        assertEquals(2L, shifted.first().id)
        assertEquals(1_500L, shifted.first().timeMs)
        val delayed = DanmakuFilterPolicy.filter(comments, DanmakuConfig(timeOffsetMs = 500))
        assertEquals(listOf(800L, 2_500L), delayed.map { it.timeMs })
    }

    @Test
    fun matches_respectsModeFilterAndCaseInsensitiveKeywords() {
        val rolling = comment(1, "Spoiler Alert")
        val top = comment(2, "Spoiler Alert", mode = DanmakuCommentMode.TOP)
        val config = DanmakuConfig(
            modeFilter = DanmakuModeFilter.TOP_ONLY,
            blockedKeywords = listOf("spoiler"),
        )
        assertFalse(DanmakuFilterPolicy.matches(rolling, config, emptyList()))
        assertFalse(DanmakuFilterPolicy.matches(top, config, emptyList()))
        val topVisible = DanmakuConfig(modeFilter = DanmakuModeFilter.TOP_ONLY)
        assertTrue(DanmakuFilterPolicy.matches(rolling.copy(text = "ok"), topVisible.copy(modeFilter = DanmakuModeFilter.ROLLING_ONLY), emptyList()))
        assertTrue(DanmakuFilterPolicy.matches(top, topVisible, emptyList()))
    }

    @Test
    fun densityPercent_mapsToBoundedMaxOnScreenCount() {
        assertEquals(40, DanmakuFilterPolicy.maxOnScreenCount(100))
        assertEquals(20, DanmakuFilterPolicy.maxOnScreenCount(50))
        assertEquals(80, DanmakuFilterPolicy.maxOnScreenCount(200))
        assertEquals(8, DanmakuFilterPolicy.maxOnScreenCount(0))
        assertEquals(160, DanmakuFilterPolicy.maxOnScreenCount(900))
    }
}
