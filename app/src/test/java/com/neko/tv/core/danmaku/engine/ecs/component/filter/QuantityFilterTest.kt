package com.neko.tv.core.danmaku.engine.ecs.component.filter

import org.junit.Assert.assertEquals
import org.junit.Test

class QuantityFilterTest {

    @Test
    fun factor_isInverseOfMaxCount() {
        assertEquals(0.025f, quantityFilterFactor(40), 0.0001f)
        assertEquals(0.01f, quantityFilterFactor(100), 0.0001f)
        assertEquals(0.5f, quantityFilterFactor(2), 0.0001f)
    }

    @Test
    fun factor_isOneWhenCountDisabledOrInvalid() {
        assertEquals(1f, quantityFilterFactor(0), 0.0001f)
        assertEquals(1f, quantityFilterFactor(-1), 0.0001f)
    }
}
