package com.example.embytv.core.network

import com.example.embytv.core.datastore.SessionSnapshotProvider
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Resolves placeholder-host requests against the server URL persisted by `SessionStore`.
 * Kept free of Android types so it can be covered by plain JVM unit tests.
 */
internal object EmbyUrlResolver {

    fun resolve(requestUrl: HttpUrl, serverUrl: String?): HttpUrl? {
        if (serverUrl.isNullOrBlank()) return null
        val base = serverUrl.trim().toHttpUrlOrNull() ?: return null

        val basePath = base.encodedPath.trimEnd('/')
        val requestPath = requestUrl.encodedPath.trimStart('/')
        val resolvedPath = when {
            requestPath.isEmpty() -> basePath.ifEmpty { "/" }
            else -> "$basePath/$requestPath"
        }

        return requestUrl.newBuilder()
            .scheme(base.scheme)
            .host(base.host)
            .port(base.port)
            .encodedPath(resolvedPath)
            .build()
    }
}

/**
 * Rewrites requests aimed at [EmbyDefaults.PLACEHOLDER_HOST] to the active Emby server.
 * Absolute `@Url` requests are passed through untouched, which keeps pre-login calls
 * (for example public server discovery) independent from the saved session.
 */
@Singleton
class EmbyBaseUrlInterceptor @Inject constructor(
    private val sessionProvider: SessionSnapshotProvider,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != EmbyDefaults.PLACEHOLDER_HOST) {
            return chain.proceed(request)
        }

        // Synchronous in-memory snapshot: no per-request DataStore read, and server switches
        // are visible immediately after SessionStore.saveSession() publishes the new snapshot.
        val serverUrl = sessionProvider.currentSnapshot().serverUrl
        val resolvedUrl = EmbyUrlResolver.resolve(request.url, serverUrl)
            ?: throw IOException("No valid Emby server URL is saved in SessionStore")

        return chain.proceed(request.newBuilder().url(resolvedUrl).build())
    }
}
