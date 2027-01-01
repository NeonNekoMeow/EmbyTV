package com.neko.tv.core.network

import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Qualifier for the TtlCache instance dedicated to external enrichment data. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.FIELD,
    AnnotationTarget.VALUE_PARAMETER,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY_GETTER,
)
annotation class ExternalCache

/**
 * Concurrency gate for third-party enrichment calls (TMDB, MDBList, OpenSubtitles). Kept separate
 * from [NetworkRequestLimiter] so slow or unreachable external hosts can never consume the four
 * Emby permits needed by home, detail, settings and playback reporting.
 */
@Singleton
class ExternalRequestLimiter @Inject constructor() {

    private val semaphore = Semaphore(permits = MAX_CONCURRENT_REQUESTS)

    suspend fun <T> withPermit(block: suspend () -> T): T = semaphore.withPermit { block() }

    companion object {
        const val MAX_CONCURRENT_REQUESTS: Int = 2
    }
}
