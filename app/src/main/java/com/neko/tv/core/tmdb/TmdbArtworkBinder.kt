package com.neko.tv.core.tmdb

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * ViewModel-local glue that connects a [TmdbArtworkLoader] to a feature's immutable UI state.
 *
 * Each ViewModel constructs its own binder (and therefore its own loader and screen-local caches);
 * nothing is shared across ViewModel instances. The underlying loader is created lazily on the
 * first request so screens that never report a visible card issue zero TMDB requests, and the
 * loader's dedupe/coalescing behavior is unchanged.
 */
class TmdbArtworkBinder<S : Any>(
    tmdb: TmdbDataSource,
    scope: CoroutineScope,
    private val state: MutableStateFlow<S>,
    private val merge: (S, TmdbArtworkState) -> S,
) {
    private val loader: TmdbArtworkLoader by lazy {
        TmdbArtworkLoader(tmdb, scope) { artwork ->
            state.update { current -> merge(current, artwork) }
        }
    }

    /** Resolves TMDB artwork once for a visible card; fallback stays Emby. */
    fun request(mediaType: String, tmdbId: Int) {
        loader.request(mediaType, tmdbId)
    }
}
