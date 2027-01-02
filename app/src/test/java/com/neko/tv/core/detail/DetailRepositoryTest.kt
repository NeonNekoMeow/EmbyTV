package com.neko.tv.core.detail

import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.testutil.FakeEmbyApi
import com.neko.tv.testutil.FakeSessionPersistence
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class DetailRepositoryTest {

    private val userId = "user-1"
    private val itemId = "movie-1"

    private fun repository(api: FakeEmbyApi, cache: TtlCache<String, Any> = TtlCache()) =
        DetailRepository(api = api, cache = cache, limiter = NetworkRequestLimiter())

    @Test
    fun setPlayed_nonSuccessResponse_returnsMappedFailure() = runBlocking {
        val api = FakeEmbyApi()
        val repo = repository(api)

        api.onMarkPlayed = { _, _ -> Response.error<Unit>(500, "server error".toResponseBody()) }
        assertEquals(
            DetailResult.Failure(DetailLoadError.ServerError),
            repo.setPlayed(userId, itemId, played = true),
        )

        api.onMarkPlayed = { _, _ -> Response.error<Unit>(401, "unauthorized".toResponseBody()) }
        assertEquals(
            DetailResult.Failure(DetailLoadError.Unauthorized),
            repo.setPlayed(userId, itemId, played = true),
        )

        api.onMarkUnplayed = { _, _ -> Response.error<Unit>(400, "bad request".toResponseBody()) }
        assertEquals(
            DetailResult.Failure(DetailLoadError.InvalidResponse),
            repo.setPlayed(userId, itemId, played = false),
        )

        api.onMarkPlayed = { _, _ -> Response.success(Unit) }
        assertEquals(DetailResult.Success(Unit), repo.setPlayed(userId, itemId, played = true))
    }

    @Test
    fun setFavorite_nonSuccessResponse_returnsMappedFailure() = runBlocking {
        val api = FakeEmbyApi()
        val repo = repository(api)

        api.onMarkFavorite = { _, _ -> Response.error<Unit>(404, "missing".toResponseBody()) }
        assertEquals(
            DetailResult.Failure(DetailLoadError.InvalidResponse),
            repo.setFavorite(userId, itemId, favorite = true),
        )

        api.onUnmarkFavorite = { _, _ -> Response.error<Unit>(503, "unavailable".toResponseBody()) }
        assertEquals(
            DetailResult.Failure(DetailLoadError.ServerError),
            repo.setFavorite(userId, itemId, favorite = false),
        )

        api.onUnmarkFavorite = { _, _ -> Response.success(Unit) }
        assertEquals(DetailResult.Success(Unit), repo.setFavorite(userId, itemId, favorite = false))
    }

    @Test
    fun itemCache_isScopedByServerUrl() = runBlocking {
        val cache: TtlCache<String, Any> = TtlCache(clock = { 1_000L })
        val store = FakeSessionPersistence(initial = session("http://emby-a.test"), deviceId = "device-1")
        var calls = 0
        val api = FakeEmbyApi().apply {
            onItemDetail = { _, _ ->
                calls += 1
                MediaItemDto(id = itemId, name = "Movie $calls", type = "Movie")
            }
        }
        val repo = DetailRepository(
            api = api,
            cache = cache,
            limiter = NetworkRequestLimiter(),
            sessionProvider = store,
        )

        val first = repo.getItem(userId, itemId) as DetailResult.Success<DetailItem>
        assertEquals("Movie 1", first.value.name)
        assertEquals(
            "Movie 1",
            (repo.getItem(userId, itemId) as DetailResult.Success<DetailItem>).value.name,
        )
        assertEquals(1, calls)

        store.session = session("http://emby-b.test")
        val switched = repo.getItem(userId, itemId) as DetailResult.Success<DetailItem>
        assertEquals("Movie 2", switched.value.name)
        assertEquals(2, calls)
        assertTrue(repo.hasCachedItem(userId, itemId))
    }

    private fun session(serverUrl: String) = AuthSession(
        serverUrl = serverUrl,
        serverName = "Living Room",
        serverId = "server-1",
        sessionId = "session-1",
        userId = userId,
        userName = "Alice",
        accessToken = "access-token",
        deviceId = "device-1",
    )
}
