package com.neko.tv.core.mdblist

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.ExternalRequestLimiter
import java.io.File
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException
import retrofit2.Response
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MdblistRepositoryTest {

    @Test
    fun mapping_extractsEachSourceIndependently_andHidesInvalidOrMissing() {
        val dto = MdblistResponseDto(
            ratings = listOf(
                MdblistRatingDto(source = "imdb", value = 8.6, score = 86.0),
                MdblistRatingDto(source = "themoviedb", value = 8.2, score = 82.0),
                MdblistRatingDto(source = "Rotten Tomatoes", value = 94.0, score = 94.0),
                MdblistRatingDto(source = "metacritic", value = 78.0, score = 78.0),
                MdblistRatingDto(source = "trakt", value = 9.0, score = 90.0),
            ),
        )
        val ratings = mapMdblistRatings(dto)
        assertEquals(8.6, ratings.imdb!!, 0.0001)
        assertEquals(8.2, ratings.tmdb!!, 0.0001)
        assertEquals(94.0, ratings.rottenTomatoes!!, 0.0001)
        assertEquals(78.0, ratings.metacritic!!, 0.0001)
        assertTrue(ratings.hasAny)

        // Missing one source doesn't affect the others; zero/out-of-range hides only that source.
        val partial = mapMdblistRatings(
            MdblistResponseDto(
                ratings = listOf(
                    MdblistRatingDto(source = "imdb", value = 0.0, score = 0.0),
                    MdblistRatingDto(source = "tmdb", value = 7.4),
                    MdblistRatingDto(source = "tomatoes", value = -5.0),
                    MdblistRatingDto(source = "metacritic", value = 150.0),
                ),
            ),
        )
        assertNull(partial.imdb)
        assertEquals(7.4, partial.tmdb!!, 0.0001)
        assertNull(partial.rottenTomatoes)
        assertNull(partial.metacritic)

        // value missing: 10-point score/10 and percent score are used; invalid high value ignored.
        val scoreFallback = mapMdblistRatings(
            MdblistResponseDto(
                ratings = listOf(
                    MdblistRatingDto(source = "imdb", score = 88.0),
                    MdblistRatingDto(source = "rotten_tomatoes", score = 91.0),
                    MdblistRatingDto(source = "tmdb", value = 12.0, score = 80.0),
                ),
            ),
        )
        assertEquals(8.8, scoreFallback.imdb!!, 0.0001)
        assertEquals(91.0, scoreFallback.rottenTomatoes!!, 0.0001)
        assertEquals(8.0, scoreFallback.tmdb!!, 0.0001)

        val empty = mapMdblistRatings(MdblistResponseDto())
        assertFalse(empty.hasAny)
        assertNull(empty.imdb)
        assertNull(empty.tmdb)
        assertNull(empty.rottenTomatoes)
        assertNull(empty.metacritic)
        assertFalse(mapMdblistRatings(null).hasAny)
    }

    @Test
    fun keyResolverAndDraft_normalizeTrimAndBlankClears() {
        assertEquals("runtime-key", MdblistKeyResolver.resolve(" runtime-key ", "build-key"))
        assertEquals("build-key", MdblistKeyResolver.resolve("   ", " build-key "))
        assertEquals("", MdblistKeyResolver.resolve(null, null))
        assertEquals("tk-123", normalizeApiKeyDraft("  tk-123 \n"))
        assertEquals("", normalizeApiKeyDraft("   "))
        assertEquals("", normalizeApiKeyDraft(null))
        assertEquals("tmdb-runtime", com.neko.tv.core.tmdb.TmdbKeyResolver.resolve("tmdb-runtime", "tmdb-build"))
        assertEquals("tmdb-build", com.neko.tv.core.tmdb.TmdbKeyResolver.resolve("", "tmdb-build"))
    }

    @Test
    fun repository_cachesByItemType_imdbThenTmdbFallback_noKeyZeroCalls() = runBlocking {
        val api = FakeMdblistApi()
        val key = FixedKeyProvider("mdblist-key")
        val cache = newCacheStore()
        val repo = MdblistRepository(api, ExternalRequestLimiter(), key, cache)
        assertTrue(repo.isConfigured())

        val first = repo.getRatings("movie", "tt123", 603, "Movie", 2024)
        val second = repo.getRatings("movie", "tt123", 603, "Movie", 2024)
        assertEquals(first, second)
        assertEquals(8.6, first?.imdb!!, 0.0001)
        assertEquals(94.0, first.rottenTomatoes!!, 0.0001)
        assertEquals(1, api.imdbCalls)
        assertEquals(0, api.tmdbCalls)
        assertEquals("mdblist-key", api.lastKey)
        assertEquals("movie", api.lastType)
        assertEquals("zh-CN", api.lastLanguage)

        // Invalidating the cache forces exactly one fresh request on the next lookup.
        repo.invalidateCache()
        repo.getRatings("movie", "tt123", 603, "Movie", 2024)
        assertEquals(2, api.imdbCalls)

        // An explicit IMDb 404 falls back to the TMDB identifier endpoint.
        api.notFoundImdb = true
        val show = repo.getRatings("show", "tt999", 700, "Show", 2025)
        assertEquals(8.6, show?.imdb!!, 0.0001)
        assertEquals(1, api.tmdbCalls)
        assertEquals("show", api.lastType)
        api.notFoundImdb = false

        // Unconfigured key -> zero calls and null result.
        val noKeyApi = FakeMdblistApi()
        val noKeyRepo = MdblistRepository(noKeyApi, ExternalRequestLimiter(), FixedKeyProvider(""), newCacheStore())
        assertFalse(noKeyRepo.isConfigured())
        assertNull(noKeyRepo.getRatings("movie", "tt1", 1, "x", 2024))
        assertEquals(0, noKeyApi.imdbCalls + noKeyApi.tmdbCalls)

        // No identifiers -> null without request.
        assertNull(repo.getRatings("movie", null, null, "x", 2024))
    }

    @Test
    fun repository_failureReturnsNullAndIsNotCached() = runBlocking {
        val api = FakeMdblistApi().apply { failImdb = true; failTmdb = true }
        val repo = MdblistRepository(api, ExternalRequestLimiter(), FixedKeyProvider("k"), newCacheStore())
        assertNull(repo.getRatings("movie", "tt1", 10, "x", 2024))
        assertEquals(1, api.imdbCalls)
        // Network/IO failures are not an explicit "not found": no second fallback request.
        assertEquals(0, api.tmdbCalls)
        // Failure was not cached: the next call tries the IMDb endpoint again.
        assertNull(repo.getRatings("movie", "tt1", 10, "x", 2024))
        assertEquals(2, api.imdbCalls)
        assertEquals(0, api.tmdbCalls)

        // An explicit 404 on both endpoints is also not cached.
        val notFoundApi = FakeMdblistApi().apply { notFoundImdb = true; notFoundTmdb = true }
        val notFoundRepo = MdblistRepository(notFoundApi, ExternalRequestLimiter(), FixedKeyProvider("k"), newCacheStore())
        assertNull(notFoundRepo.getRatings("movie", "tt1", 10, "x", 2024))
        assertEquals(1, notFoundApi.imdbCalls)
        assertEquals(1, notFoundApi.tmdbCalls)
    }

    @Test
    fun repository_ratingsPersistAcrossRestartFor24Hours_andExpireAtBoundary() = runBlocking {
        val file = tempCacheFile()
        val start = 1_700_000_000_000L
        val clock = FakeWallClock(start)
        val api = FakeMdblistApi()
        val repo = MdblistRepository(
            api,
            ExternalRequestLimiter(),
            FixedKeyProvider("mdblist-key"),
            MdblistCacheStore(file, clock, debounceMillis = 0L),
        )
        val first = repo.getRatings("movie", "tt123", 603, "Movie", 2024)
        assertEquals(8.6, first?.imdb!!, 0.0001)
        assertEquals(1, api.imdbCalls)
        assertTrue(!file.readText().contains("mdblist-key"))

        clock.now = start + MdblistCacheStore.TTL_MILLIS - 1_000L
        val offlineApi = FakeMdblistApi()
        val restarted = MdblistRepository(
            offlineApi,
            ExternalRequestLimiter(),
            FixedKeyProvider("mdblist-key"),
            MdblistCacheStore(file, clock, debounceMillis = 0L),
        )
        assertEquals(first, restarted.getRatings("movie", "tt123", 603, "Movie", 2024))
        assertEquals(0, offlineApi.imdbCalls + offlineApi.tmdbCalls)

        clock.now = start + MdblistCacheStore.TTL_MILLIS
        val expiredApi = FakeMdblistApi()
        val expired = MdblistRepository(
            expiredApi,
            ExternalRequestLimiter(),
            FixedKeyProvider("mdblist-key"),
            MdblistCacheStore(file, clock, debounceMillis = 0L),
        )
        assertEquals(first, expired.getRatings("movie", "tt123", 603, "Movie", 2024))
        assertEquals(1, expiredApi.imdbCalls)

        expired.invalidateCache()
        clock.now = start + MdblistCacheStore.TTL_MILLIS + 1_000L
        val clearedApi = FakeMdblistApi()
        val cleared = MdblistRepository(
            clearedApi,
            ExternalRequestLimiter(),
            FixedKeyProvider("mdblist-key"),
            MdblistCacheStore(file, clock, debounceMillis = 0L),
        )
        assertTrue(cleared.getRatings("movie", "tt123", 603, "Movie", 2024) != null)
        assertEquals(1, clearedApi.imdbCalls)
    }

    private fun tempCacheFile(): File =
        File.createTempFile("mdblist-cache-", ".json").also { it.delete() }

    private fun newCacheStore(): MdblistCacheStore =
        MdblistCacheStore(tempCacheFile(), FakeWallClock(1_700_000_000_000L), debounceMillis = 0L)

    private class FakeWallClock(var now: Long) : WallClock {
        override fun nowMillis(): Long = now
    }

    private class FixedKeyProvider(private val key: String) : MdblistApiKeyProvider {
        override suspend fun apiKey(): String = key
    }

    private class FakeMdblistApi : MdblistApi {
        var imdbCalls = 0
        var tmdbCalls = 0
        var failImdb = false
        var failTmdb = false
        var notFoundImdb = false
        var notFoundTmdb = false
        var lastKey: String? = null
        var lastType: String? = null
        var lastLanguage: String? = null

        private val dto = MdblistResponseDto(
            ratings = listOf(
                MdblistRatingDto(source = "imdb", value = 8.6, score = 86.0),
                MdblistRatingDto(source = "tmdb", value = 8.2, score = 82.0),
                MdblistRatingDto(source = "tomatoes", value = 94.0, score = 94.0),
                MdblistRatingDto(source = "metacritic", value = 78.0, score = 78.0),
            ),
        )

        override suspend fun getByImdb(
            type: String,
            id: String,
            apiKey: String,
            language: String,
        ): MdblistResponseDto {
            imdbCalls += 1
            lastKey = apiKey
            lastType = type
            lastLanguage = language
            if (notFoundImdb) throw httpNotFound()
            if (failImdb) throw IOException("imdb failed")
            return dto
        }

        override suspend fun getByTmdb(
            type: String,
            id: String,
            apiKey: String,
            language: String,
        ): MdblistResponseDto {
            tmdbCalls += 1
            lastKey = apiKey
            lastType = type
            lastLanguage = language
            if (notFoundTmdb) throw httpNotFound()
            if (failTmdb) throw IOException("tmdb failed")
            return dto
        }

        private fun httpNotFound(): HttpException = HttpException(
            Response.error<Any>(404, "not found".toResponseBody("text/plain".toMediaType())),
        )
    }
}
