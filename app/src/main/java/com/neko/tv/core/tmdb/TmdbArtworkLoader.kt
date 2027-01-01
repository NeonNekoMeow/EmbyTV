package com.neko.tv.core.tmdb

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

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

    fun request(mediaType: String, tmdbId: Int) {
        if (tmdbId <= 0 || mediaType.isBlank()) return
        val normalizedType = tmdbMediaTypeNormalized(mediaType)
        val key = tmdbArtworkKey(normalizedType, tmdbId)
        if (!requested.add(key)) return
        scope.launch {
            val base = loadBaseUrl() ?: return@launch
            val paths = tmdb.lookupImagePaths(normalizedType, tmdbId) ?: return@launch
            if (!paths.hasAny) return@launch
            images[key] = paths
            onState(TmdbArtworkState(baseUrl = base, images = images.toMap()))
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
}
