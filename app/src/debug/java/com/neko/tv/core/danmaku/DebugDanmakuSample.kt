package com.neko.tv.core.danmaku

import com.neko.tv.core.danmaku.engine.data.DanmakuItemData

/**
 * Debug-only sample comments used to verify the forked renderer and playback clock inside the
 * real player. Release builds use the no-op counterpart so no demo data ships to users.
 */
object DebugDanmakuSample {

    fun items(): List<DanmakuItemData> {
        val samples = listOf(
            Triple(1_000L, "第一条测试弹幕", DanmakuItemData.DANMAKU_MODE_ROLLING),
            Triple(1_800L, "Top notice", DanmakuItemData.DANMAKU_MODE_CENTER_TOP),
            Triple(2_600L, "底部固定弹幕", DanmakuItemData.DANMAKU_MODE_CENTER_BOTTOM),
            Triple(3_400L, "弹幕渲染测试 123456", DanmakuItemData.DANMAKU_MODE_ROLLING),
            Triple(4_200L, "Another rolling comment", DanmakuItemData.DANMAKU_MODE_ROLLING),
            Triple(5_000L, "Top 2", DanmakuItemData.DANMAKU_MODE_CENTER_TOP),
            Triple(5_800L, "继续滚动弹幕", DanmakuItemData.DANMAKU_MODE_ROLLING),
            Triple(6_600L, "颜色测试", DanmakuItemData.DANMAKU_MODE_ROLLING),
        )
        val colors = listOf(
            0xFFFFFFFF.toInt(),
            0xFFFF6B6B.toInt(),
            0xFFFFD93D.toInt(),
            0xFF6BCB77.toInt(),
            0xFF4D96FF.toInt(),
        )
        val generated = (0 until 40).map { index ->
            val timeMs = 7_500L + index * 1_700L
            val mode = when (index % 11) {
                0 -> DanmakuItemData.DANMAKU_MODE_CENTER_TOP
                5 -> DanmakuItemData.DANMAKU_MODE_CENTER_BOTTOM
                else -> DanmakuItemData.DANMAKU_MODE_ROLLING
            }
            Triple(timeMs, "示例弹幕 #${index + 1} · danmaku render check", mode)
        }
        val all = samples + generated
        return all.mapIndexed { index, (timeMs, text, mode) ->
            DanmakuItemData(
                danmakuId = (index + 1).toLong(),
                position = timeMs,
                content = text,
                mode = mode,
                textSize = 20,
                textColor = colors[index % colors.size],
                score = 0,
                danmakuStyle = DanmakuItemData.DANMAKU_STYLE_NONE,
            )
        }
    }
}
