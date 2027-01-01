package com.neko.tv.core.detail

import com.neko.tv.core.tmdb.TmdbRecommendation
import java.util.Locale

/** Emby library candidate used to resolve a TMDB recommendation (pure, network-free). */
data class LibraryRecommendationCandidate(
    val id: String,
    val name: String,
    val type: String,
    val productionYear: Int? = null,
    val originalTitle: String? = null,
)

/**
 * Pure title/year matching used as the fallback when Emby's provider-id lookup returns nothing.
 * Candidates must have the expected Emby type, not be excluded, share the (normalized) title or
 * original title, and have a production year within +-1 when both sides provide one.
 */
object RecommendationMatcher {

    fun expectedItemType(mediaType: String): String =
        if (mediaType.equals("tv", ignoreCase = true)) "Series" else "Movie"

    fun normalizeTitle(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

    fun selectBestMatch(
        candidates: List<LibraryRecommendationCandidate>,
        recommendation: TmdbRecommendation,
        excludeIds: Set<String> = emptySet(),
    ): String? {
        val expectedType = expectedItemType(recommendation.mediaType)
        val targetTitle = normalizeTitle(recommendation.title)
        val targetOriginal = recommendation.originalTitle?.let(::normalizeTitle)?.takeIf { it.isNotEmpty() }
        if (targetTitle.isEmpty() && targetOriginal == null) return null
        var bestId: String? = null
        var bestScore = Int.MIN_VALUE
        for (candidate in candidates) {
            if (candidate.id.isBlank() || candidate.id in excludeIds) continue
            if (!candidate.type.equals(expectedType, ignoreCase = true)) continue
            val name = normalizeTitle(candidate.name)
            val original = candidate.originalTitle?.let(::normalizeTitle)?.takeIf { it.isNotEmpty() }
            val titleScore = when {
                targetTitle.isNotEmpty() && name == targetTitle -> 4
                targetOriginal != null && name == targetOriginal -> 3
                targetOriginal != null && original == targetOriginal -> 3
                targetTitle.isNotEmpty() && original == targetTitle -> 2
                else -> 0
            }
            if (titleScore == 0) continue
            val yearScore = when {
                recommendation.year == null || candidate.productionYear == null -> 0
                recommendation.year == candidate.productionYear -> 2
                kotlin.math.abs(recommendation.year - candidate.productionYear) <= 1 -> 1
                else -> continue
            }
            val score = titleScore + yearScore
            if (score > bestScore) {
                bestScore = score
                bestId = candidate.id
            }
        }
        return bestId
    }
}
