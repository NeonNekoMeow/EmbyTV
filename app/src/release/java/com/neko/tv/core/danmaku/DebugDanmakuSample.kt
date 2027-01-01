package com.neko.tv.core.danmaku

import com.neko.tv.core.danmaku.engine.data.DanmakuItemData

/** Release builds never carry the debug sample data used for renderer verification. */
object DebugDanmakuSample {
    fun items(): List<DanmakuItemData> = emptyList()
}
