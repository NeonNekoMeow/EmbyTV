package com.example.embytv.core.network

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Gates Emby image fetches through the same [NetworkRequestLimiter] (Semaphore(4)) as API calls.
 *
 * Coil's ImageLoader shares the singleton OkHttpClient, so image requests otherwise bypass the
 * repository-level permit. Non-image requests already hold a permit in their repository and are
 * passed through untouched to avoid double-acquiring the semaphore.
 */
class EmbyImageConcurrencyInterceptor(
    private val limiter: NetworkRequestLimiter,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.encodedPath.contains(IMAGE_PATH_SEGMENT)) {
            return chain.proceed(request)
        }
        return runBlocking { limiter.withPermit { chain.proceed(request) } }
    }

    private companion object {
        const val IMAGE_PATH_SEGMENT = "/Images/"
    }
}
