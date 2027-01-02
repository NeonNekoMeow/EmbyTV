package com.neko.tv.core.network.cache

import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class EmbyHomeCache

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class EmbyDetailCache

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class EmbyLibraryCache

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class EmbyMetadataCache

/**
 * Process-wide Emby in-memory cache split into four independent [TtlCache] partitions so one
 * domain's traffic can never evict another domain's entries:
 * - [home]: home rows (`home:...`), 80 entries
 * - [detail]: item detail, seasons, episodes, recommendation matches, 120 entries
 * - [library]: paged library grids, genres, history and favorites, 120 entries
 * - [metadata]: server info, public login data, settings, 40 entries
 *
 * Logout and rejected-token cleanup clear every partition through [clearAll]; a home refresh
 * only invalidates the current user's keys inside [home].
 */
@Singleton
class EmbyMemoryCaches(
    val home: TtlCache<String, Any>,
    val detail: TtlCache<String, Any>,
    val library: TtlCache<String, Any>,
    val metadata: TtlCache<String, Any>,
) {
    constructor(
        homeMaxEntries: Int = HOME_MAX_ENTRIES,
        detailMaxEntries: Int = DETAIL_MAX_ENTRIES,
        libraryMaxEntries: Int = LIBRARY_MAX_ENTRIES,
        metadataMaxEntries: Int = METADATA_MAX_ENTRIES,
        clock: () -> Long = { System.nanoTime() / 1_000_000L },
    ) : this(
        home = TtlCache(homeMaxEntries, clock),
        detail = TtlCache(detailMaxEntries, clock),
        library = TtlCache(libraryMaxEntries, clock),
        metadata = TtlCache(metadataMaxEntries, clock),
    )

    val partitions: List<TtlCache<String, Any>> = listOf(home, detail, library, metadata)

    /** Clears every partition; equivalent to the former single shared `TtlCache.clear()`. */
    fun clearAll() {
        partitions.forEach { it.clear() }
    }

    companion object {
        const val HOME_MAX_ENTRIES: Int = 80
        const val DETAIL_MAX_ENTRIES: Int = 120
        const val LIBRARY_MAX_ENTRIES: Int = 120
        const val METADATA_MAX_ENTRIES: Int = 40

        /** Test seam: expose one [TtlCache] through every partition when callers expect one store. */
        fun shared(cache: TtlCache<String, Any>): EmbyMemoryCaches =
            EmbyMemoryCaches(home = cache, detail = cache, library = cache, metadata = cache)
    }
}
