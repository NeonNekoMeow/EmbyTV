package com.neko.tv.core.danmaku.engine.render

import org.junit.Assert.assertEquals
import org.junit.Test

class SimpleRendererTextSizeTest {

    @Test
    fun tvDensity_isRaisedToReadableBaseline() {
        assertEquals(30f, danmakuTextSizePx(25, 1.0f, 1920), 0.01f)
    }

    @Test
    fun phoneDensity_keepsExistingScale() {
        assertEquals(25f * 1.9f, danmakuTextSizePx(25, 2.5f, 1080), 0.01f)
    }

    @Test
    fun fourKViewport_scalesUpWithoutUnboundedGrowth() {
        assertEquals(70f, danmakuTextSizePx(25, 2.0f, 3840), 0.01f)
        assertEquals(100f, danmakuTextSizePx(25, 8.0f, 3840), 0.01f)
    }

    @Test
    fun missingViewportWidth_fallsBackToDensityScale() {
        assertEquals(30f, danmakuTextSizePx(25, 1.0f, 0), 0.01f)
    }
}
