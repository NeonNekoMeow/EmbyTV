package com.neko.tv.core.tmdb

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TmdbArtworkBinderTest {

    private data class ScreenState(
        val title: String = "",
        val tmdbArtworkBaseUrl: String? = null,
        val tmdbImages: Map<String, TmdbImagePaths> = emptyMap(),
    )

    private class FakeArtworkSource : TmdbDataSource {
        var baseCalls = 0
        var imageLookups = 0

        override suspend fun isConfigured(): Boolean = true

        override suspend fun imageBaseUrl(): String? {
            baseCalls += 1
            return "https://image.tmdb.org/t/p/"
        }

        override suspend fun lookupImagePaths(mediaType: String, tmdbId: Int): TmdbImagePaths {
            imageLookups += 1
            return TmdbImagePaths(posterPath = "/p$tmdbId.jpg")
        }
    }

    private fun newBinder(
        source: TmdbDataSource,
        scope: kotlinx.coroutines.CoroutineScope,
        state: MutableStateFlow<ScreenState>,
    ) = TmdbArtworkBinder(source, scope, state) { current, artwork ->
        current.copy(tmdbArtworkBaseUrl = artwork.baseUrl, tmdbImages = artwork.images)
    }

    @Test
    fun binder_isLazy_deduplicatesAndMergesArtworkIntoState() = runTest {
        val source = FakeArtworkSource()
        val state = MutableStateFlow(ScreenState(title = "首页"))
        val binder = newBinder(source, this, state)

        advanceUntilIdle()
        assertEquals(0, source.baseCalls)
        assertEquals(0, source.imageLookups)
        assertNull(state.value.tmdbArtworkBaseUrl)

        binder.request("movie", 603)
        binder.request("movie", 603)
        advanceUntilIdle()

        assertEquals(1, source.baseCalls)
        assertEquals(1, source.imageLookups)
        assertEquals("首页", state.value.title)
        assertEquals("https://image.tmdb.org/t/p/", state.value.tmdbArtworkBaseUrl)
        assertEquals("/p603.jpg", state.value.tmdbImages[tmdbArtworkKey("movie", 603)]?.posterPath)
    }

    @Test
    fun bindersArePerInstance_noSharedCacheAcrossViewModels() = runTest {
        val source = FakeArtworkSource()
        val firstState = MutableStateFlow(ScreenState(title = "首页"))
        val secondState = MutableStateFlow(ScreenState(title = "搜索"))
        val first = newBinder(source, this, firstState)
        val second = newBinder(source, this, secondState)

        first.request("tv", 1399)
        advanceUntilIdle()
        second.request("tv", 1399)
        advanceUntilIdle()

        assertEquals(2, source.imageLookups)
        assertEquals("/p1399.jpg", firstState.value.tmdbImages[tmdbArtworkKey("tv", 1399)]?.posterPath)
        assertEquals("/p1399.jpg", secondState.value.tmdbImages[tmdbArtworkKey("tv", 1399)]?.posterPath)
        assertEquals("首页", firstState.value.title)
        assertEquals("搜索", secondState.value.title)
    }
}
