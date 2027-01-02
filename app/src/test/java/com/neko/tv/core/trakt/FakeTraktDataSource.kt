package com.neko.tv.core.trakt

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Shared JVM fake for Trakt scrobbler/settings tests; records calls without any network. */
class FakeTraktDataSource(
    var credentials: TraktClientCredentials = TraktClientCredentials("cid", "secret"),
    var connected: Boolean = true,
    var deviceCodeResult: TraktDeviceCodeResult = TraktDeviceCodeResult.NotConfigured,
    initialScrobbleEnabled: Boolean = true,
) : TraktDataSource {
    val pollResults = ArrayDeque<TraktTokenPollResult>()
    val deviceCodeRequests = mutableListOf<Unit>()
    val pollRequests = mutableListOf<String>()
    val scrobbles = mutableListOf<Triple<TraktScrobbleAction, TraktMedia, Double>>()
    var scrobbleResult: TraktScrobbleResult = TraktScrobbleResult.SUCCESS
    var scrobbleDelayMs: Long = 0L
    var scrobbleError: Throwable? = null
    var disconnectCalls = 0
    var lastDisconnectRevoke: Boolean? = null
    val enabledState = MutableStateFlow(initialScrobbleEnabled)
    var accountResult: TraktAccount? = null
    var statsResult: TraktStats? = null
    var playbackEntries: List<TraktEntry>? = null
    var watchlistEntries: List<TraktEntry>? = null
    var playbackFetchCalls = 0
    var watchlistFetchCalls = 0
    var playbackForceRefreshCalls = 0
    var watchlistForceRefreshCalls = 0
    var trendingEntries: List<TraktEntry>? = null
    var recommendedEntries: List<TraktEntry>? = null
    var trendingCalls = 0
    var recommendedCalls = 0
    var calendarEntries: List<TraktEntry>? = null
    var listsResult: List<TraktListSummary>? = null
    var listItemsResult: List<TraktEntry>? = null
    var detailData: TraktDetailData? = null
    var watchlistResult: Boolean = true
    var collectionResult: Boolean = true
    var watchedResult: Boolean = true
    var ratingResult: Boolean = true
    var accountCalls = 0
    val watchlistCalls = mutableListOf<Pair<TraktDetailTarget, Boolean>>()
    val collectionCalls = mutableListOf<Pair<TraktDetailTarget, Boolean>>()
    val watchedCalls = mutableListOf<Pair<TraktDetailTarget, Boolean>>()
    val ratingCalls = mutableListOf<Pair<TraktDetailTarget, Int?>>()

    override fun credentials(): TraktClientCredentials = credentials

    override suspend fun storedSession(): TraktStoredSession? = null

    override suspend fun isConnected(): Boolean = connected

    override suspend fun requestDeviceCode(): TraktDeviceCodeResult {
        deviceCodeRequests += Unit
        return deviceCodeResult
    }

    override suspend fun pollDeviceToken(deviceCode: String): TraktTokenPollResult {
        pollRequests += deviceCode
        return pollResults.removeFirstOrNull() ?: TraktTokenPollResult.Pending
    }

    override suspend fun refreshAccessToken(force: Boolean): TraktTokenResult =
        if (connected) TraktTokenResult.Success("token") else TraktTokenResult.NotConnected

    override suspend fun disconnect(revoke: Boolean) {
        disconnectCalls += 1
        lastDisconnectRevoke = revoke
        connected = false
    }

    override suspend fun scrobble(
        action: TraktScrobbleAction,
        media: TraktMedia,
        progress: Double,
    ): TraktScrobbleResult {
        if (scrobbleDelayMs > 0L) delay(scrobbleDelayMs)
        scrobbleError?.let { throw it }
        scrobbles += Triple(action, media, progress)
        return scrobbleResult
    }

    override val scrobbleEnabled: Flow<Boolean> = enabledState

    override suspend fun setScrobbleEnabled(enabled: Boolean) {
        enabledState.value = enabled
    }

    override suspend fun fetchAccount(forceRefresh: Boolean): TraktAccount? {
        accountCalls += 1
        return accountResult
    }

    override suspend fun fetchStats(forceRefresh: Boolean): TraktStats? = statsResult

    override suspend fun fetchPlaybackEntries(forceRefresh: Boolean): List<TraktEntry>? {
        playbackFetchCalls += 1
        if (forceRefresh) playbackForceRefreshCalls += 1
        return playbackEntries
    }

    override suspend fun fetchWatchlistEntries(forceRefresh: Boolean): List<TraktEntry>? {
        watchlistFetchCalls += 1
        if (forceRefresh) watchlistForceRefreshCalls += 1
        return watchlistEntries
    }

    override suspend fun fetchTrendingEntries(forceRefresh: Boolean): List<TraktEntry>? {
        trendingCalls += 1
        return trendingEntries
    }

    override suspend fun fetchRecommendedEntries(forceRefresh: Boolean): List<TraktEntry>? {
        recommendedCalls += 1
        return recommendedEntries
    }

    override suspend fun fetchCalendarEntries(forceRefresh: Boolean): List<TraktEntry>? = calendarEntries

    override suspend fun fetchLists(forceRefresh: Boolean): List<TraktListSummary>? = listsResult

    override suspend fun fetchListItems(
        listSlug: String,
        forceRefresh: Boolean,
    ): List<TraktEntry>? = listItemsResult

    override suspend fun fetchDetailData(target: TraktDetailTarget): TraktDetailData? = detailData

    override suspend fun setWatchlist(target: TraktDetailTarget, enabled: Boolean): Boolean {
        watchlistCalls += target to enabled
        return watchlistResult
    }

    override suspend fun setCollection(target: TraktDetailTarget, enabled: Boolean): Boolean {
        collectionCalls += target to enabled
        return collectionResult
    }

    override suspend fun setWatched(target: TraktDetailTarget, watched: Boolean): Boolean {
        watchedCalls += target to watched
        return watchedResult
    }

    override suspend fun setRating(target: TraktDetailTarget, rating: Int?): Boolean {
        ratingCalls += target to rating
        return ratingResult
    }
}
