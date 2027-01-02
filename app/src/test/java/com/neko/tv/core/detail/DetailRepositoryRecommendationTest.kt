package com.neko.tv.core.detail

import com.neko.tv.core.network.ItemsResultDto
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.testutil.FakeEmbyApi
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailRepositoryRecommendationTest {

    private val tvRecommendation = TmdbRecommendation(
        tmdbId = 603,
        mediaType = "tv",
        title = "长夜行",
        originalTitle = "The Long Night Walk",
        year = 2024,
    )

    private fun item(
        id: String,
        name: String = "长夜行",
        type: String = "Series",
        year: Int? = 2024,
    ) = MediaItemDto(id = id, name = name, type = type, productionYear = year)

    private fun repository(api: FakeEmbyApi, cache: TtlCache<String, Any> = TtlCache()) =
        DetailRepository(api = api, cache = cache, limiter = NetworkRequestLimiter())

    @Test
    fun providerIdHit_returnsItemWithoutSearch_andCachesResult() = runBlocking {
        val api = FakeEmbyApi().apply {
            onProviderIdItems = { ItemsResultDto(items = listOf(item("series-9"))) }
        }
        val repo = repository(api)

        assertEquals(DetailResult.Success("series-9"), repo.findLibraryItemForRecommendation("user-1", tvRecommendation))
        val call = api.providerIdCalls.single()
        assertEquals("user-1", call.userId)
        assertEquals("tmdb.603", call.providerId)
        assertEquals("Series", call.includeItemTypes)
        assertTrue(call.recursive)
        assertTrue(api.searchCalls.isEmpty())

        // Cached hit: no second provider-id or search request.
        assertEquals(DetailResult.Success("series-9"), repo.findLibraryItemForRecommendation("user-1", tvRecommendation))
        assertEquals(1, api.providerIdCalls.size)
        assertTrue(api.searchCalls.isEmpty())
    }

    @Test
    fun providerWrongTypeOrExcluded_fallsBackToTitleSearchAndMatchesByYear() = runBlocking {
        val api = FakeEmbyApi().apply {
            onProviderIdItems = {
                ItemsResultDto(
                    items = listOf(
                        item("current-series", type = "Series"),
                        item("movie-1", type = "Movie"),
                    ),
                )
            }
            onSearchItems = {
                ItemsResultDto(
                    items = listOf(
                        item("series-old", year = 2019),
                        item("series-near", year = 2023),
                        item("movie-2", type = "Movie", year = 2024),
                        item("series-excluded", year = 2024),
                    ),
                )
            }
        }
        val repo = repository(api)
        val result = repo.findLibraryItemForRecommendation(
            userId = "user-1",
            recommendation = tvRecommendation,
            excludeItemIds = setOf("current-series", "series-excluded"),
        )
        assertEquals(DetailResult.Success("series-near"), result)
        val search = api.searchCalls.single()
        assertEquals("长夜行", search.searchTerm)
        assertEquals("Series", search.includeItemTypes)
        assertEquals("ProductionYear,OriginalTitle", search.fields)
    }

    @Test
    fun providerFailure_fallsBackToOriginalTitle_andCachesHit() = runBlocking {
        val api = FakeEmbyApi().apply {
            onProviderIdItems = { throw IOException("provider lookup unsupported") }
            onSearchItems = { call ->
                if (call.searchTerm == "The Long Night Walk") {
                    ItemsResultDto(
                        items = listOf(item("series-7", name = "The Long Night Walk", year = 2024)),
                    )
                } else {
                    ItemsResultDto()
                }
            }
        }
        val repo = repository(api)
        assertEquals(DetailResult.Success("series-7"), repo.findLibraryItemForRecommendation("user-1", tvRecommendation))
        assertEquals(listOf("长夜行", "The Long Night Walk"), api.searchCalls.map { it.searchTerm })

        assertEquals(DetailResult.Success("series-7"), repo.findLibraryItemForRecommendation("user-1", tvRecommendation))
        assertEquals(2, api.searchCalls.size)
        assertEquals(1, api.providerIdCalls.size)
    }

    @Test
    fun confirmedMiss_isCachedBrieflyWithNoRepeatRequests() = runBlocking {
        val api = FakeEmbyApi().apply {
            onProviderIdItems = { ItemsResultDto() }
            onSearchItems = { ItemsResultDto() }
        }
        val repo = repository(api)
        assertEquals(DetailResult.Success(null), repo.findLibraryItemForRecommendation("user-1", tvRecommendation))
        assertEquals(1, api.providerIdCalls.size)
        assertEquals(2, api.searchCalls.size)

        assertEquals(DetailResult.Success(null), repo.findLibraryItemForRecommendation("user-1", tvRecommendation))
        assertEquals(1, api.providerIdCalls.size)
        assertEquals(2, api.searchCalls.size)
    }

    @Test
    fun searchFailure_isFailureAndNeverCached() = runBlocking {
        val api = FakeEmbyApi().apply {
            onProviderIdItems = { ItemsResultDto() }
            onSearchItems = { throw IOException("network down") }
        }
        val repo = repository(api)
        val failed = repo.findLibraryItemForRecommendation("user-1", tvRecommendation)
        assertTrue(failed is DetailResult.Failure)
        assertEquals(DetailLoadError.Unreachable, (failed as DetailResult.Failure).error)

        // Failure was not cached: the next call retries and can recover.
        api.onSearchItems = { ItemsResultDto() }
        assertEquals(DetailResult.Success(null), repo.findLibraryItemForRecommendation("user-1", tvRecommendation))
        assertEquals(2, api.providerIdCalls.size)
    }

    @Test
    fun movieRecommendation_usesMovieTypeAndDistinctCacheKeysPerUser() = runBlocking {
        val api = FakeEmbyApi().apply {
            onProviderIdItems = { call ->
                ItemsResultDto(
                    items = listOf(
                        item(
                            id = if (call.userId == "user-a") "movie-a" else "movie-b",
                            type = "Movie",
                        ),
                    ),
                )
            }
        }
        val repo = repository(api)
        val movie = TmdbRecommendation(tmdbId = 155, mediaType = "movie", title = "蝙蝠侠", year = 2008)
        assertEquals(DetailResult.Success("movie-a"), repo.findLibraryItemForRecommendation("user-a", movie))
        assertEquals(DetailResult.Success("movie-b"), repo.findLibraryItemForRecommendation("user-b", movie))
        assertEquals(listOf("Movie", "Movie"), api.providerIdCalls.map { it.includeItemTypes })
        assertEquals(listOf("tmdb.155", "tmdb.155"), api.providerIdCalls.map { it.providerId })
    }

    @Test
    fun providerHitOnlyExcludedItem_doesNotReturnCurrentItem() = runBlocking {
        val api = FakeEmbyApi().apply {
            onProviderIdItems = {
                ItemsResultDto(items = listOf(item("current-series")))
            }
            onSearchItems = { ItemsResultDto(items = listOf(item("current-series"))) }
        }
        val repo = repository(api)
        assertEquals(
            DetailResult.Success(null),
            repo.findLibraryItemForRecommendation(
                "user-1",
                tvRecommendation,
                excludeItemIds = setOf("current-series"),
            ),
        )
    }

    @Test
    fun excludedMiss_doesNotPoisonUnexcludedLookup() = runBlocking {
        val api = FakeEmbyApi().apply {
            onProviderIdItems = { ItemsResultDto(items = listOf(item("series-9"))) }
            onSearchItems = { ItemsResultDto(items = listOf(item("series-9"))) }
        }
        val repo = repository(api)

        assertEquals(
            DetailResult.Success(null),
            repo.findLibraryItemForRecommendation(
                "user-1",
                tvRecommendation,
                excludeItemIds = setOf("series-9"),
            ),
        )
        assertEquals(
            DetailResult.Success("series-9"),
            repo.findLibraryItemForRecommendation("user-1", tvRecommendation),
        )
    }

    @Test
    fun excludedPositiveMatch_doesNotChangeUnexcludedResult() = runBlocking {
        val api = FakeEmbyApi().apply {
            onProviderIdItems = {
                ItemsResultDto(items = listOf(item("series-a"), item("series-b")))
            }
            onSearchItems = {
                ItemsResultDto(items = listOf(item("series-a"), item("series-b")))
            }
        }
        val repo = repository(api)

        assertEquals(
            DetailResult.Success("series-b"),
            repo.findLibraryItemForRecommendation(
                "user-1",
                tvRecommendation,
                excludeItemIds = setOf("series-a"),
            ),
        )
        assertEquals(
            DetailResult.Success("series-a"),
            repo.findLibraryItemForRecommendation("user-1", tvRecommendation),
        )
        assertEquals(
            DetailResult.Success("series-b"),
            repo.findLibraryItemForRecommendation(
                "user-1",
                tvRecommendation,
                excludeItemIds = setOf("series-a"),
            ),
        )
        assertEquals(2, api.providerIdCalls.size)
    }

    @Test
    fun externalLookup_usesProviderIdWhenTmdbIdPresent() = runBlocking {
        val api = FakeEmbyApi().apply {
            onProviderIdItems = {
                ItemsResultDto(items = listOf(item("movie-9", name = "Batman", type = "Movie", year = 2022)))
            }
        }
        val repo = repository(api)
        val result = repo.findLibraryItemForExternalItem(
            userId = "user-1",
            lookupKey = "trakt:movie:trakt:100",
            mediaType = "movie",
            tmdbId = 603,
            title = "Batman",
            originalTitle = null,
            year = 2022,
        )
        assertEquals(DetailResult.Success("movie-9"), result)
        val call = api.providerIdCalls.single()
        assertEquals("tmdb.603", call.providerId)
        assertEquals("Movie", call.includeItemTypes)
        assertTrue(api.searchCalls.isEmpty())
    }

    @Test
    fun externalLookup_withoutTmdbId_isolatesCacheByLookupKey() = runBlocking {
        val api = FakeEmbyApi().apply {
            onSearchItems = { call ->
                when (call.searchTerm) {
                    "电影甲" -> ItemsResultDto(
                        items = listOf(item("movie-a", name = "电影甲", type = "Movie", year = 2024)),
                    )
                    else -> ItemsResultDto()
                }
            }
        }
        val repo = repository(api)
        assertEquals(
            DetailResult.Success("movie-a"),
            repo.findLibraryItemForExternalItem(
                userId = "user-1",
                lookupKey = "douban:1",
                mediaType = "movie",
                tmdbId = null,
                title = "电影甲",
                originalTitle = null,
                year = 2024,
            ),
        )
        // A second title-only item must not reuse the tmdbId=0 cache entry of the first one.
        assertEquals(
            DetailResult.Success(null),
            repo.findLibraryItemForExternalItem(
                userId = "user-1",
                lookupKey = "douban:2",
                mediaType = "movie",
                tmdbId = null,
                title = "电影乙",
                originalTitle = null,
                year = 2024,
            ),
        )
        assertEquals(listOf("电影甲", "电影乙"), api.searchCalls.map { it.searchTerm })
        assertTrue(api.providerIdCalls.isEmpty())

        // Repeated lookup of the same external item hits its cache.
        assertEquals(
            DetailResult.Success("movie-a"),
            repo.findLibraryItemForExternalItem(
                userId = "user-1",
                lookupKey = "douban:1",
                mediaType = "movie",
                tmdbId = null,
                title = "电影甲",
                originalTitle = null,
                year = 2024,
            ),
        )
        assertEquals(2, api.searchCalls.size)
    }
}
