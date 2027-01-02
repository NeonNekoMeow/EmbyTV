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
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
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
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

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

    @GET("users/settings")
    suspend fun getUserSettings(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
    ): Response<TraktUserSettingsDto>

    @GET("users/me/stats")
    suspend fun getUserStats(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
    ): Response<TraktStatsDto>

    @GET("sync/watchlist/movies")
    suspend fun getWatchlistMovies(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Query("extended") extended: String = "full",
    ): Response<List<TraktListEntryDto>>

    @GET("sync/watchlist/shows")
    suspend fun getWatchlistShows(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Query("extended") extended: String = "full",
    ): Response<List<TraktListEntryDto>>

    @POST("sync/watchlist")
    suspend fun addToWatchlist(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Body body: TraktSyncWriteRequest,
    ): Response<ResponseBody>

    @POST("sync/watchlist/remove")
    suspend fun removeFromWatchlist(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Body body: TraktSyncWriteRequest,
    ): Response<ResponseBody>

    @GET("sync/watched/movies")
    suspend fun getWatchedMovies(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
    ): Response<List<TraktWatchedMovieDto>>

    @GET("sync/watched/shows")
    suspend fun getWatchedShows(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Query("extended") extended: String = "progress",
    ): Response<List<TraktWatchedShowDto>>

    @POST("sync/history")
    suspend fun addHistory(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Body body: TraktSyncWriteRequest,
    ): Response<ResponseBody>

    @POST("sync/history/remove")
    suspend fun removeHistory(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Body body: TraktSyncWriteRequest,
    ): Response<ResponseBody>

    @GET("sync/ratings/movies")
    suspend fun getRatingsMovies(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
    ): Response<List<TraktRatingItemDto>>

    @GET("sync/ratings/shows")
    suspend fun getRatingsShows(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
    ): Response<List<TraktRatingItemDto>>

    @GET("sync/ratings/episodes")
    suspend fun getRatingsEpisodes(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
    ): Response<List<TraktRatingItemDto>>

    @POST("sync/ratings")
    suspend fun addRatings(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Body body: TraktSyncWriteRequest,
    ): Response<ResponseBody>

    @POST("sync/ratings/remove")
    suspend fun removeRatings(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Body body: TraktSyncWriteRequest,
    ): Response<ResponseBody>

    @GET("sync/collection/movies")
    suspend fun getCollectionMovies(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
    ): Response<List<TraktWatchedMovieDto>>

    @GET("sync/collection/shows")
    suspend fun getCollectionShows(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
    ): Response<List<TraktWatchedShowDto>>

    @POST("sync/collection")
    suspend fun addCollection(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Body body: TraktSyncWriteRequest,
    ): Response<ResponseBody>

    @POST("sync/collection/remove")
    suspend fun removeCollection(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Body body: TraktSyncWriteRequest,
    ): Response<ResponseBody>

    @GET("sync/playback")
    suspend fun getPlayback(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
    ): Response<List<TraktPlaybackItemDto>>

    @GET("users/me/lists")
    suspend fun getLists(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
    ): Response<List<TraktListSummaryDto>>

    @GET("users/me/lists/{listSlug}/items/{itemType}")
    suspend fun getListItems(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Path("listSlug") listSlug: String,
        @Path("itemType") itemType: String,
        @Query("extended") extended: String = "full",
    ): Response<List<TraktListEntryDto>>

    @GET("calendars/my/shows")
    suspend fun getCalendarShows(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Query("start_date") startDate: String,
        @Query("days") days: Int = 14,
        @Query("extended") extended: String = "full",
    ): Response<List<TraktCalendarItemDto>>

    @GET("movies/trending")
    suspend fun getTrendingMovies(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Query("limit") limit: Int = 20,
        @Query("extended") extended: String = "full",
    ): Response<List<TraktTrendingItemDto>>

    @GET("shows/trending")
    suspend fun getTrendingShows(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Query("limit") limit: Int = 20,
        @Query("extended") extended: String = "full",
    ): Response<List<TraktTrendingItemDto>>

    @GET("recommendations/movies")
    suspend fun getRecommendedMovies(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Query("limit") limit: Int = 10,
        @Query("extended") extended: String = "full",
        @Query("ignore_collected") ignoreCollected: Boolean = true,
        @Query("ignore_watched") ignoreWatched: Boolean = true,
    ): Response<List<TraktMediaItemDto>>

    @GET("recommendations/shows")
    suspend fun getRecommendedShows(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Query("limit") limit: Int = 10,
        @Query("extended") extended: String = "full",
        @Query("ignore_collected") ignoreCollected: Boolean = true,
        @Query("ignore_watched") ignoreWatched: Boolean = true,
    ): Response<List<TraktMediaItemDto>>

    @GET("movies/{id}/related")
    suspend fun getRelatedMovies(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Path("id") traktId: Long,
        @Query("limit") limit: Int = 12,
        @Query("extended") extended: String = "full",
    ): Response<List<TraktMediaItemDto>>

    @GET("shows/{id}/related")
    suspend fun getRelatedShows(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Path("id") traktId: Long,
        @Query("limit") limit: Int = 12,
        @Query("extended") extended: String = "full",
    ): Response<List<TraktMediaItemDto>>

    @GET("search/{idType}/{id}")
    suspend fun searchById(
        @Header("Authorization") authorization: String,
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Path("idType") idType: String,
        @Path("id") id: String,
        @Query("type") type: String,
        @Query("extended") extended: String = "full",
    ): Response<List<TraktSearchResultDto>>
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

    // Extended Trakt features; default no-ops keep existing test doubles source compatible.
    suspend fun fetchAccount(forceRefresh: Boolean = false): TraktAccount? = null
    suspend fun fetchStats(forceRefresh: Boolean = false): TraktStats? = null
    suspend fun fetchPlaybackEntries(forceRefresh: Boolean = false): List<TraktEntry>? = null
    suspend fun fetchWatchlistEntries(forceRefresh: Boolean = false): List<TraktEntry>? = null
    suspend fun fetchTrendingEntries(forceRefresh: Boolean = false): List<TraktEntry>? = null
    suspend fun fetchRecommendedEntries(forceRefresh: Boolean = false): List<TraktEntry>? = null
    suspend fun fetchCalendarEntries(forceRefresh: Boolean = false): List<TraktEntry>? = null
    suspend fun fetchLists(forceRefresh: Boolean = false): List<TraktListSummary>? = null
    suspend fun fetchListItems(listSlug: String, forceRefresh: Boolean = false): List<TraktEntry>? = null
    suspend fun fetchDetailData(target: TraktDetailTarget): TraktDetailData? = null
    suspend fun setWatchlist(target: TraktDetailTarget, enabled: Boolean): Boolean = false
    suspend fun setCollection(target: TraktDetailTarget, enabled: Boolean): Boolean = false
    suspend fun setWatched(target: TraktDetailTarget, watched: Boolean): Boolean = false
    suspend fun setRating(target: TraktDetailTarget, rating: Int?): Boolean = false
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
    override suspend fun fetchAccount(forceRefresh: Boolean): TraktAccount? = null
    override suspend fun fetchStats(forceRefresh: Boolean): TraktStats? = null
    override suspend fun fetchPlaybackEntries(forceRefresh: Boolean): List<TraktEntry>? = null
    override suspend fun fetchWatchlistEntries(forceRefresh: Boolean): List<TraktEntry>? = null
    override suspend fun fetchTrendingEntries(forceRefresh: Boolean): List<TraktEntry>? = null
    override suspend fun fetchRecommendedEntries(forceRefresh: Boolean): List<TraktEntry>? = null
    override suspend fun fetchCalendarEntries(forceRefresh: Boolean): List<TraktEntry>? = null
    override suspend fun fetchLists(forceRefresh: Boolean): List<TraktListSummary>? = null
    override suspend fun fetchListItems(listSlug: String, forceRefresh: Boolean): List<TraktEntry>? = null
}

/** Closes any unconsumed response/error body so pooled connections are released. */
internal fun Response<*>.closeTraktResponse() {
    val closeable = runCatching { body() }.getOrNull() as? java.io.Closeable
    runCatching { closeable?.close() }
    runCatching { errorBody()?.close() }
}

/**
 * Bounded LRU snapshot cache for read-only Trakt endpoints. Entries expire after [ttlMillis]
 * from write time; expired entries are pruned on every access/write and capacity evicts the
 * least-recently-used entry.
 */
internal class TraktSnapshotCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val ttlMillis: Long = TraktRepository.SNAPSHOT_TTL_MILLIS,
) {
    private data class Entry(val storedAtMs: Long, val value: Any)

    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    @Synchronized
    fun get(key: String, nowMs: Long): Any? {
        pruneExpiredLocked(nowMs)
        val entry = entries[key] ?: return null
        val age = nowMs - entry.storedAtMs
        if (age < 0 || age >= ttlMillis) {
            entries.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: String, value: Any, nowMs: Long) {
        pruneExpiredLocked(nowMs)
        entries.remove(key)
        entries[key] = Entry(nowMs, value)
        while (entries.size > maxEntries) {
            val iterator = entries.entries.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }

    @Synchronized
    fun remove(key: String) {
        entries.remove(key)
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun removeByPrefixes(vararg prefixes: String) {
        if (prefixes.isEmpty()) {
            entries.clear()
            return
        }
        entries.keys.removeIf { key -> prefixes.any { key.startsWith(it) } }
    }

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun keys(): List<String> = entries.keys.toList()

    private fun pruneExpiredLocked(nowMs: Long) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            val age = nowMs - entry.storedAtMs
            if (age < 0 || age >= ttlMillis) iterator.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 100
    }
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
            try {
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
            } finally {
                response.closeTraktResponse()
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
        try {
            val body = response.body()
            if (response.isSuccessful && body != null) {
                val session = buildSession(
                    dto = body,
                    nowMs = wallClock.nowMillis(),
                    fallbackRefreshToken = "",
                ) ?: return TraktTokenPollResult.Invalid
                tokenStore.write(session)
                clearSnapshots()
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
        } finally {
            response.closeTraktResponse()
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
            try {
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
                    clearSnapshots()
                    return@withLock TraktTokenResult.NotConnected
                }
                DiagnosticLog.w(TAG, "Token refresh failed status=$code")
                if (!force && stored.accessToken.isNotBlank() && stored.expiresAtEpochMs > now) {
                    return@withLock TraktTokenResult.Success(stored.accessToken)
                }
                TraktTokenResult.NetworkError
            } finally {
                response.closeTraktResponse()
            }
        }
    }

    override suspend fun disconnect(revoke: Boolean) {
        val stored = tokenStore.read()
        val creds = credentials()
        if (revoke && stored != null && stored.accessToken.isNotBlank() && creds.isConfigured) {
            try {
                val response = limiter.withPermit {
                    authApi.revoke(
                        TraktRevokeRequest(
                            token = stored.accessToken,
                            clientId = creds.clientId,
                            clientSecret = creds.clientSecret.ifBlank { null },
                        ),
                    )
                }
                response.closeTraktResponse()
            } catch (cancellation: CancellationException) {
                tokenStore.clear()
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(TAG, "Token revoke failed: ${error.javaClass.simpleName}")
            }
        }
        tokenStore.clear()
        clearSnapshots()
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
        val firstCode = callScrobble(action, token, creds.clientId, request)
            ?: return TraktScrobbleResult.FAILED
        if (firstCode == 401) {
            val refreshed = refreshAccessToken(force = true)
            val newToken = (refreshed as? TraktTokenResult.Success)?.accessToken
                ?: return TraktScrobbleResult.FAILED
            val retryCode = callScrobble(action, newToken, creds.clientId, request)
                ?: return TraktScrobbleResult.FAILED
            return if (retryCode in HTTP_SUCCESS_RANGE) {
                TraktScrobbleResult.SUCCESS
            } else {
                TraktScrobbleResult.FAILED
            }
        }
        return if (firstCode in HTTP_SUCCESS_RANGE) {
            TraktScrobbleResult.SUCCESS
        } else {
            TraktScrobbleResult.FAILED
        }
    }

    override val scrobbleEnabled: Flow<Boolean> get() = tokenStore.scrobbleEnabled

    override suspend fun setScrobbleEnabled(enabled: Boolean) = tokenStore.setScrobbleEnabled(enabled)

    // ---------------------------------------------------------------------------------------
    // Extended Trakt features: 60s in-memory snapshots, failures never cached.
    // ---------------------------------------------------------------------------------------

    private val snapshotCache = TraktSnapshotCache()

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> cachedSnapshot(
        key: String,
        forceRefresh: Boolean = false,
        loader: suspend () -> T?,
    ): T? {
        if (!forceRefresh) {
            val cached = snapshotCache.get(key, wallClock.nowMillis())
            if (cached != null) return cached as T
        } else {
            snapshotCache.remove(key)
        }
        val value = loader() ?: return null
        snapshotCache.put(key, value, wallClock.nowMillis())
        return value
    }

    private fun clearSnapshots(vararg prefixes: String) {
        snapshotCache.removeByPrefixes(*prefixes)
    }

    private suspend fun <T> authorizedCall(
        call: suspend (accessToken: String, clientId: String) -> Response<T>,
    ): Response<T>? {
        val creds = credentials()
        if (!creds.isConfigured) return null
        val token = (refreshAccessToken(force = false) as? TraktTokenResult.Success)?.accessToken
            ?: return null
        val first = try {
            limiter.withPermit { call(token, creds.clientId) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            DiagnosticLog.w(TAG, "Trakt request network error: ${error.javaClass.simpleName}")
            return null
        }
        if (first.code() != 401) return first
        first.closeTraktResponse()
        val refreshed = refreshAccessToken(force = true) as? TraktTokenResult.Success ?: return null
        return try {
            limiter.withPermit { call(refreshed.accessToken, creds.clientId) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            DiagnosticLog.w(TAG, "Trakt retry network error: ${error.javaClass.simpleName}")
            null
        }
    }

    private suspend fun <T : Any> fetchAuthorizedBody(
        call: suspend (accessToken: String, clientId: String) -> Response<T>,
    ): T? {
        val response = authorizedCall(call) ?: return null
        return try {
            if (!response.isSuccessful) {
                DiagnosticLog.w(TAG, "Trakt read failed status=${response.code()}")
                return null
            }
            response.body()
        } finally {
            response.closeTraktResponse()
        }
    }

    private fun authHeader(token: String): String = "Bearer $token"

    private suspend fun postSync(
        call: suspend (
            authorization: String,
            apiKey: String,
            body: TraktSyncWriteRequest,
        ) -> Response<ResponseBody>,
        body: TraktSyncWriteRequest,
        clearPrefixes: Array<String>,
    ): Boolean {
        val response = authorizedCall { token, key -> call(authHeader(token), key, body) } ?: return false
        return try {
            if (!response.isSuccessful) {
                DiagnosticLog.w(TAG, "Trakt sync write failed status=${response.code()}")
                return false
            }
            clearSnapshots(*clearPrefixes)
            true
        } finally {
            response.closeTraktResponse()
        }
    }

    private suspend fun watchlistMoviesRaw(
        forceRefresh: Boolean = false,
    ): List<TraktListEntryDto>? = cachedSnapshot("watchlist:movies", forceRefresh) {
        fetchAuthorizedBody { token, key -> api.getWatchlistMovies(authHeader(token), key, API_VERSION) }
    }

    private suspend fun watchlistShowsRaw(
        forceRefresh: Boolean = false,
    ): List<TraktListEntryDto>? = cachedSnapshot("watchlist:shows", forceRefresh) {
        fetchAuthorizedBody { token, key -> api.getWatchlistShows(authHeader(token), key, API_VERSION) }
    }

    private suspend fun watchedMoviesRaw(): List<TraktWatchedMovieDto>? = cachedSnapshot("watched:movies") {
        fetchAuthorizedBody { token, key -> api.getWatchedMovies(authHeader(token), key, API_VERSION) }
    }

    private suspend fun watchedShowsRaw(): List<TraktWatchedShowDto>? = cachedSnapshot("watched:shows") {
        fetchAuthorizedBody { token, key -> api.getWatchedShows(authHeader(token), key, API_VERSION) }
    }

    private suspend fun ratingsMoviesRaw(): List<TraktRatingItemDto>? = cachedSnapshot("ratings:movies") {
        fetchAuthorizedBody { token, key -> api.getRatingsMovies(authHeader(token), key, API_VERSION) }
    }

    private suspend fun ratingsShowsRaw(): List<TraktRatingItemDto>? = cachedSnapshot("ratings:shows") {
        fetchAuthorizedBody { token, key -> api.getRatingsShows(authHeader(token), key, API_VERSION) }
    }

    private suspend fun ratingsEpisodesRaw(): List<TraktRatingItemDto>? = cachedSnapshot("ratings:episodes") {
        fetchAuthorizedBody { token, key -> api.getRatingsEpisodes(authHeader(token), key, API_VERSION) }
    }

    private suspend fun collectionMoviesRaw(): List<TraktWatchedMovieDto>? = cachedSnapshot("collection:movies") {
        fetchAuthorizedBody { token, key -> api.getCollectionMovies(authHeader(token), key, API_VERSION) }
    }

    private suspend fun collectionShowsRaw(): List<TraktWatchedShowDto>? = cachedSnapshot("collection:shows") {
        fetchAuthorizedBody { token, key -> api.getCollectionShows(authHeader(token), key, API_VERSION) }
    }

    private suspend fun playbackRaw(
        forceRefresh: Boolean = false,
    ): List<TraktPlaybackItemDto>? = cachedSnapshot("playback", forceRefresh) {
        fetchAuthorizedBody { token, key -> api.getPlayback(authHeader(token), key, API_VERSION) }
    }

    private suspend fun fetchMediaMetadata(
        type: TraktContentType,
        ids: TraktIds,
    ): TraktMediaRef? {
        if (type == TraktContentType.EPISODE) return null
        val candidates = buildList {
            ids.trakt?.let { add("trakt" to it.toString()) }
            ids.tmdb?.let { add("tmdb" to it.toString()) }
            ids.imdb?.let { add("imdb" to it) }
            ids.tvdb?.let { add("tvdb" to it.toString()) }
        }
        if (candidates.isEmpty()) return null
        val queryType = if (type == TraktContentType.SHOW) "show" else "movie"
        val key = "meta:${type.name}:${candidates.joinToString("|")}"
        return cachedSnapshot(key) {
            for ((idType, id) in candidates) {
                val results = fetchAuthorizedBody { token, apiKey ->
                    api.searchById(authHeader(token), apiKey, API_VERSION, idType, id, queryType)
                } ?: continue
                val match = results.firstOrNull { it.type.equals(queryType, ignoreCase = true) }
                    ?: results.firstOrNull()
                val item = match?.movie ?: match?.show
                if (item != null) {
                    return@cachedSnapshot if (type == TraktContentType.SHOW) {
                        item.toShowRef()
                    } else {
                        item.toMovieRef()
                    }
                }
            }
            null
        }
    }

    private suspend fun fetchRelatedRaw(
        type: TraktContentType,
        traktId: Long,
    ): List<TraktMediaItemDto>? = cachedSnapshot("related:${type.name}:$traktId") {
        fetchAuthorizedBody { token, key ->
            if (type == TraktContentType.SHOW) {
                api.getRelatedShows(authHeader(token), key, API_VERSION, traktId)
            } else {
                api.getRelatedMovies(authHeader(token), key, API_VERSION, traktId)
            }
        }
    }

    override suspend fun fetchAccount(forceRefresh: Boolean): TraktAccount? =
        cachedSnapshot("account", forceRefresh) {
            val dto = fetchAuthorizedBody { token, key ->
                api.getUserSettings(authHeader(token), key, API_VERSION)
            } ?: return@cachedSnapshot null
            val user = dto.user ?: return@cachedSnapshot null
            val username = user.username.trim()
            if (username.isEmpty()) return@cachedSnapshot null
            TraktAccount(
                username = username,
                displayName = user.name.trim().takeIf { it.isNotEmpty() && it != username },
                avatarUrl = user.images?.avatar?.full?.trim()?.takeIf { it.isNotEmpty() },
            )
        }

    override suspend fun fetchStats(forceRefresh: Boolean): TraktStats? =
        cachedSnapshot("stats", forceRefresh) {
            val dto = fetchAuthorizedBody { token, key ->
                api.getUserStats(authHeader(token), key, API_VERSION)
            } ?: return@cachedSnapshot null
            TraktStats(
                moviesWatched = dto.movies.watched,
                showsWatched = dto.shows.watched,
                episodesWatched = dto.episodes.watched,
                moviesMinutes = dto.movies.minutes,
                episodesMinutes = dto.episodes.minutes,
                totalMinutes = dto.totalMinutes.takeIf { it > 0 } ?: (dto.movies.minutes + dto.episodes.minutes),
                totalPlays = dto.totalPlays.takeIf { it > 0 } ?: (dto.movies.plays + dto.episodes.plays),
                lists = dto.lists,
            )
        }

    override suspend fun fetchPlaybackEntries(forceRefresh: Boolean): List<TraktEntry>? {
        val items = playbackRaw(forceRefresh) ?: return null
        return items.mapNotNull { item ->
            when {
                item.movie != null -> TraktEntry(
                    media = item.movie.toMovieRef(),
                    extra = item.progress.coerceIn(0.0, 100.0).let {
                        String.format(Locale.US, "%.0f%%", it)
                    },
                )
                item.episode != null -> TraktEntry(
                    media = item.episode.toEpisodeRef(),
                    showTitle = item.show?.title?.takeIf { it.isNotBlank() },
                    extra = item.progress.coerceIn(0.0, 100.0).let {
                        String.format(Locale.US, "%.0f%%", it)
                    },
                    showIds = item.show?.ids?.toIds(),
                )
                else -> null
            }
        }
    }

    override suspend fun fetchWatchlistEntries(forceRefresh: Boolean): List<TraktEntry>? {
        val movies = watchlistMoviesRaw(forceRefresh) ?: return null
        val shows = watchlistShowsRaw(forceRefresh) ?: return null
        return (movies + shows).mapNotNull { entry ->
            when {
                entry.movie != null -> TraktEntry(entry.movie.toMovieRef())
                entry.show != null -> TraktEntry(entry.show.toShowRef())
                entry.episode != null -> TraktEntry(entry.episode.toEpisodeRef())
                else -> null
            }
        }
    }

    override suspend fun fetchTrendingEntries(forceRefresh: Boolean): List<TraktEntry>? =
        cachedSnapshot("trending", forceRefresh) {
        val movies = fetchAuthorizedBody { token, key ->
            api.getTrendingMovies(authHeader(token), key, API_VERSION)
        } ?: return@cachedSnapshot null
        val shows = fetchAuthorizedBody { token, key ->
            api.getTrendingShows(authHeader(token), key, API_VERSION)
        } ?: return@cachedSnapshot null
        movies.mapNotNull { item ->
            item.movie?.let { TraktEntry(it.toMovieRef(), extra = item.watchers.toString()) }
        } + shows.mapNotNull { item ->
            item.show?.let { TraktEntry(it.toShowRef(), extra = item.watchers.toString()) }
        }
    }

    override suspend fun fetchRecommendedEntries(forceRefresh: Boolean): List<TraktEntry>? =
        cachedSnapshot("recommended", forceRefresh) {
        val movies = fetchAuthorizedBody { token, key ->
            api.getRecommendedMovies(authHeader(token), key, API_VERSION)
        }
        val shows = fetchAuthorizedBody { token, key ->
            api.getRecommendedShows(authHeader(token), key, API_VERSION)
        }
        if (movies == null && shows == null) return@cachedSnapshot null
        movies.orEmpty().mapNotNull { dto ->
            dto.toMovieRef()
                .takeIf { it.title.isNotBlank() || !it.ids.isEmpty }
                ?.let(::TraktEntry)
        } + shows.orEmpty().mapNotNull { dto ->
            dto.toShowRef()
                .takeIf { it.title.isNotBlank() || !it.ids.isEmpty }
                ?.let(::TraktEntry)
        }
    }

    override suspend fun fetchCalendarEntries(forceRefresh: Boolean): List<TraktEntry>? =
        cachedSnapshot("calendar", forceRefresh) {
        val startDate = Instant.ofEpochMilli(wallClock.nowMillis())
            .atZone(ZoneOffset.UTC)
            .toLocalDate()
            .toString()
        val items = fetchAuthorizedBody { token, key ->
            api.getCalendarShows(authHeader(token), key, API_VERSION, startDate)
        } ?: return@cachedSnapshot null
        items.mapNotNull { item ->
            val episode = item.episode ?: return@mapNotNull null
            TraktEntry(
                media = episode.toEpisodeRef(),
                showTitle = item.show?.title?.takeIf { it.isNotBlank() },
                extra = item.firstAired.takeIf { it.isNotBlank() },
                showIds = item.show?.ids?.toIds(),
            )
        }
    }

    override suspend fun fetchLists(forceRefresh: Boolean): List<TraktListSummary>? =
        cachedSnapshot("lists", forceRefresh) {
            val items = fetchAuthorizedBody { token, key ->
                api.getLists(authHeader(token), key, API_VERSION)
            } ?: return@cachedSnapshot null
            items.map { dto ->
                TraktListSummary(
                    name = dto.name.ifBlank { dto.slug },
                    description = dto.description,
                    slug = dto.slug.ifBlank { dto.ids.slug },
                    itemCount = dto.itemCount,
                    privacy = dto.privacy,
                )
            }
        }

    override suspend fun fetchListItems(
        listSlug: String,
        forceRefresh: Boolean,
    ): List<TraktEntry>? =
        cachedSnapshot("listitems:$listSlug", forceRefresh) {
            val movies = fetchAuthorizedBody { token, key ->
                api.getListItems(authHeader(token), key, API_VERSION, listSlug, "movies")
            } ?: return@cachedSnapshot null
            val shows = fetchAuthorizedBody { token, key ->
                api.getListItems(authHeader(token), key, API_VERSION, listSlug, "shows")
            } ?: return@cachedSnapshot null
            (movies + shows).mapNotNull { entry ->
                when {
                    entry.movie != null -> TraktEntry(entry.movie.toMovieRef())
                    entry.show != null -> TraktEntry(entry.show.toShowRef())
                    entry.episode != null -> TraktEntry(entry.episode.toEpisodeRef())
                    else -> null
                }
            }
        }

    private suspend fun hasUsableSession(): Boolean {
        if (!credentials().isConfigured) return false
        val session = tokenStore.read() ?: return false
        return session.accessToken.isNotBlank() || session.refreshToken.isNotBlank()
    }

    override suspend fun fetchDetailData(target: TraktDetailTarget): TraktDetailData? {
        if (!target.isUsable) return null
        if (!hasUsableSession()) return null
        val isEpisode = target.type == TraktContentType.EPISODE
        val watchType = if (isEpisode) TraktContentType.SHOW else target.type
        val watchIds = if (isEpisode) target.showIds ?: TraktIds() else target.ids
        val watchMatches = { ids: TraktIds? ->
            ids != null && (ids.matchesTrakt(watchIds) || ids.matchesTrakt(target.ids))
        }

        val watchlistItems = if (watchType == TraktContentType.MOVIE) {
            watchlistMoviesRaw()
        } else {
            watchlistShowsRaw()
        }
        val watchlisted = watchlistItems?.any { entry ->
            watchMatches((entry.movie ?: entry.show)?.ids?.toIds())
        } ?: false

        val collected = if (watchType == TraktContentType.MOVIE) {
            collectionMoviesRaw()?.any { entry ->
                watchMatches(entry.movie?.ids?.toIds())
            } ?: false
        } else {
            collectionShowsRaw()?.any { entry ->
                watchMatches(entry.show?.ids?.toIds())
            } ?: false
        }

        var watched = false
        var showProgress: TraktShowProgress? = null
        when (target.type) {
            TraktContentType.MOVIE -> {
                watched = watchedMoviesRaw()?.any { entry ->
                    entry.movie?.ids?.toIds()?.matchesTrakt(target.ids) == true
                } ?: false
            }
            TraktContentType.SHOW -> {
                val showEntry = watchedShowsRaw()?.firstOrNull { entry ->
                    entry.show?.ids?.toIds()?.matchesTrakt(target.ids) == true
                }
                val progress = showEntry?.progress
                watched = if (progress != null && progress.aired > 0) {
                    progress.completed >= progress.aired
                } else {
                    showEntry != null
                }
                showProgress = progress?.toProgress()
            }
            TraktContentType.EPISODE -> {
                val showEntry = watchedShowsRaw()?.firstOrNull { entry ->
                    val ids = entry.show?.ids?.toIds()
                    ids != null && (ids.matchesTrakt(target.showIds) || ids.matchesTrakt(target.ids))
                }
                val seasonNumber = target.seasonNumber
                val episodeNumber = target.episodeNumber
                watched = showEntry?.seasons?.any { season ->
                    (seasonNumber == null || season.number == seasonNumber) &&
                        season.episodes.any { episode ->
                            episodeNumber != null && episode.number == episodeNumber
                        }
                } ?: false
                showProgress = showEntry?.progress?.toProgress()
            }
        }

        val ratingItems = when (target.type) {
            TraktContentType.MOVIE -> ratingsMoviesRaw()
            TraktContentType.SHOW -> ratingsShowsRaw()
            TraktContentType.EPISODE -> ratingsEpisodesRaw()
        }
        val userRating = ratingItems?.firstOrNull { item ->
            val ids = when (target.type) {
                TraktContentType.MOVIE -> item.movie?.ids?.toIds()
                TraktContentType.SHOW -> item.show?.ids?.toIds()
                TraktContentType.EPISODE -> item.episode?.ids?.toIds()
            }
            ids != null && ids.matchesTrakt(target.ids)
        }?.rating?.takeIf { it in 1..10 }

        val playbackProgress = playbackRaw()?.firstOrNull { item ->
            when (target.type) {
                TraktContentType.MOVIE -> item.movie?.ids?.toIds()?.matchesTrakt(target.ids) == true
                TraktContentType.SHOW -> false
                TraktContentType.EPISODE -> item.episode?.ids?.toIds()?.matchesTrakt(target.ids) == true
            }
        }?.progress?.takeIf { it > 0.0 }?.coerceAtMost(100.0)

        val metaType = if (isEpisode) TraktContentType.SHOW else target.type
        val metaIds = if (isEpisode) target.showIds ?: target.ids else target.ids
        val metadata = fetchMediaMetadata(metaType, metaIds)
        val related = metadata?.ids?.trakt?.let { traktId ->
            fetchRelatedRaw(metaType, traktId)?.map { item ->
                if (metaType == TraktContentType.SHOW) item.toShowRef() else item.toMovieRef()
            }
        }.orEmpty()

        return TraktDetailData(
            watchlisted = watchlisted,
            collected = collected,
            watched = watched,
            userRating = userRating,
            communityRating = metadata?.rating,
            showProgress = showProgress,
            playbackProgress = playbackProgress,
            related = related,
        )
    }

    private fun TraktContentType.toWriteBody(ids: TraktIds, rating: Int? = null): TraktSyncWriteRequest {
        val item = TraktSyncWriteItemDto(ids = ids.toDto(), rating = rating)
        return when (this) {
            TraktContentType.MOVIE -> TraktSyncWriteRequest(movies = listOf(item))
            TraktContentType.SHOW -> TraktSyncWriteRequest(shows = listOf(item))
            TraktContentType.EPISODE -> TraktSyncWriteRequest(episodes = listOf(item))
        }
    }

    override suspend fun setWatchlist(target: TraktDetailTarget, enabled: Boolean): Boolean {
        val (type, ids) = when {
            target.type == TraktContentType.MOVIE && !target.ids.isEmpty ->
                TraktContentType.MOVIE to target.ids
            target.type == TraktContentType.SHOW && !target.ids.isEmpty ->
                TraktContentType.SHOW to target.ids
            target.type == TraktContentType.EPISODE && target.showIds?.isEmpty == false ->
                TraktContentType.SHOW to (target.showIds ?: return false)
            target.type == TraktContentType.EPISODE && !target.ids.isEmpty ->
                TraktContentType.EPISODE to target.ids
            else -> return false
        }
        val body = type.toWriteBody(ids)
        return postSync(
            call = if (enabled) {
                { authorization, apiKey, request ->
                    api.addToWatchlist(authorization, apiKey, API_VERSION, request)
                }
            } else {
                { authorization, apiKey, request ->
                    api.removeFromWatchlist(authorization, apiKey, API_VERSION, request)
                }
            },
            body = body,
            clearPrefixes = arrayOf("watchlist:"),
        )
    }

    override suspend fun setCollection(target: TraktDetailTarget, enabled: Boolean): Boolean {
        val (type, ids) = when {
            target.type == TraktContentType.MOVIE && !target.ids.isEmpty ->
                TraktContentType.MOVIE to target.ids
            target.type == TraktContentType.SHOW && !target.ids.isEmpty ->
                TraktContentType.SHOW to target.ids
            target.type == TraktContentType.EPISODE && target.showIds?.isEmpty == false ->
                TraktContentType.SHOW to (target.showIds ?: return false)
            else -> return false
        }
        val body = type.toWriteBody(ids)
        return postSync(
            call = if (enabled) {
                { authorization, apiKey, request ->
                    api.addCollection(authorization, apiKey, API_VERSION, request)
                }
            } else {
                { authorization, apiKey, request ->
                    api.removeCollection(authorization, apiKey, API_VERSION, request)
                }
            },
            body = body,
            clearPrefixes = arrayOf("collection:"),
        )
    }

    override suspend fun setWatched(target: TraktDetailTarget, watched: Boolean): Boolean {
        if (target.ids.isEmpty) return false
        val body = target.type.toWriteBody(target.ids)
        return postSync(
            call = if (watched) {
                { authorization, apiKey, request ->
                    api.addHistory(authorization, apiKey, API_VERSION, request)
                }
            } else {
                { authorization, apiKey, request ->
                    api.removeHistory(authorization, apiKey, API_VERSION, request)
                }
            },
            body = body,
            clearPrefixes = arrayOf("watched:", "playback", "recommended"),
        )
    }

    override suspend fun setRating(target: TraktDetailTarget, rating: Int?): Boolean {
        if (target.ids.isEmpty) return false
        val clean = rating?.coerceIn(1, 10)
        val body = target.type.toWriteBody(target.ids, clean)
        return postSync(
            call = if (clean != null) {
                { authorization, apiKey, request ->
                    api.addRatings(authorization, apiKey, API_VERSION, request)
                }
            } else {
                { authorization, apiKey, request ->
                    api.removeRatings(authorization, apiKey, API_VERSION, request)
                }
            },
            body = body,
            clearPrefixes = arrayOf("ratings:"),
        )
    }

    private suspend fun callScrobble(
        action: TraktScrobbleAction,
        accessToken: String,
        apiKey: String,
        body: TraktScrobbleRequestDto,
    ): Int? {
        val authorization = "Bearer $accessToken"
        return try {
            limiter.withPermit {
                val response = when (action) {
                    TraktScrobbleAction.START -> api.scrobbleStart(authorization, apiKey, API_VERSION, body)
                    TraktScrobbleAction.PAUSE -> api.scrobblePause(authorization, apiKey, API_VERSION, body)
                    TraktScrobbleAction.STOP -> api.scrobbleStop(authorization, apiKey, API_VERSION, body)
                }
                try {
                    response.code()
                } finally {
                    response.closeTraktResponse()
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
        const val SNAPSHOT_TTL_MILLIS: Long = 60 * 1_000L
        private val HTTP_SUCCESS_RANGE = 200..299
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
