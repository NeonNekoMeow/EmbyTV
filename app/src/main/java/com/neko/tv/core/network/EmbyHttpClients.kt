package com.neko.tv.core.network

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * The two Emby OkHttp clients that share interceptors and one connection pool but differ in
 * transport retry policy. GET traffic uses [readClient] (route fallback + stale connection
 * recovery); POST/DELETE traffic uses [mutationClient] and is never implicitly resent.
 */
class EmbyHttpClients(
    val readClient: OkHttpClient,
    val mutationClient: OkHttpClient,
) {
    internal fun clientFor(request: okhttp3.Request): OkHttpClient =
        if (request.method == "GET") readClient else mutationClient

    fun newCallFor(request: okhttp3.Request): okhttp3.Call {
        val call = clientFor(request).newCall(request)
        // Retrofit API calls are bounded end-to-end so a trickling response cannot hold one of
        // the four NetworkRequestLimiter permits indefinitely. Media streams use the client
        // directly (Media3/mpv) and keep their long-lived read timeout without an overall cap.
        call.timeout().timeout(CALL_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        return call
    }

    companion object {
        const val CALL_TIMEOUT_MILLIS: Long = 30_000L
    }
}
