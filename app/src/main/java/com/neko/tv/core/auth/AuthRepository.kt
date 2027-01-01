package com.neko.tv.core.auth

import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.LoginRequestDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.PublicSystemInfoDto
import com.neko.tv.core.network.PublicUserDto
import com.neko.tv.core.network.cache.EmbyCacheTtls
import com.neko.tv.core.network.cache.TtlCache
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerializationException
import retrofit2.HttpException

/**
 * Network-backed authentication operations. All requests go through the shared singleton
 * OkHttp/Retrofit stack; this class never retries POST login requests and never logs secrets.
 */
@Singleton
class AuthRepository @Inject constructor(
    private val api: EmbyApi,
    private val cache: TtlCache<String, Any>,
    private val limiter: NetworkRequestLimiter,
) {

    /**
     * Probes `/System/Info/Public`. Successful results are cached in memory for 120 seconds,
     * keyed by the normalized server URL; failures are never cached.
     */
    suspend fun probeServer(serverUrl: String): ServerProbeResult {
        val normalized = ServerUrlNormalizer.normalizeOrNull(serverUrl)
            ?: return ServerProbeResult.Failure(AuthError.InvalidServerUrl)
        val key = publicSystemInfoCacheKey(normalized)
        (cache.get(key) as? PublicSystemInfoDto)?.let { cached ->
            return ServerProbeResult.Success(cached.toServerInfo(normalized))
        }

        return try {
            val endpoint = ServerUrlNormalizer.endpoint(normalized, "System/Info/Public")
            val dto = limiter.withPermit { api.getPublicSystemInfo(endpoint) }
            if (
                dto.id.isBlank() ||
                dto.serverName.isBlank() ||
                dto.version.isBlank()
            ) {
                ServerProbeResult.Failure(AuthError.NotEmbyServer)
            } else {
                cache.put(key, dto, EmbyCacheTtls.SYSTEM_INFO_MILLIS)
                ServerProbeResult.Success(dto.toServerInfo(normalized))
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            ServerProbeResult.Failure(mapProbeError(throwable))
        }
    }

    /** Sends exactly one username/password POST; never retries on failure. */
    suspend fun authenticate(
        serverUrl: String,
        username: String,
        password: String,
    ): AuthenticateResult {
        val normalized = ServerUrlNormalizer.normalizeOrNull(serverUrl)
            ?: return AuthenticateResult.Failure(AuthError.InvalidServerUrl)

        return try {
            val endpoint = ServerUrlNormalizer.endpoint(normalized, "Users/AuthenticateByName")
            val response = limiter.withPermit {
                api.authenticateByName(
                    url = endpoint,
                    request = LoginRequestDto(username = username, password = password),
                )
            }
            if (
                response.accessToken.isBlank() ||
                response.user.id.isBlank() ||
                response.user.name.isBlank()
            ) {
                AuthenticateResult.Failure(AuthError.InvalidResponse)
            } else {
                AuthenticateResult.Success(
                    AuthenticatedUser(
                        accessToken = response.accessToken,
                        serverId = response.serverId,
                        sessionId = response.sessionId,
                        userId = response.user.id,
                        userName = response.user.name,
                    ),
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            AuthenticateResult.Failure(mapLoginError(throwable))
        }
    }

    /** Verifies a persisted token with a single `GET /Users/{userId}` request. */
    suspend fun verifySession(userId: String): SessionVerificationResult {
        return try {
            limiter.withPermit { api.getUserInfo(userId) }
            SessionVerificationResult.Valid
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (http: HttpException) {
            if (http.code() == 401) {
                SessionVerificationResult.Unauthorized
            } else {
                SessionVerificationResult.Failure(AuthError.ServerError)
            }
        } catch (throwable: Throwable) {
            // A timeout/cancellation can surface as IOException("Canceled") from OkHttp; never
            // misreport a caller timeout as a network failure.
            currentCoroutineContext().ensureActive()
            SessionVerificationResult.Failure(mapVerificationError(throwable))
        }
    }

    /** Best-effort logout. Errors are swallowed because local cleanup must always continue. */
    suspend fun logout() {
        try {
            limiter.withPermit { api.logout() }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            // Local session and cache cleanup is handled by SessionManager regardless.
        }
    }

    /**
     * Fetches the pre-login public user list (`GET /Users/Public`). Results are cached in memory
     * for 60 seconds keyed by the normalized server URL; failures are never cached. Callers that
     * need a forced refresh pass [bypassCache] = true (manual retry only).
     */
    suspend fun getPublicUsers(
        serverUrl: String,
        bypassCache: Boolean = false,
    ): PublicUsersResult {
        val normalized = ServerUrlNormalizer.normalizeOrNull(serverUrl)
            ?: return PublicUsersResult.Failure(AuthError.InvalidServerUrl)
        val key = publicUsersCacheKey(normalized)
        if (!bypassCache) {
            (cache.get(key) as? List<*>)?.filterIsInstance<PublicUserDto>()?.let { cached ->
                return PublicUsersResult.Success(cached)
            }
        }

        return try {
            val endpoint = ServerUrlNormalizer.endpoint(normalized, "Users/Public")
            val users = limiter.withPermit { api.getPublicUsers(endpoint) }
                .filter { it.id.isNotBlank() && it.name.isNotBlank() }
            cache.put(key, users, PUBLIC_USERS_TTL_MILLIS)
            PublicUsersResult.Success(users)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            PublicUsersResult.Failure(mapProbeError(throwable))
        }
    }

    private fun PublicSystemInfoDto.toServerInfo(normalizedUrl: String) = ServerInfo(
        serverUrl = normalizedUrl,
        serverName = serverName,
        version = version,
        serverId = id,
    )

    private fun mapProbeError(throwable: Throwable): AuthError = when (throwable) {
        is HttpException -> when (throwable.code()) {
            // NotEmbyServer is reserved for 404 / non-JSON / missing public info fields.
            // A public endpoint rejecting with 401/403 is a server-side HTTP error.
            401, 403, in 500..599 -> AuthError.ServerError
            else -> AuthError.NotEmbyServer
        }
        is SerializationException -> AuthError.NotEmbyServer
        else -> mapTransportError(throwable, malformedResponse = AuthError.NotEmbyServer)
    }

    private fun mapLoginError(throwable: Throwable): AuthError = when (throwable) {
        is HttpException -> when (throwable.code()) {
            400, 401, 403 -> AuthError.InvalidCredentials
            404 -> AuthError.NotEmbyServer
            in 500..599 -> AuthError.ServerError
            else -> AuthError.ServerError
        }
        is SerializationException -> AuthError.InvalidResponse
        else -> mapTransportError(throwable, malformedResponse = AuthError.InvalidResponse)
    }

    private fun mapVerificationError(throwable: Throwable): AuthError = when (throwable) {
        is HttpException -> AuthError.ServerError
        is SerializationException -> AuthError.InvalidResponse
        else -> mapTransportError(throwable, malformedResponse = AuthError.InvalidResponse)
    }

    private fun mapTransportError(throwable: Throwable, malformedResponse: AuthError): AuthError =
        when (throwable) {
            is SocketTimeoutException -> AuthError.Timeout
            is InterruptedIOException -> {
                if (throwable.message?.contains("timeout", ignoreCase = true) == true) {
                    AuthError.Timeout
                } else {
                    AuthError.Unreachable
                }
            }
            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException,
            is SSLException,
            -> AuthError.Unreachable
            is IOException -> AuthError.Unreachable
            is IllegalArgumentException -> malformedResponse
            else -> AuthError.Unknown
        }

    companion object {
        fun publicSystemInfoCacheKey(normalizedServerUrl: String): String =
            "server:public:$normalizedServerUrl"

        fun publicUsersCacheKey(normalizedServerUrl: String): String =
            "login:publicUsers:$normalizedServerUrl"

        /** Per the login-flow contract the public user list is cached for 60 seconds. */
        const val PUBLIC_USERS_TTL_MILLIS: Long = 60_000L
    }
}

/** Result of the pre-login `GET /Users/Public` call. */
sealed interface PublicUsersResult {
    data class Success(val users: List<PublicUserDto>) : PublicUsersResult
    data class Failure(val error: AuthError) : PublicUsersResult
}
