package com.neko.tv.feature.settings

import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.WallClock
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionPersistence
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.danmaku.DanmakuCacheStore
import com.neko.tv.core.danmaku.DanmakuComment
import com.neko.tv.core.danmaku.DanmakuConfig
import com.neko.tv.core.danmaku.DanmakuConfigStore
import com.neko.tv.core.danmaku.DanmakuRepository
import com.neko.tv.core.danmaku.InMemoryDanmakuConfigStore
import com.neko.tv.core.danmaku.NoOpDanmakuProvider
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.logging.LogExportResult
import com.neko.tv.core.logging.LogExporter
import com.neko.tv.core.mdblist.EmptyMdblistApiKeyProvider
import com.neko.tv.core.mdblist.MdblistApiKeyProvider
import com.neko.tv.core.mdblist.MdblistDataSource
import com.neko.tv.core.mdblist.MdblistRatings
import com.neko.tv.core.mdblist.NoOpMdblistDataSource
import com.neko.tv.core.subtitles.EmptySubtitleApiKeyProvider
import com.neko.tv.core.subtitles.SubtitleApiKeyProvider
import com.neko.tv.core.trailer.EmptyYoutubeApiKeyProvider
import com.neko.tv.core.trailer.YoutubeApiKeyProvider
import com.neko.tv.core.tmdb.EmptyTmdbApiKeyProvider
import com.neko.tv.core.tmdb.NoOpTmdbDataSource
import com.neko.tv.core.tmdb.TmdbApiKeyProvider
import com.neko.tv.core.tmdb.TmdbDataSource
import com.neko.tv.core.tmdb.TmdbLookupRequest
import com.neko.tv.core.tmdb.TmdbMetadata
import com.neko.tv.core.trakt.FakeTraktDataSource
import com.neko.tv.core.trakt.NoOpTraktDataSource
import com.neko.tv.core.trakt.TraktClientCredentials
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktDeviceCode
import com.neko.tv.core.trakt.TraktDeviceCodeResult
import com.neko.tv.core.trakt.TraktStoredSession
import com.neko.tv.core.trakt.TraktTokenPollResult
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.SystemInfoDto
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.ImageCacheCleaner
import com.neko.tv.core.settings.InMemorySettingsStore
import com.neko.tv.core.settings.PlaybackQuality
import com.neko.tv.core.settings.SettingsRepository
import com.neko.tv.core.settings.SettingsStore
import com.neko.tv.core.settings.SubtitlePreference
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsTest {

    private lateinit var server: MockWebServer
    private lateinit var dispatcher: SettingsDispatcher
    private lateinit var store: FakeSessionPersistence
    private lateinit var cache: TtlCache<String, Any>
    private lateinit var settingsStore: SettingsStore
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var imageCacheCleaner: FakeImageCacheCleaner
    private lateinit var logExporter: FakeLogExporter
    private lateinit var logUploader: FakeLogUploader
    private lateinit var manager: SessionManager
    private var nowMs: Long = 1_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer()
        server.start()
        dispatcher = SettingsDispatcher()
        server.dispatcher = dispatcher
        val serverUrl = server.url("/").toString().trimEnd('/')
        store = FakeSessionPersistence(
            initial = AuthSession(
                serverUrl = serverUrl,
                serverName = "Living Room",
                serverId = "server-1",
                sessionId = "session-1",
                userId = "user-1",
                userName = "Alice",
                accessToken = "access-token-123",
                deviceId = "device-uuid-1234",
            ),
        )
        cache = TtlCache(clock = { nowMs })
        val limiter = NetworkRequestLimiter()
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor(EmbyBaseUrlInterceptor(store))
            .addInterceptor(EmbyAuthInterceptor(store))
            .build()
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        val api = Retrofit.Builder()
            .baseUrl(EmbyDefaults.PLACEHOLDER_BASE_URL)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(EmbyApi::class.java)
        settingsStore = InMemorySettingsStore()
        settingsRepository = SettingsRepository(api, cache, limiter, store)
        imageCacheCleaner = FakeImageCacheCleaner()
        logExporter = FakeLogExporter()
        logUploader = FakeLogUploader()
        val authRepository = AuthRepository(api = api, cache = cache, limiter = limiter)
        manager = SessionManager(authRepository, store, cache)
        manager.start()
        runBlocking {
            withTimeout(5_000L) { manager.authState.first { it is AuthState.Authenticated } }
        }
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    private fun newViewModel(
        tmdbKeyProvider: TmdbApiKeyProvider = EmptyTmdbApiKeyProvider,
        mdblistKeyProvider: MdblistApiKeyProvider = EmptyMdblistApiKeyProvider,
        tmdbDataSource: TmdbDataSource = NoOpTmdbDataSource,
        mdblistDataSource: MdblistDataSource = NoOpMdblistDataSource,
        subtitleKeyProvider: SubtitleApiKeyProvider = EmptySubtitleApiKeyProvider,
        aboutDeviceInfoProvider: AboutDeviceInfoProvider = AboutDeviceInfoProvider.EMPTY,
        traktDataSource: TraktDataSource = NoOpTraktDataSource,
        wallClock: WallClock = WallClock { nowMs },
        danmakuConfigStore: DanmakuConfigStore = InMemoryDanmakuConfigStore(),
        danmakuRepository: DanmakuRepository =
            com.neko.tv.core.danmaku.NoOpDanmakuRepositoryHolder.repository,
        youtubeKeyProvider: YoutubeApiKeyProvider = EmptyYoutubeApiKeyProvider,
    ): SettingsViewModel = SettingsViewModel(
        settingsStore = settingsStore,
        settingsRepository = settingsRepository,
        sessionManager = manager,
        sessionProvider = store,
        imageCacheCleaner = imageCacheCleaner,
        logExporter = logExporter,
        logUploader = logUploader,
        clock = { nowMs },
        ioDispatcher = Dispatchers.Unconfined,
        tmdbKeyProvider = tmdbKeyProvider,
        mdblistKeyProvider = mdblistKeyProvider,
        tmdbDataSource = tmdbDataSource,
        mdblistDataSource = mdblistDataSource,
        subtitleKeyProvider = subtitleKeyProvider,
        aboutDeviceInfoProvider = aboutDeviceInfoProvider,
        traktDataSource = traktDataSource,
        wallClock = wallClock,
        danmakuConfigStore = danmakuConfigStore,
        danmakuRepository = danmakuRepository,
        youtubeKeyProvider = youtubeKeyProvider,
    )

    private class FakeKeyProvider(
        var stored: String = "",
    ) : TmdbApiKeyProvider, MdblistApiKeyProvider, SubtitleApiKeyProvider, YoutubeApiKeyProvider {
        override suspend fun apiKey(): String = stored
        override suspend fun setApiKey(value: String) {
            stored = value
        }
    }

    private class FakeTmdbSource : TmdbDataSource {
        var invalidations = 0
        var lookups = 0
        override suspend fun isConfigured(): Boolean = true
        override suspend fun lookupMetadata(request: TmdbLookupRequest): TmdbMetadata? {
            lookups += 1
            return TmdbMetadata(tmdbId = 1)
        }
        override suspend fun invalidateCache() {
            invalidations += 1
        }
    }

    private class FakeMdblistSource : MdblistDataSource {
        var invalidations = 0
        var lookups = 0
        override suspend fun isConfigured(): Boolean = true
        override suspend fun getRatings(
            mediaType: String,
            imdbId: String?,
            tmdbId: Int?,
            title: String,
            year: Int?,
        ): MdblistRatings {
            lookups += 1
            return MdblistRatings(imdb = 8.0)
        }
        override suspend fun invalidateCache() {
            invalidations += 1
        }
    }

    @Test
    fun apiKeyEditor_strictValidation_savesTrimmedKeys_clearsViaAction_andNeverEchoesInToast() = runBlocking {
        val validTmdb = "0123456789abcdef0123456789abcdef"
        val validMdblist = "1nrzlqty6yq2w3aygqezmj9xs"
        val validSubtitles = "0123456789abcdef"
        val tmdbKeys = FakeKeyProvider("")
        val mdblistKeys = FakeKeyProvider(validMdblist)
        val subtitleKeys = FakeKeyProvider("")
        val tmdbSource = FakeTmdbSource()
        val mdblistSource = FakeMdblistSource()
        val viewModel = newViewModel(
            tmdbKeys,
            mdblistKeys,
            tmdbSource,
            mdblistSource,
            subtitleKeyProvider = subtitleKeys,
        )
        viewModel.start()
        assertFalse(viewModel.uiState.value.tmdbKeyConfigured)
        assertTrue(viewModel.uiState.value.mdblistKeyConfigured)
        assertFalse(viewModel.uiState.value.subtitleKeyConfigured)
        assertEquals(0, tmdbSource.lookups + mdblistSource.lookups)

        viewModel.openApiKeyEditor(ApiKeyKind.TMDB)
        assertEquals(SettingsDialog.ApiKeyEditor(ApiKeyKind.TMDB), viewModel.uiState.value.dialog)
        val opened = viewModel.uiState.value.apiKeyEditor!!
        assertEquals("", opened.value)
        assertFalse(opened.visible)
        assertFalse(opened.hasStoredKey)
        assertNull(opened.error)
        assertEquals(
            listOf(ApiKeyAction.CANCEL, ApiKeyAction.SAVE),
            apiKeyDialogActions(opened.hasStoredKey),
        )

        // Empty / invalid characters / wrong length are rejected in that order and keep the dialog open.
        viewModel.saveApiKeyEditor()
        assertEquals(ApiKeyValidationError.EMPTY, viewModel.uiState.value.apiKeyEditor!!.error)
        assertTrue(tmdbKeys.stored.isEmpty())
        assertNotNull(viewModel.uiState.value.dialog)

        // Typing clears the old error, updates the counter basis and caps at expected + 8 slots.
        viewModel.updateApiKeyDraft("x".repeat(50))
        val typed = viewModel.uiState.value.apiKeyEditor!!
        assertEquals(40, typed.value.length)
        assertNull(typed.error)
        assertTrue(isApiKeyCountOver(ApiKeyKind.TMDB, typed.value))
        viewModel.saveApiKeyEditor()
        assertEquals(ApiKeyValidationError.INVALID_CHARS, viewModel.uiState.value.apiKeyEditor!!.error)

        viewModel.updateApiKeyDraft("a".repeat(12))
        assertNull(viewModel.uiState.value.apiKeyEditor!!.error)
        viewModel.saveApiKeyEditor()
        assertEquals(ApiKeyValidationError.LENGTH, viewModel.uiState.value.apiKeyEditor!!.error)
        assertTrue(tmdbKeys.stored.isEmpty())

        // Valid draft: trimmed, stored, cache invalidated, dialog closes with a generic saved toast.
        viewModel.updateApiKeyDraft("  $validTmdb  ")
        viewModel.toggleApiKeyVisibility()
        assertTrue(viewModel.uiState.value.apiKeyEditor!!.visible)
        viewModel.saveApiKeyEditor()
        assertEquals(validTmdb, tmdbKeys.stored)
        assertEquals(1, tmdbSource.invalidations)
        assertNull(viewModel.uiState.value.dialog)
        assertNull(viewModel.uiState.value.apiKeyEditor)
        assertTrue(viewModel.uiState.value.tmdbKeyConfigured)
        val savedToast = viewModel.uiState.value.toast!!.text
        assertEquals("Saved", savedToast)
        assertFalse(savedToast.contains(validTmdb))

        // Opening a configured key prefills masked text and exposes the clear action.
        viewModel.openApiKeyEditor(ApiKeyKind.MDBLIST)
        val mdblistEditor = viewModel.uiState.value.apiKeyEditor!!
        assertEquals(validMdblist, mdblistEditor.value)
        assertFalse(mdblistEditor.visible)
        assertTrue(mdblistEditor.hasStoredKey)
        assertEquals(
            listOf(ApiKeyAction.CANCEL, ApiKeyAction.SAVE, ApiKeyAction.CLEAR),
            apiKeyDialogActions(mdblistEditor.hasStoredKey),
        )
        viewModel.clearStoredApiKeyEditor()
        assertEquals("", mdblistKeys.stored)
        assertEquals(validTmdb, tmdbKeys.stored)
        assertEquals(1, tmdbSource.invalidations)
        assertEquals(1, mdblistSource.invalidations)
        assertNull(viewModel.uiState.value.dialog)
        assertNull(viewModel.uiState.value.apiKeyEditor)
        assertTrue(viewModel.uiState.value.tmdbKeyConfigured)
        assertFalse(viewModel.uiState.value.mdblistKeyConfigured)
        assertTrue(viewModel.uiState.value.toast!!.text.contains("MDBList"))

        // OpenSubtitles expects 16 alphanumeric characters; wrong length stays an error and
        // non-hex letters (allowed for opaque provider tokens) save successfully.
        viewModel.openApiKeyEditor(ApiKeyKind.OPENSUBTITLES)
        viewModel.updateApiKeyDraft(validTmdb)
        viewModel.saveApiKeyEditor()
        assertEquals(ApiKeyValidationError.LENGTH, viewModel.uiState.value.apiKeyEditor!!.error)
        val alphaSubtitleKey = "Ab3d-Ef9_Gh12-Jk"
        viewModel.updateApiKeyDraft("  $alphaSubtitleKey  ")
        assertEquals(alphaSubtitleKey, viewModel.uiState.value.apiKeyEditor!!.value)
        viewModel.saveApiKeyEditor()
        assertEquals(alphaSubtitleKey, subtitleKeys.stored)
        assertTrue(viewModel.uiState.value.subtitleKeyConfigured)
        assertNull(viewModel.uiState.value.dialog)

        // Cancel/Back dismisses without changing the stored key.
        viewModel.openApiKeyEditor(ApiKeyKind.TMDB)
        viewModel.updateApiKeyDraft("draft-not-saved")
        viewModel.dismissApiKeyEditor()
        assertNull(viewModel.uiState.value.dialog)
        assertEquals(validTmdb, tmdbKeys.stored)

        // Settings reset never clears API keys.
        viewModel.resetSettingsRequested()
        viewModel.confirmResetSettings()
        assertEquals(validTmdb, tmdbKeys.stored)
        // Key editing never triggers any TMDB/MDBList/other probe request.
        assertTrue(dispatcher.allRequests().none { it.contains("tmdb", true) || it.contains("mdblist", true) })
        assertEquals(0, tmdbSource.lookups + mdblistSource.lookups)
    }

    @Test
    fun youtubeApiKey_saves39CharToken_clears_andNeverEchoes() = runBlocking {
        val youtubeKeys = FakeKeyProvider("")
        val viewModel = newViewModel(youtubeKeyProvider = youtubeKeys)
        viewModel.start()
        assertFalse(viewModel.uiState.value.youtubeKeyConfigured)

        viewModel.openApiKeyEditor(ApiKeyKind.YOUTUBE)
        assertEquals(SettingsDialog.ApiKeyEditor(ApiKeyKind.YOUTUBE), viewModel.uiState.value.dialog)
        val valid = "AIzaSyA1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q"
        viewModel.updateApiKeyDraft("  $valid  ")
        viewModel.saveApiKeyEditor()
        assertEquals(valid, youtubeKeys.stored)
        assertTrue(viewModel.uiState.value.youtubeKeyConfigured)
        assertNull(viewModel.uiState.value.dialog)
        assertFalse(viewModel.uiState.value.toast!!.text.contains(valid))

        viewModel.openApiKeyEditor(ApiKeyKind.YOUTUBE)
        assertTrue(viewModel.uiState.value.apiKeyEditor!!.hasStoredKey)
        viewModel.clearStoredApiKeyEditor()
        assertEquals("", youtubeKeys.stored)
        assertFalse(viewModel.uiState.value.youtubeKeyConfigured)
        assertTrue(viewModel.uiState.value.toast!!.text.contains("YouTube"))
        assertNull(viewModel.uiState.value.dialog)
    }

    @Test
    fun systemInfo_isCached120s_repeatedPageEntriesSendOneRequest() = runBlocking {
        val first = settingsRepository.getSystemInfo()
        val second = settingsRepository.getSystemInfo()
        val third = settingsRepository.getSystemInfo()
        assertTrue(first.isSuccess)
        assertEquals("4.8.0.0", second.getOrNull()?.version)
        assertEquals("4.8.0.0", third.getOrNull()?.version)
        assertEquals(1, dispatcher.count("/System/Info"))

        // After 120s TTL the value expires and the next explicit call refetches once.
        nowMs += 120_001L
        settingsRepository.getSystemInfo()
        assertEquals(2, dispatcher.count("/System/Info"))
    }

    @Test
    fun systemInfo_failureIsNotCached_andManualRetryWorks() = runBlocking {
        dispatcher.failSystemInfo = true
        val first = settingsRepository.getSystemInfo()
        assertTrue(first.isFailure)
        assertEquals(1, dispatcher.count("/System/Info"))

        // No auto retry: nothing happens until the caller asks again.
        assertEquals(1, dispatcher.count("/System/Info"))
        assertNull(settingsRepository.cachedSystemInfo())

        dispatcher.failSystemInfo = false
        val second = settingsRepository.getSystemInfo()
        assertTrue(second.isSuccess)
        assertEquals(2, dispatcher.count("/System/Info"))
    }

    @Test
    fun clearImageCache_hasInFlightAnd3sCooldown_thenWorksAgain() = runBlocking {
        val viewModel = newViewModel()
        viewModel.start()
        val events = CopyOnWriteArrayList<SettingsEvent>()
        val collectorScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        collectorScope.launch { viewModel.events.collect { events += it } }
        try {
            viewModel.clearImageCache()
            assertEquals(1, imageCacheCleaner.clearAllCalls)
            assertTrue(events.contains(SettingsEvent.IMAGE_CACHE_CLEARED))
            assertEquals(
                SettingsTextProvider.DEFAULT.imageCacheCleared(),
                viewModel.uiState.value.toast?.text,
            )
            // Cooldown still active: repeated calls are ignored.
            nowMs += 2_000L
            viewModel.clearImageCache()
            viewModel.clearImageCache()
            assertEquals(1, imageCacheCleaner.clearAllCalls)
            assertEquals(1, events.size)

            // After 3s from the accepted click it can run again and emits another Toast event.
            nowMs += 1_001L
            viewModel.clearImageCache()
            assertEquals(2, imageCacheCleaner.clearAllCalls)
            assertEquals(2, events.count { it == SettingsEvent.IMAGE_CACHE_CLEARED })
        } finally {
            collectorScope.cancel()
        }
    }

    @Test
    fun updateCheckAndLicenseDialogs_canBeDismissed() = runBlocking {
        val viewModel = newViewModel()
        viewModel.start()
        withTimeout(5_000L) { viewModel.uiState.first { !it.isLoadingSystemInfo } }
        viewModel.requestUpdateCheck()
        assertEquals(SettingsDialog.UpdateCheck, viewModel.uiState.value.dialog)
        viewModel.dismissUpdateCheck()
        assertNull(viewModel.uiState.value.dialog)

        viewModel.openLicenseDialog()
        assertEquals(SettingsDialog.Licenses, viewModel.uiState.value.dialog)
        viewModel.dismissLicenses()
        assertNull(viewModel.uiState.value.dialog)
    }

    @Test
    fun aboutUpdateCheck_isHonestAndGuardsReentry() = runBlocking {
        val viewModel = newViewModel()
        viewModel.start()
        withTimeout(5_000L) { viewModel.uiState.first { !it.isLoadingSystemInfo } }
        viewModel.startAboutUpdateCheck()
        assertTrue(viewModel.uiState.value.aboutUpdateChecking)
        // A second press while checking is ignored (busy state remains until the single delay).
        viewModel.startAboutUpdateCheck()
        assertTrue(viewModel.uiState.value.aboutUpdateChecking)
        val finished = withTimeout(5_000L) {
            viewModel.uiState.first { !it.aboutUpdateChecking && it.toast != null }
        }
        val toast = finished.toast!!.text
        assertTrue(toast.contains("0.1.0"))
        assertFalse(toast.contains("已是最新版本"))
        assertFalse(toast.contains("up to date", ignoreCase = true))
        assertFalse(toast.contains("最新"))
        // Existing legacy dialog state stays untouched by the About page action.
        assertNull(finished.dialog)
    }

    @Test
    fun postToast_incrementsStableId() = runBlocking {
        val viewModel = newViewModel()
        viewModel.postToast("first")
        val first = viewModel.uiState.value.toast!!
        viewModel.postToast("second")
        val second = viewModel.uiState.value.toast!!
        assertEquals("first", first.text)
        assertEquals("second", second.text)
        assertTrue(second.id > first.id)
        viewModel.postToast("   ")
        assertEquals("second", viewModel.uiState.value.toast?.text)
    }

    @Test
    fun aboutDeviceInfo_loadsLocallyOnStart_withoutExtraHttp() = runBlocking {
        val provider = object : AboutDeviceInfoProvider {
            var calls = 0
            override fun load(): AboutDeviceInfo {
                calls++
                return AboutDeviceInfo(
                    buildDate = "2026-12-20",
                    displayResolution = "1920 × 1080",
                    displayRefreshRate = "60 Hz",
                    availableStorageBytes = 20_000_000_000L,
                )
            }
        }
        val viewModel = newViewModel(aboutDeviceInfoProvider = provider)
        val baseline = dispatcher.requests.size
        viewModel.start()
        withTimeout(5_000L) {
            viewModel.uiState.first { it.aboutDeviceInfo.buildDate == "2026-12-20" }
        }
        withTimeout(5_000L) { viewModel.uiState.first { !it.isLoadingSystemInfo } }
        assertEquals(1, provider.calls)
        assertEquals("1920 × 1080", viewModel.uiState.value.aboutDeviceInfo.displayResolution)
        // start() keeps its existing network footprint (only System/Info, cached elsewhere).
        assertEquals(baseline + 1, dispatcher.requests.size)
    }

    @Test
    fun accountLoadCurrentUser_usesSessionUserId_andHitsServerAtMostOnce() = runBlocking {
        val viewModel = newViewModel()
        viewModel.start()
        // Let the start() System/Info request settle so only the account call is measured.
        withTimeout(5_000L) { viewModel.uiState.first { !it.isLoadingSystemInfo } }
        // SessionManager's cold-start verification already performed one GET /Users/user-1.
        val baseline = dispatcher.count("/Users/user-1")

        viewModel.loadCurrentUserIfNeeded()
        withTimeout(5_000L) { viewModel.uiState.first { !it.isLoadingUser } }
        assertEquals(baseline + 1, dispatcher.count("/Users/user-1"))

        // Same userId within the 120s TTL window: no second GET from the ViewModel.
        viewModel.loadCurrentUserIfNeeded()
        assertEquals(baseline + 1, dispatcher.count("/Users/user-1"))
        assertEquals("Alice", viewModel.uiState.value.userName)
        assertFalse(viewModel.uiState.value.userLoadFailed)
    }

    @Test
    fun logoutDialog_requiresConfirmation_thenClearsSessionAndMemoryImageCache() = runBlocking {
        val viewModel = newViewModel()
        viewModel.start()
        // Let the start() /System/Info request finish before logout clears the cache; otherwise
        // the in-flight response could land in TtlCache after logout and make cache.size flaky.
        withTimeout(5_000L) { viewModel.uiState.first { !it.isLoadingSystemInfo } }
        assertFalse(viewModel.uiState.value.showLogoutConfirm)

        viewModel.requestLogout()
        assertTrue(viewModel.uiState.value.showLogoutConfirm)
        // Cancelling does not log out.
        viewModel.dismissLogoutConfirm()
        assertFalse(viewModel.uiState.value.showLogoutConfirm)
        assertTrue(manager.authState.value is AuthState.Authenticated)

        viewModel.requestLogout()
        viewModel.confirmLogout()
        withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Unauthenticated }
        }
        // Wait for confirmLogout's finally block (which also clears the in-memory image cache
        // after SessionManager.logout() returns) before asserting its side effects.
        withTimeout(5_000L) {
            viewModel.uiState.first { !it.isLoggingOut && !it.showLogoutConfirm }
        }
        assertEquals(1, dispatcher.count("/Sessions/Logout"))
        assertNull(store.session)
        assertEquals("device-uuid-1234", store.deviceId)
        assertEquals(0, cache.size)
        assertEquals(1, imageCacheCleaner.clearMemoryCalls)
    }

    @Test
    fun saveDanmakuEditor_awaitsCacheClearBeforePublishingNewEndpoint() {
        val clearGate = CompletableDeferred<Unit>()
        val clearStarted = CompletableDeferred<Unit>()
        var clearCalls = 0
        val cacheStore = object : DanmakuCacheStore {
            override suspend fun get(
                itemId: String,
                candidateId: String,
                serverUrl: String,
                source: String?,
            ): List<DanmakuComment>? = null

            override suspend fun put(
                itemId: String,
                candidateId: String,
                comments: List<DanmakuComment>,
                serverUrl: String,
                source: String?,
            ) = Unit

            override suspend fun clear() {
                clearCalls += 1
                clearStarted.complete(Unit)
                clearGate.await()
            }
        }
        val configStore = InMemoryDanmakuConfigStore(
            DanmakuConfig(enabled = true, serverUrl = "http://old-danmaku.test"),
        )
        val repository = DanmakuRepository(
            provider = NoOpDanmakuProvider,
            cache = cacheStore,
            configStore = configStore,
        )
        val viewModel = newViewModel(
            danmakuConfigStore = configStore,
            danmakuRepository = repository,
        )
        viewModel.start()
        viewModel.openDanmakuEditor()
        viewModel.updateDanmakuEditorUrl("http://new-danmaku.test")
        viewModel.saveDanmakuEditor()

        assertTrue(clearStarted.isCompleted)
        assertEquals(1, clearCalls)
        assertEquals("http://old-danmaku.test", configStore.config.value.serverUrl)
        assertNotNull(viewModel.uiState.value.dialog)

        clearGate.complete(Unit)
        runBlocking {
            withTimeout(5_000L) {
                while (configStore.config.value.serverUrl != "http://new-danmaku.test") delay(5L)
            }
        }
        assertEquals("http://new-danmaku.test", configStore.config.value.serverUrl)
        assertNull(viewModel.uiState.value.dialog)
    }

    @Test
    fun exportLogs_success_showsResultDialog_andInFlightGuardBlocksRapidRepeatPresses() = runBlocking {
        DiagnosticLog.clear()
        val viewModel = newViewModel()
        viewModel.start()
        logExporter.gate = CompletableDeferred()
        logExporter.result = Result.success(
            LogExportResult(filePath = "Download/EmbyTV/embytv-log-1.txt", lineCount = 42, byteCount = 2048L),
        )

        viewModel.exportLogs()
        viewModel.exportLogs()
        viewModel.exportLogs()
        assertEquals(1, logExporter.calls)
        assertTrue(viewModel.uiState.value.isExportingLogs)
        assertNull(viewModel.uiState.value.logExportDialog)
        // The dialog cannot be dismissed while the export is still running.
        viewModel.dismissLogExportDialog()

        logExporter.gate?.complete(Unit)
        val state = viewModel.uiState.value
        assertFalse(state.isExportingLogs)
        val dialog = state.logExportDialog as LogExportDialogState.Success
        assertEquals("Download/EmbyTV/embytv-log-1.txt", dialog.filePath)
        assertEquals(42, dialog.lineCount)
        assertEquals(2048L, dialog.byteCount)
        assertTrue(DiagnosticLog.snapshot().any { it.message.contains("Logs exported") })

        viewModel.dismissLogExportDialog()
        assertNull(viewModel.uiState.value.logExportDialog)

        // After completion a new explicit export is allowed again.
        logExporter.gate = null
        viewModel.exportLogs()
        assertEquals(2, logExporter.calls)
    }

    @Test
    fun exportLogs_failure_showsFailureDialog_andNoSecretsAreLogged() = runBlocking {
        DiagnosticLog.clear()
        val viewModel = newViewModel()
        viewModel.start()
        logExporter.result = Result.failure(IOException("disk full token=super-secret-token"))

        viewModel.exportLogs()
        val state = viewModel.uiState.value
        assertFalse(state.isExportingLogs)
        assertEquals(LogExportDialogState.Failure, state.logExportDialog)
        val logged = DiagnosticLog.snapshot().joinToString("\n") { it.message }
        assertTrue(logged.contains("Log export failed"))
        assertFalse(logged.contains("super-secret-token"))
    }

    @Test
    fun uploadLogs_requiresConfirmation_hasInFlightGuard_andShowsUploadId() = runBlocking {
        DiagnosticLog.clear()
        val viewModel = newViewModel()
        viewModel.start()
        assertNull(viewModel.uiState.value.logUploadDialog)

        viewModel.requestLogUpload()
        assertEquals(LogUploadDialogState.Confirm, viewModel.uiState.value.logUploadDialog)
        assertEquals(0, logUploader.calls)

        logUploader.gate = CompletableDeferred()
        viewModel.confirmLogUpload()
        viewModel.confirmLogUpload()
        assertEquals(1, logUploader.calls)
        assertTrue(viewModel.uiState.value.isUploadingLogs)
        assertEquals(LogUploadDialogState.Uploading, viewModel.uiState.value.logUploadDialog)
        // The dialog cannot be dismissed while uploading.
        viewModel.dismissLogUploadDialog()
        assertEquals(LogUploadDialogState.Uploading, viewModel.uiState.value.logUploadDialog)

        logUploader.gate?.complete(Unit)
        val state = viewModel.uiState.value
        assertFalse(state.isUploadingLogs)
        val dialog = state.logUploadDialog as LogUploadDialogState.Success
        assertEquals("ABC123XYZ", dialog.id)
        assertEquals(12, dialog.lineCount)
        assertEquals(512L, dialog.byteCount)

        viewModel.dismissLogUploadDialog()
        assertNull(viewModel.uiState.value.logUploadDialog)
    }

    @Test
    fun uploadLogs_failure_mapsKindWithoutLeakingSecrets() = runBlocking {
        DiagnosticLog.clear()
        val viewModel = newViewModel()
        viewModel.start()
        logUploader.result = Result.failure(
            com.neko.tv.core.logging.LogUploadException(com.neko.tv.core.logging.LogUploadError.NETWORK),
        )
        viewModel.requestLogUpload()
        viewModel.confirmLogUpload()
        val state = viewModel.uiState.value
        assertFalse(state.isUploadingLogs)
        val dialog = state.logUploadDialog as LogUploadDialogState.Failure
        assertEquals(com.neko.tv.core.logging.LogUploadError.NETWORK, dialog.error)
        val logged = DiagnosticLog.snapshot().joinToString("\n") { it.message }
        assertTrue(logged.contains("Log upload failed"))
        assertFalse(logged.contains("token-value"))
    }

    @Test
    fun changingSettings_writesToStore_withoutAnyPlaybackInfoOrServerRequest() = runBlocking {
        val viewModel = newViewModel()
        viewModel.start()
        // Let start()'s asynchronous /System/Info request finish so the baseline is stable.
        withTimeout(5_000L) {
            while (dispatcher.count("/System/Info") == 0) delay(10L)
        }
        val requestsBefore = dispatcher.allRequests()

        viewModel.setPlaybackQuality(PlaybackQuality.MBPS_10)
        viewModel.setPreferDirectPlay(false)
        viewModel.setAutoPlayNext(false)
        viewModel.setSubtitlePreference(SubtitlePreference.PREFER_CHINESE)
        val snapshot = settingsStore.snapshot()

        assertEquals(PlaybackQuality.MBPS_10, snapshot.playbackQuality)
        assertEquals(10_000_000L, snapshot.maxStreamingBitrate)
        assertFalse(snapshot.preferDirectPlay)
        assertFalse(snapshot.autoPlayNext)
        assertEquals(SubtitlePreference.PREFER_CHINESE, snapshot.subtitlePreference)
        // Settings edits trigger zero new server requests.
        assertEquals(requestsBefore, dispatcher.allRequests())
        assertEquals(0, dispatcher.count("/PlaybackInfo"))
    }

    @Test
    fun appSettings_defaults_areAuto120MbpsDirectPlayOnAutoNextOnServerSubtitle() {
        val defaults = AppSettings()
        assertEquals(PlaybackQuality.AUTO, defaults.playbackQuality)
        assertEquals(120_000_000L, defaults.maxStreamingBitrate)
        assertTrue(defaults.preferDirectPlay)
        assertTrue(defaults.autoPlayNext)
        assertEquals(SubtitlePreference.SERVER_DEFAULT, defaults.subtitlePreference)
        assertEquals(40_000_000L, PlaybackQuality.MBPS_40.maxStreamingBitrate)
        assertEquals(8_000_000L, PlaybackQuality.MBPS_8.maxStreamingBitrate)
    }

    @Test
    fun settingsViewModel_start_populatesAboutFromSessionAndCachedServerInfo() = runBlocking {
        settingsRepository.getSystemInfo()
        val viewModel = newViewModel()
        viewModel.start()
        val state = viewModel.uiState.value
        assertEquals("device-uuid-1234", state.deviceId)
        assertEquals(server.url("/").toString().trimEnd('/'), state.serverUrl)
        assertEquals("4.8.0.0", state.systemInfo?.version)
        assertEquals(1, dispatcher.count("/System/Info"))
    }

    @Test
    fun traktDialog_showsDeviceCodeAndCancelsPollingOnDismiss() {
        val trakt = FakeTraktDataSource(
            connected = false,
            deviceCodeResult = TraktDeviceCodeResult.Success(
                TraktDeviceCode(
                    deviceCode = "device-1",
                    userCode = "UC-42",
                    verificationUrl = "https://auth.trakt.tv/activate",
                    expiresInSeconds = 600,
                    intervalSeconds = 3_600,
                ),
            ),
        )
        val viewModel = newViewModel(traktDataSource = trakt)
        viewModel.start()
        assertTrue(viewModel.uiState.value.traktConfigured)
        assertFalse(viewModel.uiState.value.traktConnected)

        viewModel.openTraktDialog()
        assertEquals(SettingsDialog.TraktAuth, viewModel.uiState.value.dialog)
        val auth = viewModel.uiState.value.traktAuth!!
        assertTrue(auth.hasPendingCode)
        assertEquals("UC-42", auth.userCode)
        assertEquals("https://auth.trakt.tv/activate", auth.verificationUrl)
        assertEquals(1, trakt.deviceCodeRequests.size)
        assertTrue(trakt.pollRequests.isEmpty())

        viewModel.dismissTraktDialog()
        assertNull(viewModel.uiState.value.dialog)
        assertNull(viewModel.uiState.value.traktAuth)
    }

    @Test
    fun traktConnectSuccess_toastsAndDisconnectClearsWithoutEmbyRequests() {
        val trakt = FakeTraktDataSource(
            connected = false,
            deviceCodeResult = TraktDeviceCodeResult.Success(
                TraktDeviceCode(
                    deviceCode = "device-1",
                    userCode = "UC-42",
                    verificationUrl = "https://auth.trakt.tv/activate",
                    expiresInSeconds = 600,
                    intervalSeconds = 0,
                ),
            ),
        )
        trakt.pollResults.add(
            TraktTokenPollResult.Success(
                TraktStoredSession("access-1", "refresh-1", 1_000L, 2_000L),
            ),
        )
        runBlocking { settingsRepository.getSystemInfo() }
        val viewModel = newViewModel(traktDataSource = trakt)
        viewModel.start()
        val embyRequestsBefore = dispatcher.allRequests().size
        viewModel.openTraktDialog()
        assertEquals(listOf("device-1"), trakt.pollRequests)
        assertTrue(viewModel.uiState.value.traktConnected)
        assertEquals("Trakt connected", viewModel.uiState.value.toast?.text)
        assertEquals(embyRequestsBefore, dispatcher.allRequests().size)

        viewModel.setTraktScrobbleEnabled(false)
        assertFalse(viewModel.uiState.value.traktScrobbleEnabled)
        assertFalse(trakt.enabledState.value)
        viewModel.setTraktScrobbleEnabled(true)
        assertTrue(viewModel.uiState.value.traktScrobbleEnabled)

        viewModel.disconnectTrakt()
        assertFalse(viewModel.uiState.value.traktConnected)
        assertNull(viewModel.uiState.value.dialog)
        assertNull(viewModel.uiState.value.traktAuth)
        assertEquals(1, trakt.disconnectCalls)
        assertEquals(true, trakt.lastDisconnectRevoke)
        assertEquals("Trakt disconnected", viewModel.uiState.value.toast?.text)
        assertEquals(embyRequestsBefore, dispatcher.allRequests().size)
    }

    @Test
    fun traktDialog_unconfiguredAndDeniedErrorsAreHonestWithoutDeviceRequests() {
        val unconfigured = FakeTraktDataSource(credentials = TraktClientCredentials("", ""))
        val unconfiguredVm = newViewModel(traktDataSource = unconfigured)
        unconfiguredVm.start()
        assertFalse(unconfiguredVm.uiState.value.traktConfigured)
        unconfiguredVm.openTraktDialog()
        assertEquals(SettingsDialog.TraktAuth, unconfiguredVm.uiState.value.dialog)
        assertEquals(TraktAuthError.NOT_CONFIGURED, unconfiguredVm.uiState.value.traktAuth?.error)
        assertTrue(unconfigured.deviceCodeRequests.isEmpty())
        unconfiguredVm.dismissTraktDialog()

        val denied = FakeTraktDataSource(
            connected = false,
            deviceCodeResult = TraktDeviceCodeResult.Success(
                TraktDeviceCode(
                    deviceCode = "device-1",
                    userCode = "UC-42",
                    verificationUrl = "https://auth.trakt.tv/activate",
                    expiresInSeconds = 600,
                    intervalSeconds = 0,
                ),
            ),
        )
        denied.pollResults.add(TraktTokenPollResult.Denied)
        val deniedVm = newViewModel(traktDataSource = denied)
        deniedVm.start()
        deniedVm.openTraktDialog()
        assertEquals(TraktAuthError.DENIED, deniedVm.uiState.value.traktAuth?.error)
        assertFalse(deniedVm.uiState.value.traktConnected)
        assertEquals(listOf("device-1"), denied.pollRequests)
    }

    private class FakeLogExporter : LogExporter {
        var calls = 0
        var gate: CompletableDeferred<Unit>? = null
        var result: Result<LogExportResult> = Result.success(
            LogExportResult("Download/EmbyTV/log.txt", 1, 16L),
        )

        override suspend fun export(): Result<LogExportResult> {
            calls++
            gate?.await()
            return result
        }
    }

    private class FakeLogUploader : com.neko.tv.core.logging.LogUploader {
        var calls = 0
        var gate: CompletableDeferred<Unit>? = null
        var result: Result<com.neko.tv.core.logging.LogUploadResult> = Result.success(
            com.neko.tv.core.logging.LogUploadResult(
                id = "ABC123XYZ",
                expiresAt = "2027-01-09T00:00:00Z",
                lineCount = 12,
                byteCount = 512L,
            ),
        )

        override suspend fun upload(): Result<com.neko.tv.core.logging.LogUploadResult> {
            calls++
            gate?.await()
            return result
        }
    }

    private class FakeImageCacheCleaner : ImageCacheCleaner {
        var clearMemoryCalls = 0
        var clearAllCalls = 0
        var clearDiskCalls = 0

        override suspend fun clearMemory() {
            clearMemoryCalls++
        }

        override suspend fun clearAll() {
            clearAllCalls++
            clearMemoryCalls++
            clearDiskCalls++
        }

        override suspend fun clearDisk() {
            clearDiskCalls++
        }
    }

    private class SettingsDispatcher : Dispatcher() {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val counts = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()

        @Volatile
        var failSystemInfo: Boolean = false

        fun count(path: String): Int = counts[path]?.get() ?: 0

        fun allRequests(): List<String> = requests.map { "${it.method} ${it.path}" }

        override fun dispatch(request: RecordedRequest): MockResponse {
            requests += request
            val path = request.path.orEmpty()
            counts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
            return when {
                path == "/Users/user-1" -> json("""{"Id":"user-1","Name":"Alice"}""")
                path == "/System/Info" -> {
                    if (failSystemInfo) {
                        MockResponse().setResponseCode(500).setBody("{}")
                    } else {
                        json("""{"Id":"srv-1","ServerName":"Living Room","Version":"4.8.0.0","OperatingSystem":"Linux"}""")
                    }
                }
                path == "/Sessions/Logout" -> MockResponse().setResponseCode(204)
                else -> MockResponse().setResponseCode(404)
            }
        }

        private fun json(body: String): MockResponse = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)
    }

    private class FakeSessionPersistence(
        initial: AuthSession? = null,
        var deviceId: String? = "device-uuid-1234",
    ) : SessionPersistence {
        @Volatile
        var session: AuthSession? = initial

        override fun currentSnapshot(): SessionSnapshot =
            SessionSnapshot(session = session, deviceId = deviceId)

        override suspend fun getOrCreateDeviceId(): String = deviceId ?: "generated"

        override suspend fun loadSession(): AuthSession? = session

        override suspend fun saveSession(session: AuthSession) {
            this.session = session
        }

        override suspend fun saveSessionInMemory(session: AuthSession) {
            this.session = session
        }

        override suspend fun clearSession() {
            session = null
        }
    }
}
