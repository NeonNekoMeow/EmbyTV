package com.neko.tv.core.network

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Origin that is allowed to receive Emby credentials for the current call. Stored as a request
 * tag so OkHttp redirect follow-ups can be checked hop by hop: a redirect to another host must
 * never inherit `X-Emby-Token` (OkHttp only strips standard Authorization/Cookie headers).
 */
internal data class EmbyAllowedOrigin(
    val scheme: String,
    val host: String,
    val port: Int,
) {
    fun matches(url: HttpUrl): Boolean =
        url.scheme == scheme &&
            url.host.equals(host, ignoreCase = true) &&
            url.port == port

    companion object {
        fun from(url: HttpUrl): EmbyAllowedOrigin =
            EmbyAllowedOrigin(scheme = url.scheme, host = url.host, port = url.port)
    }
}

/** Marks Coil artwork requests; logged-out image fetches must not carry Emby client identity. */
internal object CoilImageRequestTag

/**
 * Network interceptor that re-checks the allowed origin for every HTTP hop. Any redirected
 * request outside [EmbyAllowedOrigin] is stripped of credential headers before proceeding.
 */
internal class EmbyOriginGuardInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val allowedOrigin = request.tag(EmbyAllowedOrigin::class.java)
        if (allowedOrigin != null && allowedOrigin.matches(request.url)) {
            return chain.proceed(request)
        }
        val authorization = request.header(EmbyDefaults.AUTHORIZATION_HEADER)
        val carriesEmbyCredentials = request.header(EmbyDefaults.TOKEN_HEADER) != null ||
            request.header(EmbyDefaults.LEGACY_AUTHORIZATION_HEADER) != null ||
            authorization?.startsWith("MediaBrowser ") == true
        if (!carriesEmbyCredentials) {
            return chain.proceed(request)
        }
        val stripped = request.newBuilder()
            .removeHeader(EmbyDefaults.AUTHORIZATION_HEADER)
            .removeHeader(EmbyDefaults.TOKEN_HEADER)
            .removeHeader(EmbyDefaults.LEGACY_AUTHORIZATION_HEADER)
            .build()
        return chain.proceed(stripped)
    }
}
