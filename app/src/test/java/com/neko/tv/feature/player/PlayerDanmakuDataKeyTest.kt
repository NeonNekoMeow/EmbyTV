package com.neko.tv.feature.player

import com.neko.tv.core.danmaku.DanmakuComment
import com.neko.tv.core.danmaku.DanmakuCommentMode
import com.neko.tv.core.danmaku.DanmakuConfig
import com.neko.tv.core.danmaku.DanmakuFilterPolicy
import com.neko.tv.core.danmaku.engine.data.DanmakuItemData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PlayerDanmakuDataKeyTest {

    private fun item(
        id: Long,
        text: String,
        timeMs: Long = 1_000L,
        mode: Int = DanmakuItemData.DANMAKU_MODE_ROLLING,
    ) = DanmakuItemData(
        danmakuId = id,
        position = timeMs,
        content = text,
        mode = mode,
        textSize = 22,
        textColor = 0xFFFFFFFF.toInt(),
        score = 0,
        danmakuStyle = DanmakuItemData.DANMAKU_STYLE_NONE,
        userId = null,
    )

    private fun DanmakuComment.toTestItem() = DanmakuItemData(
        danmakuId = id,
        position = timeMs,
        content = text,
        mode = when (mode) {
            DanmakuCommentMode.ROLLING -> DanmakuItemData.DANMAKU_MODE_ROLLING
            DanmakuCommentMode.TOP -> DanmakuItemData.DANMAKU_MODE_CENTER_TOP
            DanmakuCommentMode.BOTTOM -> DanmakuItemData.DANMAKU_MODE_CENTER_BOTTOM
        },
        textSize = fontSize.coerceIn(12, 48),
        textColor = color,
        score = 0,
        danmakuStyle = DanmakuItemData.DANMAKU_STYLE_NONE,
        userId = userId,
    )

    @Test
    fun sameCountReplacement_changesKeyForTextIdTimeAndMode() {
        val config = DanmakuConfig(serverUrl = "http://danmaku.test")
        val baseline = buildDanmakuDataKey(
            timelineKey = "item|ep|source|MEDIA3",
            selectedCandidateId = "candidate",
            items = listOf(item(1, "hello"), item(2, "world")),
            config = config,
        )
        assertEquals(
            baseline,
            buildDanmakuDataKey(
                timelineKey = "item|ep|source|MEDIA3",
                selectedCandidateId = "candidate",
                items = listOf(item(1, "hello"), item(2, "world")),
                config = config,
            ),
        )
        assertNotEquals(
            baseline,
            buildDanmakuDataKey(
                "item|ep|source|MEDIA3",
                "candidate",
                listOf(item(1, "hello"), item(2, "changed")),
                config,
            ),
        )
        assertNotEquals(
            baseline,
            buildDanmakuDataKey(
                "item|ep|source|MEDIA3",
                "candidate",
                listOf(item(9, "hello"), item(2, "world")),
                config,
            ),
        )
        assertNotEquals(
            baseline,
            buildDanmakuDataKey(
                "item|ep|source|MEDIA3",
                "candidate",
                listOf(item(1, "hello", timeMs = 2_000L), item(2, "world")),
                config,
            ),
        )
        assertNotEquals(
            baseline,
            buildDanmakuDataKey(
                "item|ep|source|MEDIA3",
                "candidate",
                listOf(
                    item(1, "hello", mode = DanmakuItemData.DANMAKU_MODE_CENTER_TOP),
                    item(2, "world"),
                ),
                config,
            ),
        )
    }

    @Test
    fun blockedKeywordChange_withSameFilteredCount_changesKey() {
        val comments = listOf(
            DanmakuComment(id = 1, timeMs = 1_000L, text = "alpha"),
            DanmakuComment(id = 2, timeMs = 2_000L, text = "beta"),
        )
        val blockAlpha = DanmakuConfig(
            serverUrl = "http://danmaku.test",
            blockedKeywords = listOf("alpha"),
        )
        val blockBeta = DanmakuConfig(
            serverUrl = "http://danmaku.test",
            blockedKeywords = listOf("beta"),
        )
        val alphaItems = DanmakuFilterPolicy.filter(comments, blockAlpha).map { it.toTestItem() }
        val betaItems = DanmakuFilterPolicy.filter(comments, blockBeta).map { it.toTestItem() }
        assertEquals(1, alphaItems.size)
        assertEquals(1, betaItems.size)
        assertNotEquals(
            buildDanmakuDataKey("timeline", "candidate", alphaItems, blockAlpha),
            buildDanmakuDataKey("timeline", "candidate", betaItems, blockBeta),
        )
        // Even when the filtered items are identical, a blocked-keyword edit changes the key.
        val sameItems = listOf(item(1, "hello"))
        assertNotEquals(
            buildDanmakuDataKey("timeline", "candidate", sameItems, DanmakuConfig(serverUrl = "http://danmaku.test")),
            buildDanmakuDataKey(
                "timeline",
                "candidate",
                sameItems,
                DanmakuConfig(serverUrl = "http://danmaku.test", blockedKeywords = listOf("spoiler")),
            ),
        )
    }

    @Test
    fun renderOnlySettings_keepKeyStableWhileContentAndFiltersChangeIt() {
        val items = listOf(item(1, "hello"), item(2, "world"))
        val config = DanmakuConfig(
            serverUrl = "http://danmaku.test",
            enabled = true,
            opacityPercent = 100,
            fontSizePercent = 100,
            speedPercent = 100,
            displayArea = com.neko.tv.core.danmaku.DanmakuDisplayArea.FULL,
        )
        val baseline = buildDanmakuDataKey("timeline", "candidate", items, config)
        val renderOnly = config.copy(
            opacityPercent = 60,
            fontSizePercent = 140,
            speedPercent = 150,
            displayArea = com.neko.tv.core.danmaku.DanmakuDisplayArea.HALF,
        )
        assertEquals(baseline, buildDanmakuDataKey("timeline", "candidate", items, renderOnly))
        assertNotEquals(
            baseline,
            buildDanmakuDataKey("timeline", "candidate", items, config.copy(densityPercent = 50)),
        )
        assertNotEquals(
            baseline,
            buildDanmakuDataKey(
                "timeline",
                "candidate",
                items,
                config.copy(modeFilter = com.neko.tv.core.danmaku.DanmakuModeFilter.TOP_ONLY),
            ),
        )
        assertNotEquals(
            baseline,
            buildDanmakuDataKey("timeline", "candidate", items, config.copy(timeOffsetMs = 500)),
        )
    }
}
