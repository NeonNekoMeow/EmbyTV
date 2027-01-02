package com.neko.tv.core.trakt

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.network.NetworkModule
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

/** OAuth endpoints hosted on auth.trakt.tv (device code, token poll/refresh, revoke). */
interface TraktAuthApi {
    @POST("oauth/device/code")
    suspend fun requestDeviceCode(@Body body: TraktDeviceCodeRequest): Response<TraktDeviceCodeResponseDto>

    @POST("oauth/device/token")
    suspend fun pollDeviceToken(@Body body: TraktDeviceTokenRequest): Response<TraktTokenResponseDto>

    @POST("oauth/token")
    suspend fun refreshToken(@Body body: TraktRefreshTokenRequest): Response<TraktTokenResponseDto>

    @POST("oauth/revoke")
    suspend fun revoke(@Body body: TraktRevokeRequest): Response<ResponseBody>
}

/** Scrobble endpoints hosted on api.trakt.tv. */
interface TraktApi {
    @POST("scrobble/start")
    suspend fun scrobbleStart(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Body body: TraktScrobbleRequestDto,
    ): Response<ResponseBody>

    @POST("scrobble/pause")
    suspend fun scrobblePause(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Body body: TraktScrobbleRequestDto,
    ): Response<ResponseBody>

    @POST("scrobble/stop")
    suspend fun scrobbleStop(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Body body: TraktScrobbleRequestDto,
    ): Response<ResponseBody>
}

/** Trakt account + scrobble boundary; production impl is [TraktRepository]. */
interface TraktDataSource {
    fun credentials(): TraktClientCredentials
    suspend fun storedSession(): TraktStoredSession?
    suspend fun isConnected(): Boolean
    suspend fun requestDeviceCode(): TraktDeviceCodeResult
    suspend fun pollDeviceToken(deviceCode: String): TraktTokenPollResult
    suspend fun refreshAccessToken(force: Boolean): TraktTokenResult
    suspend fun disconnect(revoke: Boolean = true)
    suspend fun scrobble(
        action: TraktScrobbleAction,
        media: TraktMedia,
        progress: Double,
    ): TraktScrobbleResult
    val scrobbleEnabled: Flow<Boolean>
    suspend fun setScrobbleEnabled(enabled: Boolean)
}

/** No-op default for ViewModel tests and previews; issues zero network calls. */
object NoOpTraktDataSource : TraktDataSource {
    override fun credentials(): TraktClientCredentials = TraktClientCredentials("", "")
    override suspend fun storedSession(): TraktStoredSession? = null
    override suspend fun isConnected(): Boolean = false
    override suspend fun requestDeviceCode(): TraktDeviceCodeResult = TraktDeviceCodeResult.NotConfigured
    override suspend fun pollDeviceToken(deviceCode: String): TraktTokenPollResult = TraktTokenPollResult.NotConfigured
    override suspend fun refreshAccessToken(force: Boolean): TraktTokenResult = TraktTokenResult.NotConnected
    override suspend fun disconnect(revoke: Boolean) = Unit
    override suspend fun scrobble(
        action: TraktScrobbleAction,
        media: TraktMedia,
        progress: Double,
    ): TraktScrobbleResult = TraktScrobbleResult.SKIPPED
    override val scrobbleEnabled: Flow<Boolean> = flowOf(true)
    override suspend fun setScrobbleEnabled(enabled: Boolean) = Unit
}

/**
 * Trakt OAuth + scrobble repository.
 *
 * - All requests use a dedicated external OkHttp/Retrofit stack with sanitized logging and the
 *   shared [ExternalRequestLimiter] (Semaphore(2)), never the Emby client.
 * - Access tokens are refreshed proactively before expiry and once after a 401 scrobble; refresh
 *   tokens are single-use, so the new pair is persisted atomically inside a mutex before reuse.
 * - Device-code polling is driven by the caller one request per interval; no unbounded retry loop
 *   lives here.
 * - Tokens, device codes and request bodies are never logged.
 */
@Singleton
class TraktRepository @Inject constructor(
    private val authApi: TraktAuthApi,
    private val api: TraktApi,
    private val tokenStore: TraktTokenStore,
    private val credentialsProvider: TraktCredentialsProvider,
    private val limiter: ExternalRequestLimiter,
    private val wallClock: WallClock,
) : TraktDataSource {

    private val refreshMutex = Mutex()

    override fun credentials(): TraktClientCredentials = credentialsProvider.credentials()

    override suspend fun storedSession(): TraktStoredSession? = tokenStore.read()

    override suspend fun isConnected(): Boolean {
        val session = tokenStore.read() ?: return false
        return session.accessToken.isNotBlank() || session.refreshToken.isNotBlank()
    }

    override suspend fun requestDeviceCode(): TraktDeviceCodeResult {
        val creds = credentials()
        if (!creds.isConfigured) return TraktDeviceCodeResult.NotConfigured
        return try {
            val response = limiter.withPermit {
                authApi.requestDeviceCode(TraktDeviceCodeRequest(creds.clientId))
            }
            val body = response.body()
            if (!response.isSuccessful || body == null || body.deviceCode.isBlank() || body.userCode.isBlank()) {
                DiagnosticLog.w(TAG, "Device code request failed status=${response.code()}")
                TraktDeviceCodeResult.NetworkError
            } else {
                TraktDeviceCodeResult.Success(
                    TraktDeviceCode(
                        deviceCode = body.deviceCode,
                        userCode = body.userCode,
                        verificationUrl = body.verificationUrl.trim()
                            .ifBlank { DEFAULT_VERIFICATION_URL },
                        expiresInSeconds = body.expiresIn.coerceAtLeast(60),
                        intervalSeconds = body.interval.coerceIn(1, 60),
                    ),
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            DiagnosticLog.w(TAG, "Device code network error: ${error.javaClass.simpleName}")
            TraktDeviceCodeResult.NetworkError
        }
    }

    override suspend fun pollDeviceToken(deviceCode: String): TraktTokenPollResult {
        val creds = credentials()
        if (!creds.isConfigured) return TraktTokenPollResult.NotConfigured
        val response = try {
            limiter.withPermit {
                authApi.pollDeviceToken(
                    TraktDeviceTokenRequest(
                        code = deviceCode,
                        clientId = creds.clientId,
                        clientSecret = creds.clientSecret.ifBlank { null },
                    ),
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            DiagnosticLog.w(TAG, "Device token poll network error: ${error.javaClass.simpleName}")
            return TraktTokenPollResult.NetworkError
        }
        val body = response.body()
        if (response.isSuccessful && body != null) {
            val session = buildSession(
                dto = body,
                nowMs = wallClock.nowMillis(),
                fallbackRefreshToken = "",
            ) ?: return TraktTokenPollResult.Invalid
            tokenStore.write(session)
            DiagnosticLog.i(TAG, "Device authorization completed")
            return TraktTokenPollResult.Success(session)
        }
        return when (response.code()) {
            400 -> TraktTokenPollResult.Pending
            404 -> TraktTokenPollResult.Invalid
            409 -> TraktTokenPollResult.Invalid
            410 -> TraktTokenPollResult.Expired
            418 -> TraktTokenPollResult.Denied
            429 -> TraktTokenPollResult.SlowDown
            else -> TraktTokenPollResult.NetworkError
        }
    }

    override suspend fun refreshAccessToken(force: Boolean): TraktTokenResult {
        val creds = credentials()
        if (!creds.isConfigured) return TraktTokenResult.NotConfigured
        return refreshMutex.withLock {
            val stored = tokenStore.read() ?: return@withLock TraktTokenResult.NotConnected
            val now = wallClock.nowMillis()
            val fresh = stored.accessToken.isNotBlank() &&
                stored.expiresAtEpochMs - REFRESH_BUFFER_MILLIS > now
            if (!force && fresh) return@withLock TraktTokenResult.Success(stored.accessToken)
            if (stored.refreshToken.isBlank()) {
                tokenStore.clear()
                return@withLock TraktTokenResult.NotConnected
            }
            val response = try {
                limiter.withPermit {
                    authApi.refreshToken(
                        TraktRefreshTokenRequest(
                            refreshToken = stored.refreshToken,
                            clientId = creds.clientId,
                            clientSecret = creds.clientSecret.ifBlank { null },
                            redirectUri = REFRESH_REDIRECT_URI,
                            grantType = REFRESH_GRANT_TYPE,
                        ),
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(TAG, "Token refresh network error: ${error.javaClass.simpleName}")
                if (!force && stored.accessToken.isNotBlank() && stored.expiresAtEpochMs > now) {
                    return@withLock TraktTokenResult.Success(stored.accessToken)
                }
                return@withLock TraktTokenResult.NetworkError
            }
            val body = response.body()
            if (response.isSuccessful && body != null) {
                val updated = buildSession(
                    dto = body,
                    nowMs = now,
                    fallbackRefreshToken = stored.refreshToken,
                )
                if (updated != null) {
                    tokenStore.write(updated)
                    DiagnosticLog.i(TAG, "Access token refreshed")
                    return@withLock TraktTokenResult.Success(updated.accessToken)
                }
                return@withLock TraktTokenResult.NetworkError
            }
            val code = response.code()
            if (code == 400 || code == 401 || code == 403) {
                DiagnosticLog.w(TAG, "Refresh rejected status=$code; clearing Trakt session")
                tokenStore.clear()
                return@withLock TraktTokenResult.NotConnected
            }
            DiagnosticLog.w(TAG, "Token refresh failed status=$code")
            if (!force && stored.accessToken.isNotBlank() && stored.expiresAtEpochMs > now) {
                return@withLock TraktTokenResult.Success(stored.accessToken)
            }
            TraktTokenResult.NetworkError
        }
    }

    override suspend fun disconnect(revoke: Boolean) {
        val stored = tokenStore.read()
        val creds = credentials()
        if (revoke && stored != null && stored.accessToken.isNotBlank() && creds.isConfigured) {
            try {
                limiter.withPermit {
                    authApi.revoke(
                        TraktRevokeRequest(
                            token = stored.accessToken,
                            clientId = creds.clientId,
                            clientSecret = creds.clientSecret.ifBlank { null },
                        ),
                    )
                }
            } catch (cancellation: CancellationException) {
                tokenStore.clear()
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(TAG, "Token revoke failed: ${error.javaClass.simpleName}")
            }
        }
        tokenStore.clear()
        DiagnosticLog.i(TAG, "Trakt session cleared locally")
    }

    override suspend fun scrobble(
        action: TraktScrobbleAction,
        media: TraktMedia,
        progress: Double,
    ): TraktScrobbleResult {
        val enabled = try {
            tokenStore.scrobbleEnabled.first()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            true
        }
        if (!enabled) return TraktScrobbleResult.SKIPPED
        val creds = credentials()
        if (!creds.isConfigured) return TraktScrobbleResult.SKIPPED
        val token = when (val refreshed = refreshAccessToken(force = false)) {
            is TraktTokenResult.Success -> refreshed.accessToken
            TraktTokenResult.NotConnected, TraktTokenResult.NotConfigured -> return TraktScrobbleResult.SKIPPED
            TraktTokenResult.NetworkError -> return TraktScrobbleResult.FAILED
        }
        val request = buildScrobbleRequest(media, progress)
        val first = callScrobble(action, token, creds.clientId, request)
            ?: return TraktScrobbleResult.FAILED
        if (first.code() == 401) {
            val refreshed = refreshAccessToken(force = true)
            val newToken = (refreshed as? TraktTokenResult.Success)?.accessToken
                ?: return TraktScrobbleResult.FAILED
            val retry = callScrobble(action, newToken, creds.clientId, request)
                ?: return TraktScrobbleResult.FAILED
            return if (retry.isSuccessful) TraktScrobbleResult.SUCCESS else TraktScrobbleResult.FAILED
        }
        return if (first.isSuccessful) TraktScrobbleResult.SUCCESS else TraktScrobbleResult.FAILED
    }

    override val scrobbleEnabled: Flow<Boolean> get() = tokenStore.scrobbleEnabled

    override suspend fun setScrobbleEnabled(enabled: Boolean) = tokenStore.setScrobbleEnabled(enabled)

    private suspend fun callScrobble(
        action: TraktScrobbleAction,
        accessToken: String,
        apiKey: String,
        body: TraktScrobbleRequestDto,
    ): Response<ResponseBody>? {
        val authorization = "Bearer $accessToken"
        return try {
            limiter.withPermit {
                when (action) {
                    TraktScrobbleAction.START -> api.scrobbleStart(authorization, apiKey, API_VERSION, body)
                    TraktScrobbleAction.PAUSE -> api.scrobblePause(authorization, apiKey, API_VERSION, body)
                    TraktScrobbleAction.STOP -> api.scrobbleStop(authorization, apiKey, API_VERSION, body)
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            DiagnosticLog.w(TAG, "Scrobble network error: ${error.javaClass.simpleName}")
            null
        }
    }

    private fun buildScrobbleRequest(media: TraktMedia, progress: Double): TraktScrobbleRequestDto {
        val clamped = progress.coerceIn(0.0, 100.0)
        return when (media) {
            is TraktMedia.Movie -> TraktScrobbleRequestDto(
                progress = clamped,
                movie = TraktMovieBodyDto(media.ids.toDto()),
            )
            is TraktMedia.Episode -> TraktScrobbleRequestDto(
                progress = clamped,
                episode = TraktEpisodeBodyDto(media.ids.toDto()),
            )
        }
    }

    private fun buildSession(
        dto: TraktTokenResponseDto,
        nowMs: Long,
        fallbackRefreshToken: String,
    ): TraktStoredSession? {
        val accessToken = dto.accessToken.trim()
        if (accessToken.isBlank()) return null
        val createdSec = dto.createdAt.takeIf { it > 0L } ?: (nowMs / 1_000L)
        val createdMs = createdSec * 1_000L
        val expiresMs = if (dto.expiresIn > 0L) {
            createdMs + dto.expiresIn * 1_000L
        } else {
            nowMs
        }
        val refreshToken = dto.refreshToken.trim().ifBlank { fallbackRefreshToken }
        return TraktStoredSession(
            accessToken = accessToken,
            refreshToken = refreshToken,
            createdAtEpochMs = createdMs,
            expiresAtEpochMs = expiresMs,
        )
    }

    companion object {
        const val DEFAULT_VERIFICATION_URL: String = "https://auth.trakt.tv/activate"
        const val API_VERSION: String = "2"
        const val REFRESH_REDIRECT_URI: String = "urn:ietf:wg:oauth:2.0:oob"
        const val REFRESH_GRANT_TYPE: String = "refresh_token"
        const val REFRESH_BUFFER_MILLIS: Long = 10 * 60 * 1_000L
        private const val TAG: String = "Trakt"
    }
}

@Module
@InstallIn(SingletonComponent::class)
object TraktModule {

    // encodeDefaults = false keeps null movie/episode fields and default ids out of the payload.
    private val traktJson = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = false
    }

    private fun buildAuthClient(): okhttp3.OkHttpClient = NetworkModule.buildExternalHttpClient(
        connectSeconds = NetworkModule.EXTERNAL_CONNECT_TIMEOUT_SECONDS,
        readSeconds = NetworkModule.EXTERNAL_READ_TIMEOUT_SECONDS,
        writeSeconds = NetworkModule.EXTERNAL_WRITE_TIMEOUT_SECONDS,
        tag = "TraktNetwork",
    )

    @Provides
    @Singleton
    fun provideTraktAuthApi(): TraktAuthApi = Retrofit.Builder()
        .baseUrl("https://auth.trakt.tv/")
        .client(buildAuthClient())
        .addConverterFactory(traktJson.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(TraktAuthApi::class.java)

    @Provides
    @Singleton
    fun provideTraktApi(): TraktApi = Retrofit.Builder()
        .baseUrl("https://api.trakt.tv/")
        .client(buildAuthClient())
        .addConverterFactory(traktJson.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(TraktApi::class.java)

    @Provides
    @Singleton
    fun provideTraktScrobbleSink(repository: TraktDataSource): TraktScrobbleSink =
        TraktScrobbler(repository, CoroutineScope(SupervisorJob() + Dispatchers.IO))
}

@Module
@InstallIn(SingletonComponent::class)
abstract class TraktBindModule {
    @Binds
    @Singleton
    abstract fun bindTraktDataSource(impl: TraktRepository): TraktDataSource
}
