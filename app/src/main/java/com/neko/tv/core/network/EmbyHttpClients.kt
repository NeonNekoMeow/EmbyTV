package com.neko.tv.core.network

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

    fun newCallFor(request: okhttp3.Request): okhttp3.Call = clientFor(request).newCall(request)
}
