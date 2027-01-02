package com.neko.tv.core.trakt

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.ExternalRequestLimiter
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class TraktRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var tokenStore: InMemoryTraktTokenStore
    private var nowMs: Long = 1_000_000L

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = false
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        tokenStore = InMemoryTraktTokenStore()
        nowMs = 1_000_000L
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun freshSession(
        accessToken: String = "access-1",
        refreshToken: String = "refresh-1",
    ) = TraktStoredSession(
        accessToken = accessToken,
        refreshToken = refreshToken,
        createdAtEpochMs = nowMs - 1_000L,
        expiresAtEpochMs = nowMs + 7L * 24L * 60L * 60L * 1_000L,
    )

    private fun createRepository(
        credentials: TraktClientCredentials = TraktClientCredentials("cid", "secret"),
        store: InMemoryTraktTokenStore = tokenStore,
    ): TraktRepository {
        val base = server.url("/").toString()
        val client = OkHttpClient.Builder().build()
        val authApi = Retrofit.Builder()
            .baseUrl(base)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(TraktAuthApi::class.java)
        val api = Retrofit.Builder()
            .baseUrl(base)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(TraktApi::class.java)
        return TraktRepository(
            authApi = authApi,
            api = api,
            tokenStore = store,
            credentialsProvider = object : TraktCredentialsProvider {
                override fun credentials(): TraktClientCredentials = credentials
            },
            limiter = ExternalRequestLimiter(),
            wallClock = WallClock { nowMs },
        )
    }

    private fun jsonResponse(body: String, code: Int = 200): MockResponse =
        MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

    private fun tokenJson(
        accessToken: String,
        refreshToken: String,
        createdAtSeconds: Long = nowMs / 1_000L,
        expiresInSeconds: Long = 604_800L,
    ): String = """
        {
          "access_token": "$accessToken",
          "token_type": "bearer",
          "expires_in": $expiresInSeconds,
          "refresh_token": "$refreshToken",
          "scope": "public",
          "created_at": $createdAtSeconds
        }
    """.trimIndent()

    @Test
    fun requestDeviceCode_postsClientIdAndParsesResponse() = runBlocking {
        server.enqueue(
            jsonResponse(
                """
                {
                  "device_code": "device-1",
                  "user_code": "UC-123",
                  "verification_url": "https://auth.trakt.tv/activate",
                  "expires_in": 600,
                  "interval": 5
                }
                """.trimIndent(),
            ),
        )
        val repository = createRepository()
        val result = repository.requestDeviceCode()
        val success = result as TraktDeviceCodeResult.Success
        assertEquals("device-1", success.code.deviceCode)
        assertEquals("UC-123", success.code.userCode)
        assertEquals("https://auth.trakt.tv/activate", success.code.verificationUrl)
        assertEquals(600, success.code.expiresInSeconds)
        assertEquals(5, success.code.intervalSeconds)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/oauth/device/code", request.path)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"client_id\":\"cid\""))
    }

    @Test
    fun requestDeviceCode_notConfiguredIssuesNoRequest() = runBlocking {
        val repository = createRepository(TraktClientCredentials("", ""))
        assertEquals(TraktDeviceCodeResult.NotConfigured, repository.requestDeviceCode())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun publicClientWithoutSecret_omitsClientSecretFromTokenRequests() = runBlocking {
        server.enqueue(jsonResponse(tokenJson("access-1", "refresh-1", createdAtSeconds = 1_000L)))
        val repository = createRepository(TraktClientCredentials("cid", ""))
        assertEquals(
            "access-1",
            (repository.pollDeviceToken("device-1") as TraktTokenPollResult.Success).session.accessToken,
        )
        val pollBody = server.takeRequest().body.readUtf8()
        assertTrue(pollBody.contains("\"client_id\":\"cid\""))
        assertFalse(pollBody.contains("client_secret"))

        tokenStore.write(
            TraktStoredSession(
                accessToken = "old-access",
                refreshToken = "old-refresh",
                createdAtEpochMs = nowMs - 10_000L,
                expiresAtEpochMs = nowMs - 1_000L,
            ),
        )
        server.enqueue(jsonResponse(tokenJson("new-access", "new-refresh")))
        assertEquals(TraktTokenResult.Success("new-access"), repository.refreshAccessToken(force = false))
        val refreshBody = server.takeRequest().body.readUtf8()
        assertTrue(refreshBody.contains("\"client_id\":\"cid\""))
        assertFalse(refreshBody.contains("client_secret"))

        server.enqueue(MockResponse().setResponseCode(200))
        repository.disconnect(revoke = true)
        val revokeBody = server.takeRequest().body.readUtf8()
        assertTrue(revokeBody.contains("\"client_id\":\"cid\""))
        assertFalse(revokeBody.contains("client_secret"))
    }

    @Test
    fun pollDeviceToken_mapsStatusCodes() = runBlocking {
        val repository = createRepository()
        val cases = listOf(
            400 to TraktTokenPollResult.Pending,
            404 to TraktTokenPollResult.Invalid,
            409 to TraktTokenPollResult.Invalid,
            410 to TraktTokenPollResult.Expired,
            418 to TraktTokenPollResult.Denied,
            429 to TraktTokenPollResult.SlowDown,
            500 to TraktTokenPollResult.NetworkError,
        )
        for ((status, expected) in cases) {
            server.enqueue(MockResponse().setResponseCode(status))
            assertEquals("status $status", expected, repository.pollDeviceToken("device-1"))
        }
        assertEquals(cases.size, server.requestCount)
        assertNull(tokenStore.read())
    }

    @Test
    fun pollDeviceToken_successPersistsSessionAndSendsCredentials() = runBlocking {
        server.enqueue(jsonResponse(tokenJson("access-1", "refresh-1", createdAtSeconds = 1_000L)))
        val repository = createRepository()
        val result = repository.pollDeviceToken("device-1")
        val success = result as TraktTokenPollResult.Success
        assertEquals("access-1", success.session.accessToken)
        assertEquals("refresh-1", success.session.refreshToken)
        assertEquals(1_000_000L + 604_800_000L, success.session.expiresAtEpochMs)
        assertEquals(success.session, tokenStore.read())

        val request = server.takeRequest()
        assertEquals("/oauth/device/token", request.path)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"code\":\"device-1\""))
        assertTrue(body.contains("\"client_id\":\"cid\""))
        assertTrue(body.contains("\"client_secret\":\"secret\""))
    }

    @Test
    fun refresh_validTokenIsReturnedWithoutNetwork() = runBlocking {
        tokenStore.write(freshSession())
        val repository = createRepository()
        assertEquals(TraktTokenResult.Success("access-1"), repository.refreshAccessToken(force = false))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun refresh_expiredSessionStoresRotatedPair() = runBlocking {
        tokenStore.write(
            TraktStoredSession(
                accessToken = "old-access",
                refreshToken = "old-refresh",
                createdAtEpochMs = nowMs - 10_000L,
                expiresAtEpochMs = nowMs - 1_000L,
            ),
        )
        server.enqueue(jsonResponse(tokenJson("new-access", "new-refresh")))
        val repository = createRepository()
        assertEquals(TraktTokenResult.Success("new-access"), repository.refreshAccessToken(force = false))
        val stored = tokenStore.read()
        assertNotNull(stored)
        assertEquals("new-access", stored!!.accessToken)
        assertEquals("new-refresh", stored.refreshToken)

        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"grant_type\":\"refresh_token\""))
        assertTrue(body.contains("\"refresh_token\":\"old-refresh\""))
        assertTrue(body.contains("\"client_id\":\"cid\""))
        assertTrue(body.contains("\"redirect_uri\":\"urn:ietf:wg:oauth:2.0:oob\""))
    }

    @Test
    fun refresh_singleFlightForConcurrentCallers() = runBlocking {
        tokenStore.write(
            TraktStoredSession(
                accessToken = "old-access",
                refreshToken = "old-refresh",
                createdAtEpochMs = nowMs - 10_000L,
                expiresAtEpochMs = nowMs - 1_000L,
            ),
        )
        server.enqueue(jsonResponse(tokenJson("new-access", "new-refresh")).setBodyDelay(100, TimeUnit.MILLISECONDS))
        val repository = createRepository()
        val results = coroutineScope {
            val first = async { repository.refreshAccessToken(force = false) }
            val second = async { repository.refreshAccessToken(force = false) }
            listOf(first.await(), second.await())
        }
        assertEquals(
            listOf(TraktTokenResult.Success("new-access"), TraktTokenResult.Success("new-access")),
            results,
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun refresh_rejectedClearsSession() = runBlocking {
        tokenStore.write(
            TraktStoredSession(
                accessToken = "old-access",
                refreshToken = "old-refresh",
                createdAtEpochMs = nowMs - 10_000L,
                expiresAtEpochMs = nowMs - 1_000L,
            ),
        )
        server.enqueue(MockResponse().setResponseCode(400).setBody("{\"error\":\"invalid_grant\"}"))
        val repository = createRepository()
        assertEquals(TraktTokenResult.NotConnected, repository.refreshAccessToken(force = false))
        assertNull(tokenStore.read())
    }

    @Test
    fun scrobbleEpisode_sendsExactHeadersAndBody() = runBlocking {
        tokenStore.write(freshSession())
        server.enqueue(jsonResponse("{\"id\":1,\"progress\":12.5,\"action\":\"pause\"}", code = 201))
        val repository = createRepository()
        val media = TraktMedia.Episode(TraktIds(imdb = "tt1", tmdb = 2, tvdb = 3))
        val result = repository.scrobble(TraktScrobbleAction.PAUSE, media, 12.5)
        assertEquals(TraktScrobbleResult.SUCCESS, result)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/scrobble/pause", request.path)
        assertEquals("Bearer access-1", request.getHeader("Authorization"))
        assertEquals("cid", request.getHeader("trakt-api-key"))
        assertEquals("2", request.getHeader("trakt-api-version"))
        val body = request.body.readUtf8()
        assertTrue(body, body.contains("\"progress\":12.5"))
        assertTrue(body, body.contains("\"episode\":{\"ids\":{\"imdb\":\"tt1\",\"tmdb\":2,\"tvdb\":3}}"))
        assertFalse(body, body.contains("movie"))
    }

    @Test
    fun scrobbleMovie_startPayloadOmitsEpisode() = runBlocking {
        tokenStore.write(freshSession())
        server.enqueue(jsonResponse("{\"id\":1}", code = 201))
        val repository = createRepository()
        val result = repository.scrobble(
            TraktScrobbleAction.START,
            TraktMedia.Movie(TraktIds(tmdb = 100)),
            50.0,
        )
        assertEquals(TraktScrobbleResult.SUCCESS, result)
        val request = server.takeRequest()
        assertEquals("/scrobble/start", request.path)
        val body = request.body.readUtf8()
        assertTrue(body, body.contains("\"progress\":50.0"))
        assertTrue(body, body.contains("\"movie\":{\"ids\":{\"tmdb\":100}}"))
        assertFalse(body, body.contains("episode"))
    }

    @Test
    fun scrobble_401RefreshesOnceAndRetries() = runBlocking {
        tokenStore.write(freshSession())
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(jsonResponse(tokenJson("new-access", "new-refresh")))
        server.enqueue(jsonResponse("{\"id\":1}", code = 201))
        val repository = createRepository()
        val result = repository.scrobble(
            TraktScrobbleAction.STOP,
            TraktMedia.Movie(TraktIds(tmdb = 100)),
            80.0,
        )
        assertEquals(TraktScrobbleResult.SUCCESS, result)
        assertEquals(3, server.requestCount)

        val first = server.takeRequest()
        assertEquals("/scrobble/stop", first.path)
        assertEquals("Bearer access-1", first.getHeader("Authorization"))
        val refresh = server.takeRequest()
        assertEquals("/oauth/token", refresh.path)
        val retry = server.takeRequest()
        assertEquals("/scrobble/stop", retry.path)
        assertEquals("Bearer new-access", retry.getHeader("Authorization"))
    }

    @Test
    fun scrobble_disabledToggleSkipsWithoutNetwork() = runBlocking {
        tokenStore.write(freshSession())
        tokenStore.setScrobbleEnabled(false)
        val repository = createRepository()
        assertEquals(
            TraktScrobbleResult.SKIPPED,
            repository.scrobble(TraktScrobbleAction.START, TraktMedia.Movie(TraktIds(tmdb = 1)), 0.0),
        )
        assertEquals(0, server.requestCount)
    }

    @Test
    fun scrobble_withoutSessionIsSkippedWithoutNetwork() = runBlocking {
        val repository = createRepository()
        assertEquals(
            TraktScrobbleResult.SKIPPED,
            repository.scrobble(TraktScrobbleAction.START, TraktMedia.Movie(TraktIds(tmdb = 1)), 0.0),
        )
        assertEquals(0, server.requestCount)
    }

    @Test
    fun disconnect_revokesBestEffortAndAlwaysClearsLocalTokens() = runBlocking {
        tokenStore.write(freshSession())
        server.enqueue(MockResponse().setResponseCode(500))
        val repository = createRepository()
        repository.disconnect(revoke = true)
        assertNull(tokenStore.read())
        val request = server.takeRequest()
        assertEquals("/oauth/revoke", request.path)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"token\":\"access-1\""))
    }

    @Test
    fun disconnect_withoutRevokeIssuesNoRequest() = runBlocking {
        tokenStore.write(freshSession())
        val repository = createRepository()
        repository.disconnect(revoke = false)
        assertNull(tokenStore.read())
        assertEquals(0, server.requestCount)
    }
}
