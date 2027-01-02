package com.neko.tv.core.network

import coil3.network.HttpException
import coil3.network.NetworkResponse
import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyImageFailureCacheTest {

    private val url = "https://host/Items/1/Images/Thumb?maxWidth=720"

    @Test
    fun markFailed_isRemembered_andCleared() {
        EmbyImageFailureCache.clear()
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
        EmbyImageFailureCache.markFailed("", permanent = true)
        assertFalse(EmbyImageFailureCache.isFailed(""))
    }

    @Test
    fun permanentFailure_isRememberedBeyondTransientTtl() {
        EmbyImageFailureCache.clear()
        val now = 1_000L
        EmbyImageFailureCache.markFailed(url, permanent = true, nowMillis = now)
        assertTrue(EmbyImageFailureCache.isFailed(url, now + 1L))
        assertTrue(
            EmbyImageFailureCache.isFailed(
                url,
                now + EmbyImageFailureCache.TRANSIENT_TTL_MILLIS * 1_000L,
            ),
        )
    }

    @Test
    fun transientFailure_expiresAfterTtl() {
        EmbyImageFailureCache.clear()
        val now = 5_000L
        EmbyImageFailureCache.markFailed(url, nowMillis = now)
        assertTrue(EmbyImageFailureCache.isFailed(url, now + EmbyImageFailureCache.TRANSIENT_TTL_MILLIS - 1L))
        assertFalse(EmbyImageFailureCache.isFailed(url, now + EmbyImageFailureCache.TRANSIENT_TTL_MILLIS))
    }

    @Test
    fun transientFailure_canBeRetriedAfterExpiry() {
        EmbyImageFailureCache.clear()
        val now = 10_000L
        EmbyImageFailureCache.markFailed(url, permanent = false, nowMillis = now)
        val afterExpiry = now + EmbyImageFailureCache.TRANSIENT_TTL_MILLIS + 1L
        assertFalse(EmbyImageFailureCache.isFailed(url, afterExpiry))

        EmbyImageFailureCache.markFailed(url, permanent = false, nowMillis = afterExpiry)
        assertTrue(EmbyImageFailureCache.isFailed(url, afterExpiry + 1L))
    }

    @Test
    fun clear_removesPermanentAndTransientEntries() {
        EmbyImageFailureCache.clear()
        val permanentUrl = "$url&permanent=1"
        val transientUrl = "$url&transient=1"
        EmbyImageFailureCache.markFailed(permanentUrl, permanent = true, nowMillis = 1_000L)
        EmbyImageFailureCache.markFailed(transientUrl, permanent = false, nowMillis = 1_000L)
        assertTrue(EmbyImageFailureCache.isFailed(permanentUrl, 2_000L))
        assertTrue(EmbyImageFailureCache.isFailed(transientUrl, 2_000L))

        EmbyImageFailureCache.clear()
        assertFalse(EmbyImageFailureCache.isFailed(permanentUrl, 2_000L))
        assertFalse(EmbyImageFailureCache.isFailed(transientUrl, 2_000L))
    }

    @Test
    fun capacityLimit_evictsOldestEntries() {
        EmbyImageFailureCache.clear()
        val urls = (0..256).map { "https://host/Items/$it/Images/Primary?maxWidth=720" }
        urls.forEach { EmbyImageFailureCache.markFailed(it, permanent = true, nowMillis = 1_000L) }
        assertFalse(EmbyImageFailureCache.isFailed(urls.first(), 2_000L))
        assertTrue(EmbyImageFailureCache.isFailed(urls[1], 2_000L))
        assertTrue(EmbyImageFailureCache.isFailed(urls.last(), 2_000L))
    }

    @Test
    fun state_isFailed_tracksRecordedFailureAndExpiry() {
        EmbyImageFailureCache.clear()
        val state = EmbyImageFailureState()
        val now = 5_000L
        assertFalse(state.isFailed(url, now))

        state.recordFailure(url, permanent = false, nowMillis = now)
        assertTrue(state.isFailed(url, now + 1L))
        assertFalse(state.isFailed(url, now + EmbyImageFailureCache.TRANSIENT_TTL_MILLIS))

        EmbyImageFailureCache.clear()
        assertFalse(state.isFailed("https://host/Items/1/Images/Primary?maxWidth=720", now + 1L))

        val permanentState = EmbyImageFailureState()
        permanentState.recordFailure(url, permanent = true, nowMillis = now)
        assertTrue(permanentState.isFailed(url, now + EmbyImageFailureCache.TRANSIENT_TTL_MILLIS * 2))
    }

    @Test
    fun throwableClassification_only404IsPermanent() {
        assertTrue(embyImageFailureIsPermanent(HttpException(NetworkResponse(code = 404))))
        assertFalse(embyImageFailureIsPermanent(HttpException(NetworkResponse(code = 500))))
        assertFalse(embyImageFailureIsPermanent(HttpException(NetworkResponse(code = 403))))
        assertFalse(embyImageFailureIsPermanent(IOException("timeout")))
        assertFalse(embyImageFailureIsPermanent(null))
        assertTrue(
            embyImageFailureIsPermanent(
                RuntimeException("wrapped", HttpException(NetworkResponse(code = 404))),
            ),
        )
        assertFalse(
            embyImageFailureIsPermanent(
                RuntimeException("wrapped", HttpException(NetworkResponse(code = 503))),
            ),
        )
    }
}
