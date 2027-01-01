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

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        // Playback progress POSTs have their own short timeout; media/stream requests are long-lived
        // and should not be aborted by the API read timeout.
        val path = request.url.encodedPath
        val isMediaStream = path.contains("/Videos/") &&
            (path.contains("/stream", ignoreCase = true) ||
                path.contains("master.m3u8", ignoreCase = true) ||
                path.contains(".m3u8", ignoreCase = true) ||
                path.contains(".ts", ignoreCase = true))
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
        val session = snapshot.session
        if (session != null) {
            // Once a session exists, Emby credentials and client identity are only ever sent to
            // the active Emby server origin. Shared OkHttp users such as Coil may request
            // third-party artwork (for example TMDB images) that must never receive the token.
            val serverUrl = session.serverUrl.trim().toHttpUrlOrNull()
            if (serverUrl == null || !matchesServerOrigin(request.url, serverUrl)) {
                return baseBuilder.proceed(request)
            }
        }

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

        return baseBuilder.proceed(requestBuilder.build())
    }

    private fun matchesServerOrigin(requestUrl: HttpUrl, serverUrl: HttpUrl): Boolean =
        requestUrl.scheme == serverUrl.scheme &&
            requestUrl.host.equals(serverUrl.host, ignoreCase = true) &&
            requestUrl.port == serverUrl.port

    private companion object {
        const val PROGRESS_REPORT_TIMEOUT_MILLIS: Int = 8_000
        const val MEDIA_STREAM_READ_TIMEOUT_MILLIS: Int = 120_000
    }
}
