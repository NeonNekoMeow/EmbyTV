package com.neko.tv.core.network

import com.neko.tv.core.datastore.SessionSnapshotProvider
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Adds Emby authentication headers to every outgoing request.
 *
 * The session, token and device id are read from [SessionSnapshotProvider.currentSnapshot] on
 * each request. The production store publishes a new in-memory snapshot before `saveSession`
 * or `clearSession` returns, so switching servers, re-logging in or logging out takes effect on
 * the very next request without rebuilding OkHttp/Retrofit/Hilt singletons.
 *
 * No per-request disk read happens here after the snapshot has been warmed.
 */
@Singleton
class EmbyAuthInterceptor @Inject constructor(
    private val sessionProvider: SessionSnapshotProvider,
) : Interceptor {

    private data class ServerOrigin(val scheme: String, val host: String, val port: Int)

    private data class CachedServerOrigin(val rawServerUrl: String, val origin: ServerOrigin)

    /** One immutable snapshot so a server switch can never tear URL and origin across threads. */
    @Volatile
    private var cachedServerOrigin: CachedServerOrigin? = null

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        // Playback progress POSTs have their own short timeout; media/stream requests are long-lived
        // and should not be aborted by the API read timeout.
        val path = request.url.encodedPath
        val isMediaStream = isEmbyMediaStreamPath(path)
        val isProgressReport = path.endsWith("/Sessions/Playing/Progress") ||
            path.endsWith("/Sessions/Playing")
        val baseBuilder = if (isMediaStream || isProgressReport) {
            val timeoutMillis = if (isMediaStream) {
                MEDIA_STREAM_READ_TIMEOUT_MILLIS
            } else {
                PROGRESS_REPORT_TIMEOUT_MILLIS
            }
            chain.withReadTimeout(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS)
                .withWriteTimeout(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS)
        } else {
            chain
        }

        var snapshot = sessionProvider.currentSnapshot()
        val session = snapshot.session
        if (session != null) {
            // Once a session exists, Emby credentials and client identity are only ever sent to
            // the active Emby server origin. Shared OkHttp users such as Coil may request
            // third-party artwork (for example TMDB images) that must never receive the token.
            val serverOrigin = serverOriginFor(session.serverUrl)
            if (serverOrigin == null || !matchesServerOrigin(request.url, serverOrigin)) {
                return baseBuilder.proceed(request)
            }
        } else if (request.tag(CoilImageRequestTag::class.java) != null) {
            // Logged-out artwork requests through Coil still use the shared client. They must not
            // leak the stable Emby DeviceId/client identity to third-party hosts.
            return baseBuilder.proceed(request)
        }

        if (snapshot.deviceId == null) {
            // Fresh install: create and persist the random UUID exactly once. This path only
            // runs before the first request that carries an Emby DeviceId.
            runBlocking { sessionProvider.getOrCreateDeviceId() }
            snapshot = sessionProvider.currentSnapshot()
        }

        val deviceId = checkNotNull(snapshot.deviceId) {
            "Emby device id is unavailable after initialization"
        }
        val accessToken = snapshot.accessToken
        val requestBuilder = request.newBuilder()
            .header(
                EmbyDefaults.AUTHORIZATION_HEADER,
                EmbyAuthorization.header(deviceId = deviceId, accessToken = accessToken),
            )

        if (!accessToken.isNullOrBlank()) {
            requestBuilder.header(EmbyDefaults.TOKEN_HEADER, accessToken)
        } else {
            requestBuilder.removeHeader(EmbyDefaults.TOKEN_HEADER)
        }
        // Never carry a stale legacy header forward after logout or token refresh.
        requestBuilder.removeHeader(EmbyDefaults.LEGACY_AUTHORIZATION_HEADER)
        requestBuilder.tag(EmbyAllowedOrigin::class.java, EmbyAllowedOrigin.from(request.url))

        return baseBuilder.proceed(requestBuilder.build())
    }

    /**
     * Image-heavy screens issue one request per poster. Cache the parsed server origin keyed by
     * the raw snapshot URL so each request does not re-parse the URL; server switches/logout
     * still take effect immediately because the raw string changes.
     */
    private fun serverOriginFor(rawServerUrl: String): ServerOrigin? {
        cachedServerOrigin?.takeIf { it.rawServerUrl == rawServerUrl }?.let { return it.origin }
        val url = rawServerUrl.trim().toHttpUrlOrNull() ?: return null
        val origin = ServerOrigin(
            scheme = url.scheme,
            host = url.host,
            port = url.port,
        )
        cachedServerOrigin = CachedServerOrigin(rawServerUrl, origin)
        return origin
    }

    private fun matchesServerOrigin(requestUrl: HttpUrl, serverOrigin: ServerOrigin): Boolean =
        requestUrl.scheme == serverOrigin.scheme &&
            requestUrl.host.equals(serverOrigin.host, ignoreCase = true) &&
            requestUrl.port == serverOrigin.port

    private companion object {
        const val PROGRESS_REPORT_TIMEOUT_MILLIS: Int = 8_000
        const val MEDIA_STREAM_READ_TIMEOUT_MILLIS: Int = 120_000
    }
}

/**
 * Classifies Emby media stream paths case-insensitively (some servers emit lowercase `/videos/`
 * HLS URLs) so they receive the long-lived read timeout instead of the API default.
 */
internal fun isEmbyMediaStreamPath(encodedPath: String): Boolean =
    encodedPath.contains("/Videos/", ignoreCase = true) &&
        (encodedPath.contains("/stream", ignoreCase = true) ||
            encodedPath.contains("master.m3u8", ignoreCase = true) ||
            encodedPath.contains(".m3u8", ignoreCase = true) ||
            encodedPath.contains(".ts", ignoreCase = true))
