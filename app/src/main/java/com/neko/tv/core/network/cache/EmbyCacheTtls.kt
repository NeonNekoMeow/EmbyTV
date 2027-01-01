package com.neko.tv.core.network.cache

/**
 * Global standard TTLs for in-memory Emby response caching. These values are part of the
 * project's server load protection rules: if a cached entry has not expired, screens must show
 * it directly and must not issue another request. Only an explicit user refresh or expiry may
 * trigger a re-fetch.
 */
object EmbyCacheTtls {
    /** Home rows: Resume / NextUp / Latest additions. */
    const val HOME_ROWS_SECONDS: Long = 60L

    /** Top-level media library Views. */
    const val LIBRARY_VIEWS_SECONDS: Long = 120L

    /** Item detail, season list and episode list. */
    const val DETAIL_SECONDS: Long = 60L

    /** First page of any paged list. */
    const val FIRST_PAGE_SECONDS: Long = 30L

    /** Server information (`/System/Info`). */
    const val SYSTEM_INFO_SECONDS: Long = 120L

    /** Library genre aggregation (`Items/Filters`). */
    const val LIBRARY_FILTERS_SECONDS: Long = 120L

    const val HOME_ROWS_MILLIS: Long = HOME_ROWS_SECONDS * 1_000L
    const val LIBRARY_VIEWS_MILLIS: Long = LIBRARY_VIEWS_SECONDS * 1_000L
    const val DETAIL_MILLIS: Long = DETAIL_SECONDS * 1_000L
    const val FIRST_PAGE_MILLIS: Long = FIRST_PAGE_SECONDS * 1_000L
    const val SYSTEM_INFO_MILLIS: Long = SYSTEM_INFO_SECONDS * 1_000L
    const val LIBRARY_FILTERS_MILLIS: Long = LIBRARY_FILTERS_SECONDS * 1_000L
}
