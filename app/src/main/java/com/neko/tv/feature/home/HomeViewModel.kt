package com.neko.tv.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.detail.DetailResult
import com.neko.tv.core.home.HomeItem
import com.neko.tv.core.home.HomeLoadError
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.home.HomeResult
import com.neko.tv.core.home.LibraryView
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.tmdb.tmdbArtworkTarget
import com.neko.tv.core.trakt.NoOpTraktDataSource
import com.neko.tv.core.trakt.TRAKT_HERO_DEFAULT_LIMIT
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktEntry
import com.neko.tv.core.trakt.mixTraktHeroEntries
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Home state holder for the Stage 3 authenticated home page.
 *
 * Server-load protections:
 * - every fetch goes through [HomeRepository] (TtlCache + NetworkRequestLimiter/Semaphore(4))
 * - `loadHome()` is single-flight and cache hits never re-request
 * - only the first 5 libraries load on first screen; later libraries load on visibility
 * - `refresh()` has a 3-second click cooldown and an in-flight lock and only invalidates the
 *   signed-in user's exact `home:` cache keys
 * - failures are never auto-retried; retry is an explicit user action
 */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    private val homeRepository: HomeRepository,
    private val clock: MonotonicClock,
    private val focusMemoryStore: FocusMemoryStore,
    private val settingsStore: com.neko.tv.core.settings.SettingsStore,
    private val detailRepository: DetailRepository,
    private val tmdb: com.neko.tv.core.tmdb.TmdbDataSource = com.neko.tv.core.tmdb.NoOpTmdbDataSource,
    private val trakt: TraktDataSource = NoOpTraktDataSource,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val artworkLoader by lazy {
        com.neko.tv.core.tmdb.TmdbArtworkLoader(tmdb, viewModelScope) { artwork ->
            _uiState.update {
                it.copy(tmdbArtworkBaseUrl = artwork.baseUrl, tmdbImages = artwork.images)
            }
        }
    }

    /** Called by a visible home card; resolves TMDB artwork once, fallback stays Emby. */
    fun onCardVisible(mediaType: String, tmdbId: Int) {
        artworkLoader.request(mediaType, tmdbId)
    }

    private val logoutInFlight = AtomicBoolean(false)
    private val heroPlayInFlight = AtomicBoolean(false)
    private val requestInFlight = AtomicBoolean(false)
    private val heroSeriesInFlight = HashSet<String>()
    private val heroSeriesFailed = HashSet<String>()
    private var traktHeroJob: Job? = null
    private var traktHeroAttemptKey: String? = null

    @Volatile
    private var lastRefreshAcceptedAt: Long? = null

    private var homeGeneration: Int = 0

    private var libraries: List<LibraryView> = emptyList()
    private var resumeItems: List<HomeItem> = emptyList()
    private var nextUpItems: List<HomeItem> = emptyList()
    private val latestItems = LinkedHashMap<String, List<HomeItem>>()
    private val latestLoadedIds = LinkedHashSet<String>()
    private val latestFailedIds = LinkedHashSet<String>()
    private val latestLoadingIds = LinkedHashSet<String>()
    // Visibility events arriving while a first-screen load/refresh holds requestInFlight are
    // queued here and dispatched once that round finishes, so a placeholder never stays stuck.
    private val pendingVisibleLibraryIds = LinkedHashSet<String>()

    init {
        viewModelScope.launch {
            sessionManager.authState.collect { state ->
                if (state is AuthState.Authenticated) {
                    val session = state.session
                    val previous = _uiState.value
                    if (previous.userId.isNotBlank() &&
                        (previous.userId != session.userId || previous.serverUrl != session.serverUrl)
                    ) {
                        heroSeriesInFlight.clear()
                        heroSeriesFailed.clear()
                        traktHeroJob?.cancel()
                        traktHeroJob = null
                        traktHeroAttemptKey = null
                        _uiState.update {
                            it.copy(heroSeriesMetadata = emptyMap(), traktHeroCandidates = emptyList())
                        }
                    }
                    _uiState.update {
                        it.copy(
                            serverName = session.serverName.ifBlank { session.serverUrl },
                            serverUrl = session.serverUrl,
                            userName = session.userName,
                            userId = session.userId,
                        )
                    }
                    focusMemoryStore.homeFocus(session.userId)?.let { focus ->
                        _uiState.update {
                            it.copy(
                                focusedRowKey = focus.rowKey,
                                focusedItemId = focus.itemId,
                                focusedItemIndex = focus.index,
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Loads the home screen snapshot. Repeated calls while a request round is in flight are
     * ignored; within TTL all underlying repository calls are served from [HomeRepository]'s
     * cache without touching the network.
     */
    fun loadHome() {
        val session = currentSession() ?: return
        if (!requestInFlight.compareAndSet(false, true)) return

        val userId = session.userId
        val hadContent = _uiState.value.rows.isNotEmpty()
        val hasCache = homeRepository.hasFirstScreenCache(userId)
        if (!hadContent && !hasCache) {
            _uiState.update { it.copy(isLoading = true, error = null, notice = null) }
        }
        val previouslyLoaded = if (hadContent) latestLoadedIds.toSet() else emptySet()

        viewModelScope.launch {
            try {
                val fetch = fetchHome(userId, previouslyLoaded)
                applyLoadResult(fetch, hadContent = hadContent)
                if (_uiState.value.error == null) {
                    ensureTraktHero(userId, session.serverUrl, force = false)
                }
            } finally {
                requestInFlight.set(false)
                drainPendingVisibleLibraries()
            }
        }
    }

    /** Explicit manual retry from the error state; never called automatically. */
    fun retry() {
        loadHome()
    }

    /**
     * Explicit refresh from the top bar:
     * - ignored while a refresh/load is in flight
     * - ignored for 3 seconds after an accepted refresh (monotonic clock, injectable in tests)
     * - clears only this user's home cache keys, then reloads the first screen
     * - on failure keeps existing rows and shows a non-blocking notice without stealing focus
     */
    fun refresh() {
        if (_uiState.value.isRefreshing) return
        val now = clock.nowMillis()
        val lastAccepted = lastRefreshAcceptedAt
        if (lastAccepted != null && now - lastAccepted < REFRESH_COOLDOWN_MILLIS) return

        val session = currentSession() ?: return
        if (!requestInFlight.compareAndSet(false, true)) return

        lastRefreshAcceptedAt = now
        homeGeneration += 1
        val userId = session.userId
        val hadContent = _uiState.value.rows.isNotEmpty()

        // Exact invalidation of this user's home rows only; unrelated caches stay intact.
        homeRepository.invalidateHomeCache(userId)
        latestLoadingIds.clear()
        _uiState.update {
            it.copy(
                isRefreshing = true,
                notice = null,
                error = if (hadContent) null else it.error,
                latestLoadingIds = emptySet(),
            )
        }

        viewModelScope.launch {
            try {
                val fetch = fetchHome(userId, previouslyLoadedIds = emptySet())
                val allSucceeded = fetch.viewsResult is HomeResult.Success &&
                    fetch.resumeResult is HomeResult.Success &&
                    fetch.nextUpResult is HomeResult.Success &&
                    fetch.firstScreenLibraryIds.all { fetch.latestResults[it] is HomeResult.Success }

                if (allSucceeded) {
                    applyRefreshSuccess(fetch, hadContent = hadContent)
                } else if (hadContent) {
                    _uiState.update {
                        it.copy(
                            isRefreshing = false,
                            isLoading = false,
                            notice = HomeNotice.REFRESH_FAILED,
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isRefreshing = false,
                            isLoading = false,
                            notice = null,
                            error = firstFailure(fetch) ?: HomeLoadError.Unknown,
                        )
                    }
                }
                if (_uiState.value.error == null) {
                    ensureTraktHero(userId, session.serverUrl, force = true)
                }
            } finally {
                _uiState.update { it.copy(isRefreshing = false) }
                requestInFlight.set(false)
                drainPendingVisibleLibraries()
            }
        }
    }

    /**
     * Called by a lazy placeholder row when it becomes visible. Libraries within the first five
     * are always loaded on the first screen and are ignored here; duplicate triggers while a
     * library is loading or already loaded/failed are ignored.
     */
    fun onLatestLibraryVisible(libraryId: String) {
        val state = _uiState.value
        val userId = state.userId
        if (userId.isBlank()) return
        if (requestInFlight.get()) {
            synchronized(pendingVisibleLibraryIds) { pendingVisibleLibraryIds += libraryId }
            return
        }

        val libraryIndex = libraries.indexOfFirst { it.id == libraryId }
        if (libraryIndex < FIRST_SCREEN_LIBRARY_LIMIT) return
        if (libraryId in latestLoadedIds || libraryId in latestFailedIds || libraryId in latestLoadingIds) {
            return
        }

        latestLoadingIds += libraryId
        _uiState.update { it.copy(latestLoadingIds = latestLoadingIds.toSet()) }
        val generation = homeGeneration

        viewModelScope.launch {
            val result = homeRepository.getLatestItems(userId, libraryId)
            // A refresh (or account change) superseded this request; drop the stale result and
            // release the loading id so this library can be requested again in the new generation.
            if (generation != homeGeneration || _uiState.value.userId != userId) {
                latestLoadingIds -= libraryId
                _uiState.update { it.copy(latestLoadingIds = latestLoadingIds.toSet()) }
                return@launch
            }

            latestLoadingIds -= libraryId
            when (result) {
                is HomeResult.Success -> {
                    latestItems[libraryId] = result.value
                    latestLoadedIds += libraryId
                    latestFailedIds -= libraryId
                }
                is HomeResult.Failure -> {
                    latestFailedIds += libraryId
                }
            }
            _uiState.update {
                it.copy(
                    rows = buildRows(),
                    latestLoadingIds = latestLoadingIds.toSet(),
                )
            }
        }
    }

    /** Dispatches visibility events that were deferred while the first screen was loading. */
    private fun drainPendingVisibleLibraries() {
        if (requestInFlight.get()) return
        val pending = synchronized(pendingVisibleLibraryIds) {
            val copy = pendingVisibleLibraryIds.toList()
            pendingVisibleLibraryIds.clear()
            copy
        }
        if (pending.isEmpty()) return
        if (_uiState.value.error != null || libraries.size <= FIRST_SCREEN_LIBRARY_LIMIT) return
        pending.forEach(::onLatestLibraryVisible)
    }

    // Last focus position reported by the UI. Kept outside uiState on purpose: D-pad focus moves
    // happen many times per second and must not invalidate the whole home composition / rows flow.
    private var lastFocusedRowKey: String? = null
    private var lastFocusedItemId: String? = null
    private var lastFocusedItemIndex: Int = -1

    /** Remembers the last focused card so returning to home restores it without stealing focus. */
    fun onItemFocused(rowKey: String, itemId: String, index: Int) {
        if (lastFocusedRowKey == rowKey &&
            lastFocusedItemId == itemId &&
            lastFocusedItemIndex == index
        ) {
            return
        }
        lastFocusedRowKey = rowKey
        lastFocusedItemId = itemId
        lastFocusedItemIndex = index
        val userId = _uiState.value.userId
        if (userId.isNotBlank()) {
            focusMemoryStore.saveHomeFocus(
                userId,
                FocusMemoryStore.RowFocus(rowKey, itemId, index),
            )
        }
    }

    /**
     * Lazily fills the metadata of an episode-derived hero series. Only the currently displayed
     * hero triggers this, each series is requested at most once until a failure is remembered,
     * and the shared 60s detail cache deduplicates with the detail page. Failures stay hidden.
     */
    fun onHeroSeriesVisible(seriesId: String) {
        val state = _uiState.value
        val userId = state.userId
        if (userId.isBlank() || seriesId.isBlank()) return
        if (seriesId in state.heroSeriesMetadata || seriesId in heroSeriesFailed) return
        if (!heroSeriesInFlight.add(seriesId)) return
        viewModelScope.launch {
            try {
                when (val result = detailRepository.getItem(userId, seriesId)) {
                    is DetailResult.Success -> {
                        if (_uiState.value.userId != userId) return@launch
                        val metadata = seriesHeroMetadata(result.value)
                        if (metadata == null) {
                            heroSeriesFailed += seriesId
                            return@launch
                        }
                        _uiState.update {
                            it.copy(heroSeriesMetadata = it.heroSeriesMetadata + (seriesId to metadata))
                        }
                    }
                    is DetailResult.Failure -> {
                        if (_uiState.value.userId == userId) heroSeriesFailed += seriesId
                    }
                }
            } finally {
                heroSeriesInFlight -= seriesId
            }
        }
    }

    /**
     * Hero play CTA. Movies and episode-derived heroes (playItemId is already an episode) launch
     * immediately. A Series hero whose play target is still the series id resolves a concrete
     * episode first (in-progress, else first unplayed, else first) via the shared 60s series
     * episode cache; when resolution fails it opens the detail page instead of playing a Series
     * id (which PlaybackInfo answers with no media sources).
     */
    fun playHero(
        candidate: HomeHeroCandidate,
        onPlay: (String) -> Unit,
        onOpenDetail: () -> Unit,
    ) {
        if (!candidate.needsEpisodeResolution()) {
            onPlay(candidate.playItemId)
            return
        }
        val userId = _uiState.value.userId
        val seriesId = candidate.item.id
        if (seriesId.isBlank()) {
            onOpenDetail()
            return
        }
        if (userId.isBlank()) return
        if (!heroPlayInFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val episode = when (val result = detailRepository.getSeriesEpisodes(userId, seriesId)) {
                    is DetailResult.Success -> pickHeroPlayEpisode(result.value)
                    is DetailResult.Failure -> null
                }
                if (_uiState.value.userId != userId) return@launch
                if (episode != null) {
                    onPlay(episode.id)
                } else {
                    onOpenDetail()
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                if (_uiState.value.userId == userId) onOpenDetail()
            } finally {
                heroPlayInFlight.set(false)
            }
        }
    }

    private fun seriesHeroMetadata(detail: DetailItem): HomeItem? {
        if (!detail.isSeries) return null
        val artwork = tmdbArtworkTarget("Series", detail.providerIds)
        return HomeItem(
            id = detail.id,
            name = detail.name,
            type = "Series",
            overview = detail.overview?.takeIf { it.isNotBlank() },
            communityRating = detail.communityRating,
            productionYear = detail.productionYear,
            genres = detail.genres,
            originalTitle = detail.originalTitle?.takeIf { it.isNotBlank() },
            runTimeTicks = detail.runTimeTicks.coerceAtLeast(0L),
            tmdbId = artwork?.second,
            tmdbMediaType = artwork?.first,
        )
    }

    private fun ensureTraktHero(userId: String, serverUrl: String, force: Boolean) {
        if (userId.isBlank()) return
        val key = "$userId|$serverUrl"
        if (!force && traktHeroAttemptKey == key) return
        traktHeroJob?.cancel()
        traktHeroAttemptKey = key
        traktHeroJob = viewModelScope.launch {
            val candidates = try {
                loadTraktHeroCandidates(userId)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
            if (_uiState.value.userId != userId || _uiState.value.serverUrl != serverUrl) return@launch
            // null means every Trakt source failed: keep any previous Trakt hero until a refresh.
            if (candidates != null) {
                _uiState.update { it.copy(traktHeroCandidates = candidates) }
            }
        }
    }

    private suspend fun loadTraktHeroCandidates(userId: String): List<HomeHeroCandidate>? {
        val configured = try {
            trakt.credentials().isConfigured
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            false
        }
        if (!configured) return emptyList()
        val connected = try {
            trakt.isConnected()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            false
        }
        if (!connected) return emptyList()

        val (personalized, trending) = coroutineScope {
            val recommendedDeferred = async { traktEntriesOrNull { trakt.fetchRecommendedEntries() } }
            val trendingDeferred = async { traktEntriesOrNull { trakt.fetchTrendingEntries() } }
            recommendedDeferred.await() to trendingDeferred.await()
        }
        if (personalized == null && trending == null) return null
        val mixed = mixTraktHeroEntries(personalized, trending, TRAKT_HERO_DEFAULT_LIMIT)
        if (mixed.isEmpty()) {
            // Both sources answered with nothing -> fall back to rows. A partial failure with no
            // fresh entries keeps the previously resolved Trakt hero instead of flickering.
            return if (personalized == null || trending == null) null else emptyList()
        }

        val rows = _uiState.value.rows.flatMap { it.items }
        val rowById = rows
            .filter { it.isHeroResolvableType() }
            .associateBy { it.id }
        val rowByTmdb = rows.mapNotNull { item ->
            if (!item.isHeroResolvableType()) return@mapNotNull null
            val tmdbId = item.tmdbId?.takeIf { it > 0 } ?: return@mapNotNull null
            val mediaType = item.tmdbMediaType?.lowercase()?.takeIf { it == "movie" || it == "tv" }
                ?: return@mapNotNull null
            (mediaType to tmdbId) to item
        }.toMap()

        return coroutineScope {
            mixed.map { entry ->
                async { resolveTraktHeroEntry(userId, entry, rowById, rowByTmdb) }
            }.awaitAll().filterNotNull()
        }
    }

    private suspend fun traktEntriesOrNull(load: suspend () -> List<TraktEntry>?): List<TraktEntry>? =
        try {
            load()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }

    private suspend fun resolveTraktHeroEntry(
        userId: String,
        entry: TraktEntry,
        rowById: Map<String, HomeItem>,
        rowByTmdb: Map<Pair<String, Int>, HomeItem>,
    ): HomeHeroCandidate? {
        val media = entry.media
        val mediaType = when (media.type) {
            TraktContentType.MOVIE -> "movie"
            TraktContentType.SHOW -> "tv"
            TraktContentType.EPISODE -> return null
        }
        val tmdbId = media.ids.tmdb?.takeIf { it > 0 }
        val title = media.title.trim()
        if (tmdbId == null && title.isEmpty()) return null
        if (tmdbId != null) {
            rowByTmdb[mediaType to tmdbId]?.let { item ->
                return HomeHeroCandidate(item = item, playItemId = item.id)
            }
        }
        val recommendation = TmdbRecommendation(
            tmdbId = tmdbId ?: 0,
            mediaType = mediaType,
            title = title,
            year = media.year,
            overview = media.overview,
            rating = media.rating,
        )
        val matchedId = try {
            when (val result = detailRepository.findLibraryItemForRecommendation(userId, recommendation)) {
                is DetailResult.Success -> result.value
                is DetailResult.Failure -> null
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        } ?: return null
        val item = rowById[matchedId] ?: loadHeroHomeItem(userId, matchedId)
        return item?.let { HomeHeroCandidate(item = it, playItemId = it.id) }
    }

    private suspend fun loadHeroHomeItem(userId: String, itemId: String): HomeItem? =
        try {
            when (val result = detailRepository.getItem(userId, itemId)) {
                is DetailResult.Success -> result.value.toHeroHomeItem()
                is DetailResult.Failure -> null
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }

    private fun HomeItem.isHeroResolvableType(): Boolean =
        type.equals("Movie", ignoreCase = true) || type.equals("Series", ignoreCase = true)

    private fun DetailItem.toHeroHomeItem(): HomeItem? {
        if (id.isBlank()) return null
        val artwork = tmdbArtworkTarget(type, providerIds)
        return HomeItem(
            id = id,
            name = name,
            type = type,
            overview = overview?.takeIf { it.isNotBlank() },
            runTimeTicks = runTimeTicks.coerceAtLeast(0L),
            playbackPositionTicks = userData.playbackPositionTicks.coerceAtLeast(0L),
            imageTag = imageTag,
            backdropTag = backdropTag,
            logoTag = logoTag,
            primaryImageAspectRatio = primaryImageAspectRatio,
            isPlayed = userData.played,
            communityRating = communityRating,
            productionYear = productionYear,
            genres = genres,
            originalTitle = originalTitle?.takeIf { it.isNotBlank() },
            tmdbId = artwork?.second,
            tmdbMediaType = artwork?.first,
        )
    }

    /** Called when any top-bar button receives D-pad focus; focus state is memory-only now. */
    fun onTopBarFocused() {
        lastFocusedRowKey = null
        lastFocusedItemId = null
        lastFocusedItemIndex = -1
    }

    /**
     * Anti-double-click logout: sets the loading flag synchronously and guards with an atomic
     * lock. SessionManager also has its own in-flight guard and always clears local state.
     */
    fun logout() {
        if (_uiState.value.isLoggingOut) return
        if (!logoutInFlight.compareAndSet(false, true)) return

        _uiState.update { it.copy(isLoggingOut = true) }
        viewModelScope.launch {
            try {
                sessionManager.logout()
            } finally {
                logoutInFlight.set(false)
                _uiState.update { it.copy(isLoggingOut = false) }
            }
        }
    }

    private fun currentSession(): AuthSession? =
        (sessionManager.authState.value as? AuthState.Authenticated)?.session

    private suspend fun fetchHome(
        userId: String,
        previouslyLoadedIds: Set<String>,
    ): HomeFetch {
        val viewsResult = homeRepository.getLibraryViews(userId)
        if (viewsResult is HomeResult.Failure) {
            return HomeFetch(
                viewsResult = viewsResult,
                resumeResult = null,
                nextUpResult = null,
                latestResults = emptyMap(),
                firstScreenLibraryIds = emptyList(),
            )
        }

        val allLibraries = (viewsResult as HomeResult.Success).value
        val firstScreen = allLibraries.take(FIRST_SCREEN_LIBRARY_LIMIT)
        val extraPreviouslyLoaded = if (previouslyLoadedIds.isEmpty()) {
            emptyList()
        } else {
            allLibraries
                .drop(FIRST_SCREEN_LIBRARY_LIMIT)
                .filter { it.id in previouslyLoadedIds }
        }
        val latestTargets = (firstScreen + extraPreviouslyLoaded).distinctBy { it.id }

        return coroutineScope {
            val resume = async { homeRepository.getResumeItems(userId) }
            val nextUp = async { homeRepository.getNextUp(userId) }
            val latest = latestTargets.associate { library ->
                library.id to async { homeRepository.getLatestItems(userId, library.id) }
            }
            HomeFetch(
                viewsResult = viewsResult,
                resumeResult = resume.await(),
                nextUpResult = nextUp.await(),
                latestResults = latest.mapValues { (_, deferred) -> deferred.await() },
                firstScreenLibraryIds = firstScreen.map { it.id },
            )
        }
    }

    private fun applyLoadResult(fetch: HomeFetch, hadContent: Boolean) {
        val viewsResult = fetch.viewsResult
        if (viewsResult is HomeResult.Failure) {
            if (hadContent) {
                _uiState.update { it.copy(isLoading = false) }
            } else {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        rows = emptyList(),
                        error = viewsResult.error,
                        notice = null,
                    )
                }
            }
            return
        }

        libraries = (viewsResult as HomeResult.Success).value

        if (!hadContent) {
            resumeItems = (fetch.resumeResult as? HomeResult.Success)?.value.orEmpty()
            nextUpItems = (fetch.nextUpResult as? HomeResult.Success)?.value.orEmpty()
            latestItems.clear()
            latestLoadedIds.clear()
            latestFailedIds.clear()
            latestLoadingIds.clear()
        } else {
            (fetch.resumeResult as? HomeResult.Success)?.let { resumeItems = it.value }
            (fetch.nextUpResult as? HomeResult.Success)?.let { nextUpItems = it.value }
        }

        for ((libraryId, result) in fetch.latestResults) {
            when (result) {
                is HomeResult.Success -> {
                    latestItems[libraryId] = result.value
                    latestLoadedIds += libraryId
                    latestFailedIds -= libraryId
                    latestLoadingIds -= libraryId
                }
                is HomeResult.Failure -> {
                    if (!hadContent) {
                        latestLoadedIds -= libraryId
                        latestFailedIds += libraryId
                    }
                }
            }
        }

        val rows = buildRows()

        if (!hadContent) {
            val anyFailure = fetch.resumeResult is HomeResult.Failure ||
                fetch.nextUpResult is HomeResult.Failure ||
                fetch.firstScreenLibraryIds.any { fetch.latestResults[it] is HomeResult.Failure }

            if (rows.none { it.items.isNotEmpty() } && anyFailure) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        libraries = libraries,
                        rows = rows,
                        error = firstFailure(fetch) ?: HomeLoadError.Unknown,
                        notice = null,
                        latestLoadingIds = emptySet(),
                    )
                }
                return
            }

            _uiState.update {
                it.copy(
                    isLoading = false,
                    libraries = libraries,
                    rows = rows,
                    latestLoadingIds = latestLoadingIds.toSet(),
                    error = null,
                    notice = null,
                    dataVersionForFocus = it.dataVersionForFocus + 1,
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    libraries = libraries,
                    rows = rows,
                    latestLoadingIds = latestLoadingIds.toSet(),
                    error = null,
                )
            }
        }
    }

    private fun applyRefreshSuccess(fetch: HomeFetch, hadContent: Boolean) {
        libraries = (fetch.viewsResult as HomeResult.Success).value
        resumeItems = (fetch.resumeResult as? HomeResult.Success)?.value.orEmpty()
        nextUpItems = (fetch.nextUpResult as? HomeResult.Success)?.value.orEmpty()
        latestItems.clear()
        latestLoadedIds.clear()
        latestFailedIds.clear()
        latestLoadingIds.clear()

        for ((libraryId, result) in fetch.latestResults) {
            when (result) {
                is HomeResult.Success -> {
                    latestItems[libraryId] = result.value
                    latestLoadedIds += libraryId
                }
                is HomeResult.Failure -> {
                    latestFailedIds += libraryId
                }
            }
        }

        val rows = buildRows()
        homeGeneration += 1
        _uiState.update {
            it.copy(
                isRefreshing = false,
                isLoading = false,
                libraries = libraries,
                rows = rows,
                latestLoadingIds = emptySet(),
                error = null,
                notice = null,
                dataVersionForFocus = if (hadContent) {
                    it.dataVersionForFocus
                } else {
                    it.dataVersionForFocus + 1
                },
            )
        }
    }

    private fun buildRows(): List<HomeRow> {
        val rows = ArrayList<HomeRow>()
        if (resumeItems.isNotEmpty()) {
            rows += HomeRow(
                key = ROW_KEY_RESUME,
                type = HomeRowType.RESUME,
                items = resumeItems,
            )
        }
        if (nextUpItems.isNotEmpty()) {
            rows += HomeRow(
                key = ROW_KEY_NEXT_UP,
                type = HomeRowType.NEXT_UP,
                items = nextUpItems,
            )
        }

        libraries.forEachIndexed { index, library ->
            val key = "latest:${library.id}"
            if (index < FIRST_SCREEN_LIBRARY_LIMIT) {
                if (library.id in latestLoadedIds) {
                    val items = latestItems[library.id].orEmpty()
                    if (items.isNotEmpty()) {
                        rows += HomeRow(
                            key = key,
                            type = HomeRowType.LATEST,
                            libraryId = library.id,
                            libraryName = library.name,
                            items = items,
                        )
                    }
                }
            } else {
                when {
                    library.id in latestLoadedIds -> {
                        val items = latestItems[library.id].orEmpty()
                        if (items.isNotEmpty()) {
                            rows += HomeRow(
                                key = key,
                                type = HomeRowType.LATEST,
                                libraryId = library.id,
                                libraryName = library.name,
                                items = items,
                            )
                        }
                    }
                    library.id in latestFailedIds -> {
                        rows += HomeRow(
                            key = key,
                            type = HomeRowType.LATEST,
                            libraryId = library.id,
                            libraryName = library.name,
                            isPlaceholder = true,
                            isFailed = true,
                        )
                    }
                    else -> {
                        rows += HomeRow(
                            key = key,
                            type = HomeRowType.LATEST,
                            libraryId = library.id,
                            libraryName = library.name,
                            isPlaceholder = true,
                        )
                    }
                }
            }
        }
        return rows
    }

    private fun firstFailure(fetch: HomeFetch): HomeLoadError? {
        (fetch.viewsResult as? HomeResult.Failure)?.let { return it.error }
        (fetch.resumeResult as? HomeResult.Failure)?.let { return it.error }
        (fetch.nextUpResult as? HomeResult.Failure)?.let { return it.error }
        for (libraryId in fetch.firstScreenLibraryIds) {
            (fetch.latestResults[libraryId] as? HomeResult.Failure)?.let { return it.error }
        }
        return fetch.latestResults.values
            .filterIsInstance<HomeResult.Failure>()
            .firstOrNull()
            ?.error
    }

    private val displayRowsFlow = kotlinx.coroutines.flow.combine(
        settingsStore.settings,
        uiState,
    ) { settings, state ->
        applyHomeDisplayPreferences(
            rows = state.rows,
            layout = settings.homeLayout,
            hideWatched = settings.hideWatched,
            mergeContinueWatching = settings.mergeContinueWatching,
        )
    }.distinctUntilChanged()

    /** Downstream settings combine: layout/hideWatched re-filter locally, 0 network, no reload. */
    val displayRows: kotlinx.coroutines.flow.Flow<List<HomeRow>> = displayRowsFlow

    val settings: kotlinx.coroutines.flow.StateFlow<com.neko.tv.core.settings.AppSettings> =
        settingsStore.settings

    private data class HomeFetch(
        val viewsResult: HomeResult<List<LibraryView>>,
        val resumeResult: HomeResult<List<HomeItem>>?,
        val nextUpResult: HomeResult<List<HomeItem>>?,
        val latestResults: Map<String, HomeResult<List<HomeItem>>>,
        val firstScreenLibraryIds: List<String>,
    )

    companion object {
        const val FIRST_SCREEN_LIBRARY_LIMIT: Int = 5
        const val REFRESH_COOLDOWN_MILLIS: Long = 3_000L

        const val ROW_KEY_RESUME: String = "resume"
        const val ROW_KEY_NEXT_UP: String = "nextup"
    }
}
