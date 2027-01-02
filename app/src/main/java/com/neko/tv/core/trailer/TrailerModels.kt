package com.neko.tv.core.trailer

/** One YouTube search result normalized for the detail page trailer picker. */
data class TrailerVideo(
    val videoId: String,
    val title: String,
    val channelTitle: String = "",
    val thumbnailUrl: String? = null,
)

/** Playable muxed trailer stream returned by a stream resolver. */
data class TrailerStream(
    val url: String,
    val title: String = "",
    val qualityLabel: String? = null,
)

enum class TrailerError {
    NOT_CONFIGURED,
    AUTH,
    RATE_LIMIT,
    TIMEOUT,
    NETWORK,
    INVALID_RESPONSE,
    EMPTY,
    RESOLVE_FAILED,
}

sealed interface TrailerResult<out T> {
    data class Success<T>(val value: T) : TrailerResult<T>
    data class Failure(val error: TrailerError) : TrailerResult<Nothing>
}

interface TrailerRepository {
    suspend fun isConfigured(): Boolean

    suspend fun searchTrailers(query: String): TrailerResult<List<TrailerVideo>>

    suspend fun resolveStream(videoId: String): TrailerResult<TrailerStream>
}

/** Used by secondary/test constructors; behaves as an unconfigured provider with zero network. */
object NoOpTrailerRepository : TrailerRepository {
    override suspend fun isConfigured(): Boolean = false

    override suspend fun searchTrailers(query: String): TrailerResult<List<TrailerVideo>> =
        TrailerResult.Failure(TrailerError.NOT_CONFIGURED)

    override suspend fun resolveStream(videoId: String): TrailerResult<TrailerStream> =
        TrailerResult.Failure(TrailerError.NOT_CONFIGURED)
}

/**
 * Builds the YouTube search query for a title: Chinese titles append `预告片`, other titles append
 * `trailer`; the release year is included when known. Blank titles fall back to the original title.
 */
fun buildTrailerSearchQuery(
    title: String,
    originalTitle: String? = null,
    year: Int? = null,
): String {
    val base = title.trim().ifEmpty { originalTitle?.trim().orEmpty() }
    if (base.isEmpty()) return ""
    val suffix = if (containsCjk(base)) "预告片" else "trailer"
    return buildList {
        add(base)
        year?.let { add(it.toString()) }
        add(suffix)
    }.joinToString(" ")
}

private fun containsCjk(text: String): Boolean =
    text.any { ch -> ch in '\u3400'..'\u4DBF' || ch in '\u4E00'..'\u9FFF' }

/** Decodes the small set of HTML entities YouTube puts in snippet titles. */
fun unescapeYoutubeText(raw: String): String = raw
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&apos;", "'")
    .replace("&amp;", "&")
    .trim()
