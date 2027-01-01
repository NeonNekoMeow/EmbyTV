package com.neko.tv.core.network

/**
 * Bounded in-memory memory of Emby image URLs that resolved to an error (for example a missing
 * Thumb image returning 404). Once a URL fails we never request it again this session, so repeated
 * visits to a screen cannot keep hammering a missing image endpoint. Cleared together with the
 * Coil image caches.
 */
object EmbyImageFailureCache {

    private const val MAX_ENTRIES = 256

    private val failed = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > MAX_ENTRIES
    }

    @Synchronized
    fun isFailed(url: String): Boolean = failed.containsKey(url)

    @Synchronized
    fun markFailed(url: String) {
        if (url.isBlank()) return
        failed[url] = true
    }

    @Synchronized
    fun clear() {
        failed.clear()
    }
}
