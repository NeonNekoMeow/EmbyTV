package com.example.embytv.core.network

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Process-wide network concurrency gate: at most [MAX_CONCURRENT_REQUESTS] Emby HTTP calls may
 * be in flight at the same time. Every repository wraps its actual API call in [withPermit],
 * so parallel home-row loading can never flood the server with unbounded requests.
 */
@Singleton
class NetworkRequestLimiter @Inject constructor() {

    private val semaphore = Semaphore(permits = MAX_CONCURRENT_REQUESTS)

    suspend fun <T> withPermit(block: suspend () -> T): T = semaphore.withPermit { block() }

    companion object {
        const val MAX_CONCURRENT_REQUESTS: Int = 4
    }
}
