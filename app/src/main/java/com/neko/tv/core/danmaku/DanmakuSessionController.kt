package com.neko.tv.core.danmaku

import com.neko.tv.core.logging.DiagnosticLog
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Search inputs derived from the current playback item (title + season/episode only). */
data class DanmakuItemRequest(
    val itemId: String,
    val keyword: String,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val isMovie: Boolean = false,
)

/**
 * Owns one playback item's danmaku flow: automatic title/season-episode search, single-result
 * auto selection, multi-result manual selection, and always-available manual search.
 * Network work runs in [scope]; cancelled jobs and generation guards prevent stale results.
 */
class DanmakuSessionController(
    private val repository: DanmakuRepository,
    private val configStore: DanmakuConfigStore,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(DanmakuUiState(config = configStore.config.value))
    val state: StateFlow<DanmakuUiState> = _state.asStateFlow()

    private var currentRequest: DanmakuItemRequest? = null
    private var searchJob: Job? = null
    private var commentsJob: Job? = null
    private var manualSearchJob: Job? = null
    private var lastServerConfig: Pair<String, String>? = null
    private val itemGeneration = AtomicLong(0L)
    private val manualGeneration = AtomicLong(0L)

    init {
        scope.launch {
            // Wait for the persisted configuration before treating a value as a server change;
            // the store's placeholder default must never look like a user edit worth clearing.
            if (!configStore.loaded.value) configStore.snapshot()
            configStore.loaded.first { it }
            lastServerConfig = configStore.config.value.let { it.serverUrl to it.apiToken }
            configStore.config.collect { config -> onConfigChanged(config) }
        }
    }

    fun onPlaybackItem(request: DanmakuItemRequest?) {
        if (request == null) {
            cancelAllJobs()
            currentRequest = null
            itemGeneration.incrementAndGet()
            manualGeneration.incrementAndGet()
            _state.update {
                it.copy(
                    loadState = DanmakuLoadState.IDLE,
                    comments = emptyList(),
                    candidates = emptyList(),
                    selectedCandidate = null,
                    error = null,
                    manualSearch = DanmakuManualSearchState(),
                )
            }
            return
        }
        if (request.keyword.isBlank() || request.itemId.isBlank()) return
        if (currentRequest == request) return
        currentRequest = request
        itemGeneration.incrementAndGet()
        manualGeneration.incrementAndGet()
        cancelAllJobs()
        _state.update {
            it.copy(
                comments = emptyList(),
                candidates = emptyList(),
                selectedCandidate = null,
                error = null,
                loadState = DanmakuLoadState.IDLE,
                manualSearch = DanmakuManualSearchState(),
            )
        }
        val config = configStore.config.value
        if (config.enabled && config.configured) startAutoSearch()
    }

    fun retry() {
        val request = currentRequest ?: return
        val config = configStore.config.value
        if (!config.enabled || !config.configured) return
        val selected = _state.value.selectedCandidate
        if (selected != null && _state.value.comments.isEmpty() &&
            (_state.value.loadState == DanmakuLoadState.ERROR || _state.value.loadState == DanmakuLoadState.EMPTY)
        ) {
            loadComments(request.itemId, selected)
        } else {
            startAutoSearch()
        }
    }

    fun openManualSearch() {
        val request = currentRequest ?: return
        searchJob?.cancel()
        searchJob = null
        manualSearchJob?.cancel()
        manualSearchJob = null
        manualGeneration.incrementAndGet()
        val season = request.manualSeasonInput()
        val episode = request.manualEpisodeInput()
        _state.update { current ->
            val hasCandidates = current.loadState == DanmakuLoadState.NEEDS_SELECTION
            val results = if (hasCandidates) current.candidates.sortedForDisplay() else emptyList()
            current.copy(
                loadState = if (current.loadState == DanmakuLoadState.SEARCHING) {
                    DanmakuLoadState.NEEDS_SELECTION
                } else {
                    current.loadState
                },
                manualSearch = DanmakuManualSearchState(
                    open = true,
                    isMovie = request.isMovie,
                    query = request.keyword,
                    season = season,
                    episode = episode,
                    results = results,
                    searched = if (results.isNotEmpty()) {
                        DanmakuManualSearchSnapshot(
                            query = request.keyword,
                            season = season,
                            episode = episode,
                            isMovie = request.isMovie,
                        )
                    } else {
                        null
                    },
                ),
            )
        }
    }

    fun closeManualSearch() {
        manualSearchJob?.cancel()
        manualSearchJob = null
        manualGeneration.incrementAndGet()
        _state.update {
            it.copy(manualSearch = DanmakuManualSearchState())
        }
    }

    fun updateManualQuery(value: String) = updateManualField { it.copy(query = value.take(MAX_QUERY_LENGTH)) }

    fun updateManualSeason(value: String) = updateManualField { it.copy(season = value.filter(Char::isDigit).take(3)) }

    fun updateManualEpisode(value: String) = updateManualField { it.copy(episode = value.filter(Char::isDigit).take(4)) }

    private inline fun updateManualField(transform: (DanmakuManualSearchState) -> DanmakuManualSearchState) {
        _state.update { current ->
            if (!current.manualSearch.open) current
            else current.copy(manualSearch = transform(current.manualSearch))
        }
    }

    fun searchManual() {
        val manual = _state.value.manualSearch
        if (!manual.open || manual.isSearching) return
        val keyword = manual.query.trim()
        if (keyword.isEmpty()) {
            manualSearchJob?.cancel()
            manualSearchJob = null
            manualGeneration.incrementAndGet()
            _state.update { current ->
                if (!current.manualSearch.open) current
                else current.copy(
                    manualSearch = current.manualSearch.copy(
                        isSearching = false,
                        results = emptyList(),
                        error = null,
                        searched = null,
                    ),
                )
            }
            return
        }
        manualSearchJob?.cancel()
        val gen = manualGeneration.incrementAndGet()
        val snapshot = DanmakuManualSearchSnapshot(
            query = keyword,
            season = manual.season.trim(),
            episode = manual.episode.trim(),
            isMovie = manual.isMovie,
        )
        _state.update { current ->
            if (!current.manualSearch.open) current
            else current.copy(
                manualSearch = current.manualSearch.copy(
                    isSearching = true,
                    results = emptyList(),
                    error = null,
                    searched = snapshot,
                ),
            )
        }
        manualSearchJob = scope.launch {
            val result = repository.search(
                keyword = keyword,
                seasonNumber = snapshot.season.toIntOrNull(),
                episodeNumber = snapshot.episode.toIntOrNull(),
            )
            if (gen != manualGeneration.get()) return@launch
            when (result) {
                is DanmakuResult.Success -> {
                    DiagnosticLog.i(TAG, "manual search ok candidates=${result.value.size}")
                    val candidates = result.value.sortedForDisplay()
                    _state.update { current ->
                        if (!current.manualSearch.open) current
                        else current.copy(
                            manualSearch = current.manualSearch.copy(
                                isSearching = false,
                                results = candidates,
                                error = if (candidates.isEmpty()) DanmakuError.EMPTY else null,
                            ),
                        )
                    }
                }
                is DanmakuResult.Failure -> {
                    DiagnosticLog.w(TAG, "manual search failed error=${result.error.name}")
                    _state.update { current ->
                        if (!current.manualSearch.open) current
                        else current.copy(
                            manualSearch = current.manualSearch.copy(
                                isSearching = false,
                                results = emptyList(),
                                error = result.error,
                            ),
                        )
                    }
                }
            }
        }
    }

    fun selectManualCandidate(candidate: DanmakuMatchCandidate) {
        val request = currentRequest ?: return
        if (!_state.value.manualSearch.open) return
        manualSearchJob?.cancel()
        manualSearchJob = null
        manualGeneration.incrementAndGet()
        _state.update {
            it.copy(manualSearch = DanmakuManualSearchState())
        }
        loadComments(request.itemId, candidate)
    }

    fun selectCandidate(candidate: DanmakuMatchCandidate) {
        val request = currentRequest ?: return
        loadComments(request.itemId, candidate)
    }

    fun setEnabled(enabled: Boolean) {
        scope.launch {
            configStore.update { it.copy(enabled = enabled) }
        }
    }

    fun cycleDisplayArea() {
        scope.launch {
            configStore.update { config ->
                val entries = DanmakuDisplayArea.entries
                val next = entries[(entries.indexOf(config.displayArea) + 1) % entries.size]
                config.copy(displayArea = next)
            }
        }
    }

    fun cycleOpacity() {
        scope.launch {
            configStore.update { config ->
                val values = OPACITY_STEPS
                val current = config.opacityPercent.coerceIn(20, 100)
                val next = values.firstOrNull { it < current } ?: values.first()
                config.copy(opacityPercent = next)
            }
        }
    }

    fun cycleFontSize() {
        scope.launch {
            configStore.update { config ->
                val values = FONT_SIZE_STEPS
                val current = config.fontSizePercent.coerceIn(50, 200)
                val index = values.indexOf(current)
                val next = if (index >= 0) values[(index + 1) % values.size] else values.first()
                config.copy(fontSizePercent = next)
            }
        }
    }

    fun cycleSpeed() {
        scope.launch {
            configStore.update { config ->
                val values = SPEED_STEPS
                val current = config.speedPercent.coerceIn(50, 200)
                val index = values.indexOf(current)
                val next = if (index >= 0) values[(index + 1) % values.size] else values.first()
                config.copy(speedPercent = next)
            }
        }
    }

    fun cycleDensity() {
        scope.launch {
            configStore.update { config ->
                val values = DENSITY_STEPS
                val current = config.densityPercent.coerceIn(25, 200)
                val next = values.firstOrNull { it > current } ?: values.first()
                config.copy(densityPercent = next)
            }
        }
    }

    fun cycleModeFilter() {
        scope.launch {
            configStore.update { config ->
                val entries = DanmakuModeFilter.entries
                val next = entries[(entries.indexOf(config.modeFilter) + 1) % entries.size]
                config.copy(modeFilter = next)
            }
        }
    }

    fun adjustTimeOffset(deltaMs: Int) {
        scope.launch {
            configStore.update { config ->
                config.copy(timeOffsetMs = (config.timeOffsetMs + deltaMs).coerceIn(-5000, 5000))
            }
        }
    }

    fun setServerConfig(serverUrl: String, apiToken: String) {
        val normalizedUrl = serverUrl.trim().trimEnd('/')
        scope.launch {
            configStore.update { it.copy(serverUrl = normalizedUrl, apiToken = apiToken.trim()) }
        }
    }

    fun setDisplayPreferences(
        opacityPercent: Int? = null,
        fontSizePercent: Int? = null,
        speedPercent: Int? = null,
        displayArea: DanmakuDisplayArea? = null,
        blockedKeywordsText: String? = null,
    ) {
        scope.launch {
            configStore.update { config ->
                config.copy(
                    opacityPercent = opacityPercent?.coerceIn(20, 100) ?: config.opacityPercent,
                    fontSizePercent = fontSizePercent?.coerceIn(50, 200) ?: config.fontSizePercent,
                    speedPercent = speedPercent?.coerceIn(50, 200) ?: config.speedPercent,
                    displayArea = displayArea ?: config.displayArea,
                    blockedKeywords = blockedKeywordsText?.let { DanmakuPreferencesMapping.parseBlockedKeywords(it) }
                        ?: config.blockedKeywords,
                )
            }
        }
    }

    private suspend fun onConfigChanged(config: DanmakuConfig) {
        val previous = _state.value.config
        val serverChanged = lastServerConfig?.let { it != (config.serverUrl to config.apiToken) } ?: false
        lastServerConfig = config.serverUrl to config.apiToken
        DiagnosticLog.i(
            TAG,
            "config changed enabled=${config.enabled} configured=${config.configured} serverChanged=$serverChanged",
        )
        if (serverChanged) {
            try {
                repository.clearCache()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // A failed cache clear must not block the new server configuration.
            }
        }
        _state.update { it.copy(config = config) }
        if (!config.enabled || !config.configured) {
            cancelAllJobs()
            _state.update {
                it.copy(
                    loadState = DanmakuLoadState.IDLE,
                    comments = emptyList(),
                    candidates = emptyList(),
                    selectedCandidate = null,
                    error = null,
                    manualSearch = DanmakuManualSearchState(),
                )
            }
            return
        }
        val wasActive = previous.enabled && previous.configured && !serverChanged
        if (!wasActive && currentRequest != null) {
            startAutoSearch()
        } else if (serverChanged && currentRequest != null) {
            startAutoSearch()
        }
    }

    private fun startAutoSearch() {
        val request = currentRequest ?: return
        val config = configStore.config.value
        if (!config.enabled || !config.configured) return
        cancelAllJobs()
        val gen = itemGeneration.incrementAndGet()
        _state.update {
            it.copy(
                loadState = DanmakuLoadState.SEARCHING,
                comments = emptyList(),
                candidates = emptyList(),
                selectedCandidate = null,
                error = null,
            )
        }
        searchJob = scope.launch {
            val result = repository.search(
                keyword = request.keyword,
                seasonNumber = request.seasonNumber,
                episodeNumber = request.episodeNumber,
            )
            if (gen != itemGeneration.get()) return@launch
            when (result) {
                is DanmakuResult.Success -> {
                    val candidates = result.value.sortedForDisplay()
                    DiagnosticLog.i(TAG, "auto search ok candidates=${candidates.size}")
                    when {
                        candidates.isEmpty() -> _state.update {
                            it.copy(loadState = DanmakuLoadState.EMPTY, error = null)
                        }
                        candidates.size == 1 -> {
                            _state.update {
                                it.copy(
                                    loadState = DanmakuLoadState.LOADING_COMMENTS,
                                    selectedCandidate = candidates.single(),
                                    candidates = candidates,
                                    error = null,
                                )
                            }
                            loadCommentsInternal(request.itemId, candidates.single(), gen)
                        }
                        else -> {
                            val season = request.manualSeasonInput()
                            val episode = request.manualEpisodeInput()
                            _state.update {
                                it.copy(
                                    loadState = DanmakuLoadState.NEEDS_SELECTION,
                                    candidates = candidates,
                                    selectedCandidate = null,
                                    error = null,
                                    manualSearch = DanmakuManualSearchState(
                                        open = true,
                                        isMovie = request.isMovie,
                                        query = request.keyword,
                                        season = season,
                                        episode = episode,
                                        results = candidates,
                                        searched = DanmakuManualSearchSnapshot(
                                            query = request.keyword,
                                            season = season,
                                            episode = episode,
                                            isMovie = request.isMovie,
                                        ),
                                    ),
                                )
                            }
                        }
                    }
                }
                is DanmakuResult.Failure -> {
                    DiagnosticLog.w(TAG, "auto search failed error=${result.error.name}")
                    _state.update {
                        if (result.error == DanmakuError.EMPTY) {
                            it.copy(loadState = DanmakuLoadState.EMPTY, error = null)
                        } else {
                            it.copy(loadState = DanmakuLoadState.ERROR, error = result.error)
                        }
                    }
                }
            }
        }
    }

    private fun loadComments(itemId: String, candidate: DanmakuMatchCandidate) {
        val gen = itemGeneration.incrementAndGet()
        cancelSearchJobs()
        _state.update {
            it.copy(
                loadState = DanmakuLoadState.LOADING_COMMENTS,
                selectedCandidate = candidate,
                error = null,
            )
        }
        loadCommentsInternal(itemId, candidate, gen)
    }

    private fun loadCommentsInternal(itemId: String, candidate: DanmakuMatchCandidate, gen: Long) {
        commentsJob?.cancel()
        commentsJob = scope.launch {
            val result = repository.fetchComments(itemId, candidate)
            if (gen != itemGeneration.get()) return@launch
            when (result) {
                is DanmakuResult.Success -> {
                    DiagnosticLog.i(TAG, "comments ok count=${result.value.size}")
                    _state.update {
                        it.copy(
                            loadState = DanmakuLoadState.READY,
                            comments = result.value,
                            selectedCandidate = candidate,
                            candidates = emptyList(),
                            error = null,
                        )
                    }
                }
                is DanmakuResult.Failure -> {
                    DiagnosticLog.w(TAG, "comments failed error=${result.error.name}")
                    _state.update {
                        if (result.error == DanmakuError.EMPTY) {
                            it.copy(
                                loadState = DanmakuLoadState.EMPTY,
                                comments = emptyList(),
                                error = null,
                            )
                        } else {
                            it.copy(
                                loadState = DanmakuLoadState.ERROR,
                                comments = emptyList(),
                                error = result.error,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun cancelSearchJobs() {
        searchJob?.cancel()
        searchJob = null
        commentsJob?.cancel()
        commentsJob = null
    }

    private fun cancelAllJobs() {
        cancelSearchJobs()
        manualSearchJob?.cancel()
        manualSearchJob = null
    }

    private fun DanmakuItemRequest.manualSeasonInput(): String =
        if (isMovie) "" else (seasonNumber ?: 1).toString()

    private fun DanmakuItemRequest.manualEpisodeInput(): String =
        if (isMovie) "" else (episodeNumber ?: 1).toString()

    private fun List<DanmakuMatchCandidate>.sortedForDisplay(): List<DanmakuMatchCandidate> =
        if (all { it.matchScore == null }) {
            this
        } else {
            sortedWith(compareByDescending<DanmakuMatchCandidate> { it.matchScore ?: Int.MIN_VALUE })
        }

    companion object {
        const val TAG: String = "Danmaku"
        const val MAX_QUERY_LENGTH: Int = 120
        private val OPACITY_STEPS = listOf(100, 80, 60, 40, 20)
        private val FONT_SIZE_STEPS = listOf(100, 75, 125, 50, 150, 200)
        private val SPEED_STEPS = listOf(100, 75, 125, 50, 150, 200)
        private val DENSITY_STEPS = listOf(50, 75, 100, 125, 150, 200)
    }
}
