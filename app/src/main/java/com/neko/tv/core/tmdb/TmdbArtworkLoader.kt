package com.neko.tv.core.tmdb

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Snapshot of resolved TMDB artwork for visible cards on one screen. */
data class TmdbArtworkState(
    val baseUrl: String? = null,
    val images: Map<String, TmdbImagePaths> = emptyMap(),
)

/** Stable map key for one TMDB title's artwork. */
fun tmdbArtworkKey(mediaType: String, tmdbId: Int): String =
    "${tmdbMediaTypeNormalized(mediaType)}:$tmdbId"

private fun tmdbMediaTypeNormalized(mediaType: String): String =
    if (mediaType.equals("tv", ignoreCase = true)) "tv" else "movie"

/**
 * Screen-local coordinator that resolves TMDB artwork only for cards that report themselves
 * visible. Requests are de-duplicated per title, the image base URL is fetched once per screen,
 * and results are delivered through [onState] on the caller's coroutine context so the owning
 * ViewModel can merge them into immutable UI state. Failures stay silent (Emby fallback).
 *
 * To keep the home page smooth while scrolling, lookups are concurrency-limited and results that
 * arrive in a burst are coalesced into one state emission per [FLUSH_WINDOW_MS] window instead of
 * one full-screen recomposition per resolved title.
 */
class TmdbArtworkLoader(
    private val tmdb: TmdbDataSource,
    private val scope: CoroutineScope,
    private val onState: (TmdbArtworkState) -> Unit,
) {
    private val requested = HashSet<String>()
    private val images = LinkedHashMap<String, TmdbImagePaths>()
    private var baseUrl: String? = null
    private var baseDeferred: Deferred<String?>? = null
    private val lookupLimiter = Semaphore(MAX_CONCURRENT_LOOKUPS)
    private var flushJob: Job? = null

    fun request(mediaType: String, tmdbId: Int) {
        if (tmdbId <= 0 || mediaType.isBlank()) return
        val normalizedType = tmdbMediaTypeNormalized(mediaType)
        val key = tmdbArtworkKey(normalizedType, tmdbId)
        if (!requested.add(key)) return
        scope.launch {
            val base = loadBaseUrl() ?: return@launch
            val paths = lookupLimiter.withPermit {
                tmdb.lookupImagePaths(normalizedType, tmdbId)
            } ?: return@launch
            if (!paths.hasAny) return@launch
            images[key] = paths
            baseUrl = base
            scheduleFlush()
        }
    }

    private fun scheduleFlush() {
        if (flushJob?.isActive == true) return
        flushJob = scope.launch {
            delay(FLUSH_WINDOW_MS)
            flushJob = null
            onState(TmdbArtworkState(baseUrl = baseUrl, images = images.toMap()))
        }
    }

    private suspend fun loadBaseUrl(): String? {
        baseUrl?.let { return it }
        val existing = baseDeferred?.takeIf { it.isActive }
        val deferred = existing ?: scope.async { tmdb.imageBaseUrl() }.also { baseDeferred = it }
        val resolved = runCatching { deferred.await() }.getOrNull() ?: return null
        baseUrl = resolved
        return resolved
    }

    companion object {
        /** Coalescing window for burst results arriving while a row scrolls into view. */
        const val FLUSH_WINDOW_MS: Long = 80L

        /** Maximum TMDB metadata lookups in flight at once. */
        const val MAX_CONCURRENT_LOOKUPS: Int = 2
    }
}
