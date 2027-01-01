package com.neko.tv.core.network.image

import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.request.ImageResult
import coil3.request.SuccessResult
import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.cache.ImageCacheFreshnessIndex
import com.neko.tv.core.network.cache.ImageCacheFreshnessPolicy
import javax.inject.Inject

/**
 * Coil interceptor enforcing a 24h fetch window per image URL while keeping Coil's memory and
 * disk caches persistent across restarts. Fresh URLs use the normal cache path; expired URLs
 * bypass both caches for one network fetch and reset the timestamp only on success.
 */
class ImageCacheFreshnessInterceptor @Inject constructor(
    private val index: ImageCacheFreshnessIndex,
    private val wallClock: WallClock,
) : Interceptor {

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val url = request.data as? String ?: return chain.proceed()
        if (!isNetworkImageUrl(url)) return chain.proceed()
        val now = wallClock.nowMillis()
        val fetchedAt = index.get(url)
        val forceRefresh = ImageCacheFreshnessPolicy.shouldForceRefresh(now, fetchedAt)
        val result = if (forceRefresh) {
            val modified = request.newBuilder(request.context)
                .memoryCachePolicy(CachePolicy.WRITE_ONLY)
                .diskCachePolicy(CachePolicy.WRITE_ONLY)
                .build()
            chain.withRequest(modified).proceed()
        } else {
            chain.proceed()
        }
        if (result is SuccessResult && (forceRefresh || fetchedAt == null)) {
            index.markFetched(url, wallClock.nowMillis())
        }
        return result
    }

    companion object {
        fun isNetworkImageUrl(url: String): Boolean =
            url.startsWith("http://", ignoreCase = true) ||
                url.startsWith("https://", ignoreCase = true)
    }
}
