package com.neko.tv.core.network

import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Detects 401 responses on requests that actually carried an Emby access token and forwards the
 * rejected token to [SessionExpiryEvents]. Login and pre-login public endpoints are excluded so
 * wrong credentials never trigger a session cleanup.
 */
@Singleton
class EmbyUnauthorizedInterceptor @Inject constructor(
    private val events: SessionExpiryEvents,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = request.header(EmbyDefaults.TOKEN_HEADER)
        val response = chain.proceed(request)
        if (response.code == HTTP_UNAUTHORIZED &&
            !token.isNullOrBlank() &&
            !isExcludedEndpoint(request)
        ) {
            events.notifyTokenRejected(token)
        }
        return response
    }

    internal fun isExcludedEndpoint(request: Request): Boolean {
        val path = request.url.encodedPath.trimEnd('/')
        return EXCLUDED_SUFFIXES.any { suffix -> path.equals(suffix, ignoreCase = true) || path.endsWith(suffix, ignoreCase = true) }
    }

    private companion object {
        const val HTTP_UNAUTHORIZED = 401

        val EXCLUDED_SUFFIXES = listOf(
            "/Users/AuthenticateByName",
            "/Users/Public",
            "/System/Info/Public",
        )
    }
}
