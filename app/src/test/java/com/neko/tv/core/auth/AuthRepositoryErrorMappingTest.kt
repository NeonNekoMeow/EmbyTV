package com.neko.tv.core.auth

import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.ItemsResultDto
import com.neko.tv.core.network.LoginRequestDto
import com.neko.tv.core.network.LoginResponseDto
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.PlaybackInfoRequestDto
import com.neko.tv.core.network.PlaybackInfoResponseDto
import com.neko.tv.core.network.PlayingSessionRequestDto
import com.neko.tv.core.network.PlayingStoppedRequestDto
import com.neko.tv.core.network.PublicSystemInfoDto
import com.neko.tv.core.network.PublicUserDto
import com.neko.tv.core.network.QueryFiltersDto
import com.neko.tv.core.network.SystemInfoDto
import com.neko.tv.core.network.UserDto
import com.neko.tv.core.network.cache.TtlCache
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/**
 * Deterministic error-classification tests for the Stage 2 auth endpoints. Uses a fake
 * [EmbyApi] so each transport/serialization/HTTP failure path is exercised without real delays.
 */
class AuthRepositoryErrorMappingTest {

    private val cache = TtlCache<String, Any>()
    private val api = FakeEmbyApi()
    private val repository = AuthRepository(api = api, cache = cache, limiter = NetworkRequestLimiter())

    @Test
    fun probeServer_mapsFailures_andNeverCachesThem() = runBlocking {
        api.publicInfo = { throw SocketTimeoutException("read timed out") }
        assertProbeFailure(AuthError.Timeout)

        api.publicInfo = { throw UnknownHostException("unknown host") }
        assertProbeFailure(AuthError.Unreachable)

        api.publicInfo = { throw ConnectException("connection refused") }
        assertProbeFailure(AuthError.Unreachable)

        api.publicInfo = { throw IOException("unexpected end of stream") }
        assertProbeFailure(AuthError.Unreachable)

        api.publicInfo = {
            throw SSLHandshakeException("Trust anchor for certification path not found").apply {
                initCause(CertificateException("untrusted"))
            }
        }
        assertProbeFailure(AuthError.TlsCertificate)

        api.publicInfo = { throw SSLPeerUnverifiedException("Hostname not verified") }
        assertProbeFailure(AuthError.TlsCertificate)

        api.publicInfo = { throw SerializationException("malformed json") }
        assertProbeFailure(AuthError.NotEmbyServer)

        api.publicInfo = { throw httpException(404) }
        assertProbeFailure(AuthError.NotEmbyServer)

        api.publicInfo = { throw httpException(401) }
        assertProbeFailure(AuthError.ServerError)

        api.publicInfo = { throw httpException(403) }
        assertProbeFailure(AuthError.ServerError)

        api.publicInfo = { throw httpException(500) }
        assertProbeFailure(AuthError.ServerError)

        assertEquals(0, cache.size)
    }

    @Test
    fun probeServer_missingPublicFields_isNotEmbyServer_andNotCached() = runBlocking {
        api.publicInfo = { PublicSystemInfoDto(id = "server-1", serverName = "", version = "4.8.0") }

        val result = repository.probeServer("192.168.1.10:8096")

        assertEquals(ServerProbeResult.Failure(AuthError.NotEmbyServer), result)
        assertEquals(0, cache.size)
    }

    @Test
    fun authenticate_mapsCredentialTransportAndServerFailures() = runBlocking {
        api.login = { _, _ -> throw httpException(401) }
        assertEquals(AuthenticateResult.Failure(AuthError.InvalidCredentials), authenticate())

        api.login = { _, _ -> throw httpException(403) }
        assertEquals(AuthenticateResult.Failure(AuthError.InvalidCredentials), authenticate())

        api.login = { _, _ -> throw httpException(404) }
        assertEquals(AuthenticateResult.Failure(AuthError.NotEmbyServer), authenticate())

        api.login = { _, _ -> throw httpException(500) }
        assertEquals(AuthenticateResult.Failure(AuthError.ServerError), authenticate())

        api.login = { _, _ -> throw SocketTimeoutException("timeout") }
        assertEquals(AuthenticateResult.Failure(AuthError.Timeout), authenticate())

        api.login = { _, _ -> throw UnknownHostException("offline") }
        assertEquals(AuthenticateResult.Failure(AuthError.Unreachable), authenticate())

        api.login = { _, _ -> throw SSLPeerUnverifiedException("untrusted certificate") }
        assertEquals(AuthenticateResult.Failure(AuthError.TlsCertificate), authenticate())

        api.login = { _, _ -> throw SerializationException("bad body") }
        assertEquals(AuthenticateResult.Failure(AuthError.InvalidResponse), authenticate())

        api.login = { _, _ -> LoginResponseDto() }
        assertEquals(AuthenticateResult.Failure(AuthError.InvalidResponse), authenticate())
    }

    @Test
    fun authenticate_success_mapsResponseFieldsAndSendsExactRequestFields() = runBlocking {
        var capturedRequest: LoginRequestDto? = null
        api.login = { _, request ->
            capturedRequest = request
            LoginResponseDto(
                accessToken = "token-1",
                serverId = "server-1",
                sessionId = "session-1",
                user = UserDto(id = "user-1", name = "Alice"),
            )
        }

        val result = repository.authenticate("http://192.168.1.10:8096/", "alice", "secret")

        assertEquals(
            AuthenticateResult.Success(
                AuthenticatedUser(
                    accessToken = "token-1",
                    serverId = "server-1",
                    sessionId = "session-1",
                    userId = "user-1",
                    userName = "Alice",
                ),
            ),
            result,
        )
        assertEquals(LoginRequestDto(username = "alice", password = "secret"), capturedRequest)
    }

    @Test
    fun verifySession_distinguishes401FromOtherFailures() = runBlocking {
        api.userInfo = { UserDto(id = it, name = "Alice") }
        assertEquals(SessionVerificationResult.Valid, repository.verifySession("user-1"))

        api.userInfo = { throw httpException(401) }
        assertEquals(SessionVerificationResult.Unauthorized, repository.verifySession("user-1"))

        api.userInfo = { throw httpException(403) }
        assertEquals(SessionVerificationResult.Failure(AuthError.ServerError), repository.verifySession("user-1"))

        api.userInfo = { throw SocketTimeoutException("timeout") }
        assertEquals(SessionVerificationResult.Failure(AuthError.Timeout), repository.verifySession("user-1"))

        api.userInfo = { throw UnknownHostException("offline") }
        assertEquals(SessionVerificationResult.Failure(AuthError.Unreachable), repository.verifySession("user-1"))

        api.userInfo = { throw SerializationException("bad body") }
        assertEquals(SessionVerificationResult.Failure(AuthError.InvalidResponse), repository.verifySession("user-1"))
    }

    private suspend fun assertProbeFailure(error: AuthError) {
        val before = cache.size
        val result = repository.probeServer("192.168.1.10:8096")
        assertEquals(ServerProbeResult.Failure(error), result)
        assertEquals(before, cache.size)
        assertNull(cache.get("server:public:http://192.168.1.10:8096"))
    }

    private suspend fun authenticate(): AuthenticateResult =
        repository.authenticate("http://192.168.1.10:8096", "alice", "wrong")

    private fun httpException(code: Int): HttpException = HttpException(
        Response.error<Any>(code, "error".toResponseBody("text/plain".toMediaType())),
    )

    private class FakeEmbyApi : EmbyApi {
        var publicInfo: suspend () -> PublicSystemInfoDto = { error("publicInfo not configured") }
        var publicUsers: suspend (String) -> List<PublicUserDto> = { error("publicUsers not configured") }
        var login: suspend (String, LoginRequestDto) -> LoginResponseDto = { _, _ ->
            error("login not configured")
        }
        var userInfo: suspend (String) -> UserDto = { error("userInfo not configured") }
        var logoutResponse: suspend () -> Response<Unit> = { Response.success(Unit) }

        override suspend fun getPublicSystemInfo(url: String): PublicSystemInfoDto = publicInfo()

        override suspend fun getPublicUsers(url: String): List<PublicUserDto> = publicUsers(url)

        override suspend fun authenticateByName(
            url: String,
            request: LoginRequestDto,
        ): LoginResponseDto = login(url, request)

        override suspend fun getUserInfo(userId: String): UserDto = userInfo(userId)

        override suspend fun logout(): Response<Unit> = logoutResponse()

        override suspend fun getSystemInfo(): SystemInfoDto = SystemInfoDto()

        override suspend fun pingServer(): Response<okhttp3.ResponseBody> =
            Response.success(200, "PONG".toResponseBody("text/plain".toMediaType()))

        override suspend fun getPlayedItems(
            userId: String,
            filters: String,
            includeItemTypes: String,
            recursive: Boolean,
            sortBy: String,
            sortOrder: String,
            startIndex: Int,
            limit: Int,
            fields: String,
        ): ItemsResultDto = error("getPlayedItems not configured")

        override suspend fun getLibraryViews(userId: String): ItemsResultDto =
            error("getLibraryViews not configured")

        override suspend fun getResumeItems(
            userId: String,
            recursive: Boolean,
            fields: String,
            imageTypeLimit: Int,
            enableImageTypes: String,
            mediaTypes: String,
            limit: Int,
        ): ItemsResultDto = error("getResumeItems not configured")

        override suspend fun getNextUp(
            userId: String,
            limit: Int,
            fields: String,
            imageTypeLimit: Int,
            enableImageTypes: String,
        ): ItemsResultDto = error("getNextUp not configured")

        override suspend fun getLatestItems(
            userId: String,
            parentId: String,
            sortBy: String,
            sortOrder: String,
            recursive: Boolean,
            includeItemTypes: String,
            limit: Int,
            fields: String,
            imageTypeLimit: Int,
            enableImageTypes: String,
        ): ItemsResultDto = error("getLatestItems not configured")

        override suspend fun getItemDetail(userId: String, itemId: String, fields: String): MediaItemDto =
            error("getItemDetail not configured")

        override suspend fun getThumbnailSet(
            itemId: String,
            width: Int,
            mediaSourceId: String?,
        ): com.neko.tv.core.network.ThumbnailSetDto = com.neko.tv.core.network.ThumbnailSetDto()

        override suspend fun getSeasons(seriesId: String, userId: String): ItemsResultDto =
            error("getSeasons not configured")

        override suspend fun getEpisodes(
            seriesId: String,
            userId: String,
            seasonId: String,
            fields: String,
        ): ItemsResultDto = error("getEpisodes not configured")

        override suspend fun getLibraryItems(
            userId: String,
            parentId: String,
            recursive: Boolean,
            includeItemTypes: String,
            sortBy: String,
            sortOrder: String,
            startIndex: Int,
            limit: Int,
            genres: String?,
            fields: String,
            imageTypeLimit: Int,
            enableImageTypes: String,
        ): ItemsResultDto = error("getLibraryItems not configured")

        override suspend fun getLibraryFilters(
            userId: String,
            parentId: String,
            includeItemTypes: String,
        ): QueryFiltersDto = error("getLibraryFilters not configured")

        override suspend fun getHistoryItems(
            userId: String,
            recursive: Boolean,
            includeItemTypes: String,
            filters: String,
            sortBy: String,
            sortOrder: String,
            startIndex: Int,
            limit: Int,
            fields: String,
            imageTypeLimit: Int,
            enableImageTypes: String,
            enableUserData: Boolean,
        ): ItemsResultDto = error("getHistoryItems not configured")

        override suspend fun getFavoriteItems(
            userId: String,
            recursive: Boolean,
            includeItemTypes: String,
            filters: String,
            sortBy: String,
            sortOrder: String,
            startIndex: Int,
            limit: Int,
            fields: String,
            imageTypeLimit: Int,
            enableImageTypes: String,
            enableUserData: Boolean,
        ): ItemsResultDto = error("getFavoriteItems not configured")

        override suspend fun searchItems(
            userId: String,
            searchTerm: String,
            recursive: Boolean,
            includeItemTypes: String,
            startIndex: Int,
            limit: Int,
            fields: String,
        ): ItemsResultDto = error("searchItems not configured")

        override suspend fun getItemsByProviderId(
            userId: String,
            providerId: String,
            recursive: Boolean,
            includeItemTypes: String,
            limit: Int,
            fields: String,
        ): ItemsResultDto = error("getItemsByProviderId not configured")

        override suspend fun markPlayed(userId: String, itemId: String): Response<Unit> =
            error("markPlayed not configured")

        override suspend fun markUnplayed(userId: String, itemId: String): Response<Unit> =
            error("markUnplayed not configured")

        override suspend fun markFavorite(userId: String, itemId: String): Response<Unit> =
            error("markFavorite not configured")

        override suspend fun unmarkFavorite(userId: String, itemId: String): Response<Unit> =
            error("unmarkFavorite not configured")

        override suspend fun getPlaybackInfo(
            itemId: String,
            userId: String,
            request: PlaybackInfoRequestDto,
        ): PlaybackInfoResponseDto = error("getPlaybackInfo not configured")

        override suspend fun reportPlaying(request: PlayingSessionRequestDto): Response<Unit> =
            error("reportPlaying not configured")

        override suspend fun reportProgress(request: PlayingSessionRequestDto): Response<Unit> =
            error("reportProgress not configured")

        override suspend fun reportStopped(request: PlayingStoppedRequestDto): Response<Unit> =
            error("reportStopped not configured")

        override suspend fun getSeriesEpisodes(
            seriesId: String,
            userId: String,
            fields: String,
        ): ItemsResultDto = error("getSeriesEpisodes not configured")
    }
}
