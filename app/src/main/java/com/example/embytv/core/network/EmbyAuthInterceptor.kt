package com.example.embytv.core.network

import com.example.embytv.core.datastore.SessionSnapshotProvider
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking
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

        val requestBuilder = chain.request().newBuilder()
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

        return chain.proceed(requestBuilder.build())
    }
}
