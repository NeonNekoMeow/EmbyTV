package com.neko.tv.core.skip

/** Segment types this app offers to skip. Recap/preview are intentionally ignored. */
enum class SkipSegmentKind {
    INTRO,
    CREDITS,
}

/**
 * One skip interval in media time. [endMs] is null only for credits that run to the end of the
 * release; otherwise both bounds are non-negative milliseconds.
 */
data class SkipSegment(
    val id: String,
    val kind: SkipSegmentKind,
    val startMs: Long,
    val endMs: Long?,
)

enum class SkipMediaIdType {
    TVDB,
    TMDB,
    IMDB,
}

/** Exactly one external media id; IntroDB resolves it server-side. */
data class SkipMediaId(
    val type: SkipMediaIdType,
    val value: String,
)

/**
 * Read-only lookup request. For episodes [mediaId] identifies the series (not the episode),
 * while season/episode/episodeTitle identify the episode.
 */
data class SkipLookupRequest(
    val mediaId: SkipMediaId,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val episodeTitle: String? = null,
    val durationMs: Long = 0L,
) {
    val isEpisode: Boolean get() = seasonNumber != null && episodeNumber != null

    /** Bounded cache key; never contains titles, tokens or server information. */
    fun cacheKey(): String {
        val durationBucket = if (durationMs > 0L) (durationMs / 60_000L).toString() else "u"
        return buildString {
            append(mediaId.type.name.lowercase())
            append(':')
            append(mediaId.value)
            append(':')
            append(seasonNumber?.toString().orEmpty())
            append(':')
            append(episodeNumber?.toString().orEmpty())
            append(':')
            append(durationBucket)
        }
    }
}

sealed interface SkipLookupResult {
    data class Success(val segments: List<SkipSegment>) : SkipLookupResult
    data object NoData : SkipLookupResult
    data object Failure : SkipLookupResult
}

/** Online intro/credits timestamp source. Implementations must never block playback. */
interface SkipSegmentSource {
    suspend fun lookup(request: SkipLookupRequest): SkipLookupResult
}

object NoOpSkipSegmentSource : SkipSegmentSource {
    override suspend fun lookup(request: SkipLookupRequest): SkipLookupResult = SkipLookupResult.NoData
}

/** Pure mapping from Emby provider ids + episode coordinates to one IntroDB-addressed id. */
object SkipLookupRequestFactory {
    private val imdbPattern = Regex("^tt[0-9]{7,8}$")

    fun create(
        isEpisode: Boolean,
        providerIds: Map<String, String>,
        seasonNumber: Int?,
        episodeNumber: Int?,
        episodeTitle: String?,
        durationMs: Long,
    ): SkipLookupRequest? {
        val id = pickMediaId(providerIds) ?: return null
        if (!isEpisode) {
            return SkipLookupRequest(
                mediaId = id,
                durationMs = durationMs.coerceAtLeast(0L),
            )
        }
        val season = seasonNumber?.takeIf { it >= 0 } ?: return null
        val episode = episodeNumber?.takeIf { it >= 0 } ?: return null
        return SkipLookupRequest(
            mediaId = id,
            seasonNumber = season,
            episodeNumber = episode,
            episodeTitle = episodeTitle?.trim()?.takeIf { it.isNotEmpty() }?.take(200),
            durationMs = durationMs.coerceAtLeast(0L),
        )
    }

    /** Priority TVDB > TMDB > IMDb; only valid values are returned. */
    fun pickMediaId(providerIds: Map<String, String>): SkipMediaId? {
        val normalized = providerIds.entries
            .mapNotNull { (key, value) -> key.trim().lowercase() to value.trim() }
            .toMap()
        normalized.firstNotNullOfOrNull { (key, value) ->
            if (key == "tvdb" || key == "thetvdb") {
                value.toLongOrNull()?.takeIf { it in 1L..100_000_000L }?.let {
                    SkipMediaId(SkipMediaIdType.TVDB, it.toString())
                }
            } else {
                null
            }
        }?.let { return it }
        normalized.firstNotNullOfOrNull { (key, value) ->
            if (key == "tmdb" || key == "themoviedb") {
                value.toIntOrNull()?.takeIf { it in 1..10_000_000 }?.let {
                    SkipMediaId(SkipMediaIdType.TMDB, it.toString())
                }
            } else {
                null
            }
        }?.let { return it }
        return normalized.firstNotNullOfOrNull { (key, value) ->
            if (key == "imdb" && imdbPattern.matches(value)) {
                SkipMediaId(SkipMediaIdType.IMDB, value)
            } else {
                null
            }
        }
    }
}
