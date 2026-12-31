package com.neko.tv.core.mdblist

import kotlinx.serialization.Serializable

/** Aggregated ratings resolved from MDBList (one optional value per fixed source). */
data class MdblistRatings(
    val imdb: Double? = null,
    val tmdb: Double? = null,
    val rottenTomatoes: Double? = null,
    val metacritic: Double? = null,
) {
    val hasAny: Boolean
        get() = listOfNotNull(imdb, tmdb, rottenTomatoes, metacritic).any { it > 0.0 }
}

@Serializable
data class MdblistResponseDto(
    val ratings: List<MdblistRatingDto> = emptyList(),
)

@Serializable
data class MdblistRatingDto(
    val source: String = "",
    val value: Double? = null,
    val score: Double? = null,
)

/** Normalizes a MDBList source token to one of the four supported rating families. */
fun normalizeMdblistSource(raw: String): String? {
    val source = raw.trim().lowercase()
    return when {
        source.isEmpty() -> null
        source == "imdb" -> "imdb"
        source == "tmdb" || source == "themoviedb" || source == "the_movie_db" -> "tmdb"
        source.contains("tomato") || source == "rt" || source == "rotten_tomatoes" -> "tomatoes"
        source.contains("metacritic") || source == "mc" -> "metacritic"
        else -> null
    }
}

private fun tenPointRating(rating: MdblistRatingDto): Double? {
    val value = rating.value?.takeIf { it.isFinite() && it > 0.0 && it <= 10.0 }
    if (value != null) return value
    val score = rating.score?.takeIf { it.isFinite() && it > 0.0 && it <= 100.0 }
    return score?.div(10.0)?.takeIf { it > 0.0 && it <= 10.0 }
}

private fun percentRating(rating: MdblistRatingDto): Double? {
    val value = rating.value?.takeIf { it.isFinite() && it > 0.0 && it <= 100.0 }
    if (value != null) return value
    return rating.score?.takeIf { it.isFinite() && it > 0.0 && it <= 100.0 }
}

/**
 * Pure MDBList DTO -> four-source mapping. Each source is extracted independently; missing or
 * invalid (zero/negative/out-of-range) values stay null so the UI hides the whole source.
 */
fun mapMdblistRatings(dto: MdblistResponseDto?): MdblistRatings {
    var imdb: Double? = null
    var tmdb: Double? = null
    var tomatoes: Double? = null
    var metacritic: Double? = null
    dto?.ratings.orEmpty().forEach { rating ->
        when (normalizeMdblistSource(rating.source)) {
            "imdb" -> if (imdb == null) imdb = tenPointRating(rating)
            "tmdb" -> if (tmdb == null) tmdb = tenPointRating(rating)
            "tomatoes" -> if (tomatoes == null) tomatoes = percentRating(rating)
            "metacritic" -> if (metacritic == null) metacritic = percentRating(rating)
        }
    }
    return MdblistRatings(
        imdb = imdb,
        tmdb = tmdb,
        rottenTomatoes = tomatoes,
        metacritic = metacritic,
    )
}
