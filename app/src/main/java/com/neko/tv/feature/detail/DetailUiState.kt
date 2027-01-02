package com.neko.tv.feature.detail

import androidx.annotation.StringRes
import com.neko.tv.R
import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.DetailLoadError
import com.neko.tv.core.detail.EpisodeInfo
import com.neko.tv.core.detail.SeasonInfo
import com.neko.tv.core.mdblist.MdblistRatings
import com.neko.tv.core.tmdb.TmdbEpisode
import com.neko.tv.core.tmdb.TmdbMetadata
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.trailer.TrailerVideo
import com.neko.tv.core.trakt.TraktDetailData

/** On-demand YouTube trailer picker state; results are discarded when the item/dialog changes. */
data class TrailerDialogState(
    val visible: Boolean = false,
    val loading: Boolean = false,
    val results: List<TrailerVideo> = emptyList(),
    val resolvingVideoId: String? = null,
    @param:StringRes val errorRes: Int? = null,
)

/** One-shot play handoff consumed by the detail route after a trailer stream is resolved. */
data class TrailerPlayRequest(
    val id: Long,
    val streamUrl: String,
    val title: String,
)

data class DetailUiState(
    val itemId: String = "",
    val userId: String = "",
    val serverUrl: String = "",
    val item: DetailItem? = null,
    val isLoading: Boolean = false,
    val error: DetailLoadError? = null,
    val seasons: List<SeasonInfo> = emptyList(),
    val selectedSeasonId: String? = null,
    val episodes: List<EpisodeInfo> = emptyList(),
    val isEpisodesLoading: Boolean = false,
    val playedInFlight: Boolean = false,
    @param:StringRes val actionErrorRes: Int? = null,
    val dataVersionForFocus: Int = 0,
    // TMDB enrichment (null/empty when no key or lookup failed; never blocks Emby loading).
    val tmdb: TmdbMetadata? = null,
    val tmdbImageBase: String? = null,
    val tmdbSeasonEpisodes: Map<Int, TmdbEpisode> = emptyMap(),
    val mdblist: MdblistRatings? = null,
    // Recommendation library-resolution flow (on-demand only, never prefetched).
    val recommendationResolving: Boolean = false,
    @param:StringRes val recommendationMessageRes: Int? = null,
    val recommendationMessageSeq: Int = 0,
    val recommendationOpenItemId: String? = null,
    // Trakt enrichment/actions (all null/false when unconfigured/disconnected; never blocks Emby).
    val traktConnected: Boolean = false,
    val traktDetail: TraktDetailData? = null,
    val traktRecommendations: List<TmdbRecommendation> = emptyList(),
    val traktActionInFlight: Boolean = false,
    val traktRatingDialogVisible: Boolean = false,
    @param:StringRes val traktMessageRes: Int? = null,
    val traktMessageSeq: Int = 0,
    // On-demand YouTube trailer search/play flow (never prefetched).
    val trailerDialog: TrailerDialogState = TrailerDialogState(),
    val trailerPlayRequest: TrailerPlayRequest? = null,
)

@StringRes
internal fun detailErrorTextRes(error: DetailLoadError): Int = when (error) {
    DetailLoadError.Timeout -> R.string.detail_error_timeout
    DetailLoadError.Unreachable -> R.string.detail_error_unreachable
    DetailLoadError.TlsCertificate -> R.string.detail_error_tls_certificate
    DetailLoadError.Unauthorized -> R.string.detail_error_unauthorized
    DetailLoadError.ServerError -> R.string.detail_error_server
    DetailLoadError.InvalidResponse -> R.string.detail_error_invalid_response
    DetailLoadError.Unknown -> R.string.detail_error_unknown
}
