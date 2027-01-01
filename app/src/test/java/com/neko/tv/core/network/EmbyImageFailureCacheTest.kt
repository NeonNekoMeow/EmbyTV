package com.neko.tv.core.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyImageFailureCacheTest {

    @Test
    fun markFailed_isRemembered_andCleared() {
        EmbyImageFailureCache.clear()
        val url = "https://host/Items/1/Images/Thumb?maxWidth=720"
        assertFalse(EmbyImageFailureCache.isFailed(url))

        EmbyImageFailureCache.markFailed(url)
        assertTrue(EmbyImageFailureCache.isFailed(url))
        assertFalse(EmbyImageFailureCache.isFailed("https://host/Items/1/Images/Primary?maxWidth=720"))

        EmbyImageFailureCache.clear()
        assertFalse(EmbyImageFailureCache.isFailed(url))
    }

    @Test
    fun blankUrl_isIgnored() {
        EmbyImageFailureCache.clear()
        EmbyImageFailureCache.markFailed("")
        assertFalse(EmbyImageFailureCache.isFailed(""))
    }
}
