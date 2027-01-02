package com.neko.tv.core.network

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import coil3.network.HttpException
import kotlinx.coroutines.delay

/**
 * Bounded in-memory memory of Emby image URLs that resolved to an error. Missing images (HTTP
 * 404) are remembered permanently for the session; transient failures (IO, timeout, decode,
 * non-404 HTTP errors) expire after [TRANSIENT_TTL_MILLIS] so the URL can be retried. Cleared
 * together with the Coil image caches.
 */
object EmbyImageFailureCache {

    const val TRANSIENT_TTL_MILLIS: Long = 90_000L

    private const val MAX_ENTRIES = 256
    private const val PERMANENT = Long.MAX_VALUE

    private data class Entry(val expiresAtMillis: Long)

    private val failed = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
            size > MAX_ENTRIES
    }

    @Synchronized
    fun isFailed(url: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val entry = failed[url] ?: return false
        if (entry.expiresAtMillis <= nowMillis) {
            failed.remove(url)
            return false
        }
        return true
    }

    @Synchronized
    fun markFailed(
        url: String,
        permanent: Boolean = false,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (url.isBlank()) return
        val expiresAt = if (permanent) PERMANENT else nowMillis + TRANSIENT_TTL_MILLIS
        failed[url] = Entry(expiresAt)
    }

    @Synchronized
    fun clear() {
        failed.clear()
    }
}

/** True only for a missing image (HTTP 404); every other failure is treated as transient. */
fun embyImageFailureIsPermanent(throwable: Throwable?): Boolean {
    var current = throwable
    var depth = 0
    while (current != null && depth < 8) {
        if (current is HttpException) return current.response.code == 404
        current = current.cause
        depth++
    }
    return false
}

/** Per-image local failure state that lets transient failures retry once their TTL expires. */
@Stable
class EmbyImageFailureState internal constructor() {

    private var failures by mutableStateOf<Map<String, Long>>(emptyMap())

    fun isFailed(url: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val localExpiresAt = failures[url]
        return EmbyImageFailureCache.isFailed(url, nowMillis) &&
            (localExpiresAt == null || localExpiresAt > nowMillis)
    }

    fun recordFailure(
        url: String,
        throwable: Throwable?,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        recordFailure(url, embyImageFailureIsPermanent(throwable), nowMillis)
    }

    fun recordFailure(
        url: String,
        permanent: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (url.isBlank()) return
        EmbyImageFailureCache.markFailed(url, permanent = permanent, nowMillis = nowMillis)
        val expiresAt = if (permanent) Long.MAX_VALUE else nowMillis + EmbyImageFailureCache.TRANSIENT_TTL_MILLIS
        failures = failures + (url to expiresAt)
    }

    internal fun nextTransientExpiry(): Long? =
        failures.values.filter { it != Long.MAX_VALUE }.minOrNull()

    internal fun pruneExpired(nowMillis: Long = System.currentTimeMillis()) {
        val remaining = failures.filterValues { it > nowMillis }
        if (remaining.size != failures.size) failures = remaining
    }
}

/** Remembers failure state keyed by the image candidates and re-arms transient retries. */
@Composable
fun rememberEmbyImageFailures(
    key1: Any?,
    key2: Any? = Unit,
    key3: Any? = Unit,
): EmbyImageFailureState {
    val state = remember(key1, key2, key3) { EmbyImageFailureState() }
    val nextExpiry = state.nextTransientExpiry()
    LaunchedEffect(nextExpiry) {
        val expiry = nextExpiry ?: return@LaunchedEffect
        val remaining = expiry - System.currentTimeMillis()
        if (remaining > 0L) delay(remaining)
        state.pruneExpired()
    }
    return state
}
