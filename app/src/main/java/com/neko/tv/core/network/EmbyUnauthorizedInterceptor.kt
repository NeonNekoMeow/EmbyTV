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
            !isExcludedEndpoint(request) &&
            responseBelongsToAllowedOrigin(response)
        ) {
            events.notifyTokenRejected(token)
        }
        return response
    }

    internal fun isExcludedEndpoint(request: Request): Boolean {
        val path = request.url.encodedPath.trimEnd('/')
        return EXCLUDED_SUFFIXES.any { suffix -> path.equals(suffix, ignoreCase = true) || path.endsWith(suffix, ignoreCase = true) }
    }

    /**
     * A redirect to a third-party host that answers 401 must not expire the Emby session. When the
     * request carried an allowed-origin tag, require the final response URL to still match it.
     */
    private fun responseBelongsToAllowedOrigin(response: Response): Boolean {
        val finalRequest = response.request
        val allowed = finalRequest.tag(EmbyAllowedOrigin::class.java) ?: return true
        return allowed.matches(finalRequest.url)
    }

    private companion object {
        const val HTTP_UNAUTHORIZED = 401

        val EXCLUDED_SUFFIXES = listOf(
            "/Users/AuthenticateByName",
            "/Users/Public",
            "/System/Info/Public",
            "/Sessions/Logout",
        )
    }
}
