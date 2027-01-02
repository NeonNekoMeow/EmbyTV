package com.neko.tv.core.network.cache

import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.detail.DetailCacheKeys
import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.home.HomeCacheKeys
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.home.HomeResult
import com.neko.tv.core.library.LibraryCacheKeys
import com.neko.tv.core.network.ItemsResultDto
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.SessionExpiryEvents
import com.neko.tv.core.settings.SettingsRepository
import com.neko.tv.testutil.FakeEmbyApi
import com.neko.tv.testutil.FakeSessionPersistence
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EmbyMemoryCachesTest {

    private val userId = "user-1"
    private val otherUser = "user-2"

    private fun afterUserDataChangeItem() = DetailItem(
        id = "movie-1",
        name = "Movie",
        type = "Movie",
    )

    @Test
    fun defaultPartitionCapacities_matchStage3Budget() {
        assertEquals(80, EmbyMemoryCaches.HOME_MAX_ENTRIES)
        assertEquals(120, EmbyMemoryCaches.DETAIL_MAX_ENTRIES)
        assertEquals(120, EmbyMemoryCaches.LIBRARY_MAX_ENTRIES)
        assertEquals(40, EmbyMemoryCaches.METADATA_MAX_ENTRIES)
    }

    @Test
    fun homeCapacityEviction_neverEvictsMetadataOrOtherPartitions() {
        val caches = EmbyMemoryCaches(
            homeMaxEntries = 2,
            detailMaxEntries = 2,
            libraryMaxEntries = 2,
            metadataMaxEntries = 1,
            clock = { 1_000L },
        )
        caches.metadata.put("server:public:http://emby.test", "server-info", 60_000L)
        caches.detail.put(DetailCacheKeys.item(userId, "movie-1"), "detail", 60_000L)
        caches.library.put(LibraryCacheKeys.page(userId, "lib-1", 0), "page", 60_000L)

        repeat(10) { index ->
            caches.home.put("home:latest:$userId:lib-$index", index, 60_000L)
        }

        assertEquals(2, caches.home.size)
        assertEquals("server-info", caches.metadata.get("server:public:http://emby.test"))
        assertEquals("detail", caches.detail.get(DetailCacheKeys.item(userId, "movie-1")))
        assertEquals("page", caches.library.get(LibraryCacheKeys.page(userId, "lib-1", 0)))
    }

    @Test
    fun ttlExpiresPerPartition_andReadsDoNotExtendIt() {
        var now = 0L
        val caches = EmbyMemoryCaches(clock = { now })
        caches.home.put("home:views:$userId", "home", 1_000L)
        caches.detail.put(DetailCacheKeys.item(userId, "movie-1"), "detail", 1_000L)
        caches.library.put(LibraryCacheKeys.page(userId, "lib-1", 0), "page", 1_000L)
        caches.metadata.put("settings:system-info:x", "meta", 1_000L)

        now += 999L
        assertEquals("home", caches.home.get("home:views:$userId"))
        assertEquals("detail", caches.detail.get(DetailCacheKeys.item(userId, "movie-1")))
        assertEquals("page", caches.library.get(LibraryCacheKeys.page(userId, "lib-1", 0)))
        assertEquals("meta", caches.metadata.get("settings:system-info:x"))

        now += 1L
        assertNull(caches.home.get("home:views:$userId"))
        assertNull(caches.detail.get(DetailCacheKeys.item(userId, "movie-1")))
        assertNull(caches.library.get(LibraryCacheKeys.page(userId, "lib-1", 0)))
        assertNull(caches.metadata.get("settings:system-info:x"))
        assertEquals(0, caches.home.size)
        assertEquals(0, caches.detail.size)
        assertEquals(0, caches.library.size)
        assertEquals(0, caches.metadata.size)
    }

    @Test
    fun homeRefreshInvalidation_onlyClearsCurrentUsersHomeKeys() {
        val caches = EmbyMemoryCaches(clock = { 1_000L })
        caches.home.put(HomeCacheKeys.views(userId), listOf("views"), 60_000L)
        caches.home.put(HomeCacheKeys.resume(userId), listOf("resume"), 60_000L)
        caches.home.put(HomeCacheKeys.nextUp(userId), listOf("nextup"), 60_000L)
        caches.home.put(HomeCacheKeys.latest(userId, "lib-1"), listOf("latest"), 60_000L)
        caches.home.put(HomeCacheKeys.views(otherUser), listOf("other-views"), 60_000L)
        caches.home.put(HomeCacheKeys.latest(otherUser, "lib-1"), listOf("other-latest"), 60_000L)
        caches.detail.put(DetailCacheKeys.item(userId, "movie-1"), "detail", 60_000L)
        caches.metadata.put("settings:system-info:http://emby.test", "meta", 60_000L)

        val repository = HomeRepository(
            api = FakeEmbyApi(),
            cache = caches.home,
            limiter = NetworkRequestLimiter(),
        )
        repository.invalidateHomeCache(userId)

        assertNull(caches.home.get(HomeCacheKeys.views(userId)))
        assertNull(caches.home.get(HomeCacheKeys.resume(userId)))
        assertNull(caches.home.get(HomeCacheKeys.nextUp(userId)))
        assertNull(caches.home.get(HomeCacheKeys.latest(userId, "lib-1")))
        assertNotNull(caches.home.get(HomeCacheKeys.views(otherUser)))
        assertNotNull(caches.home.get(HomeCacheKeys.latest(otherUser, "lib-1")))
        assertEquals("detail", caches.detail.get(DetailCacheKeys.item(userId, "movie-1")))
        assertEquals("meta", caches.metadata.get("settings:system-info:http://emby.test"))
    }

    @Test
    fun detailUserDataInvalidation_crossInvalidatesHomeAndLibraryPartitionsOnly() {
        val caches = EmbyMemoryCaches(clock = { 1_000L })
        caches.detail.put(DetailCacheKeys.item(userId, "movie-1"), "item", 60_000L)
        caches.detail.put(DetailCacheKeys.item(userId, "movie-2"), "other-item", 60_000L)
        caches.home.put(HomeCacheKeys.resume(userId), listOf("resume"), 60_000L)
        caches.home.put(HomeCacheKeys.nextUp(userId), listOf("nextup"), 60_000L)
        caches.library.put(LibraryCacheKeys.historyPage(userId, 0), "history", 60_000L)
        caches.library.put(LibraryCacheKeys.favoritePage(userId, 0), "favorites", 60_000L)
        caches.library.put(LibraryCacheKeys.page(userId, "lib-1", 0), "page", 60_000L)
        caches.metadata.put("settings:system-info:http://emby.test", "meta", 60_000L)

        val repository = DetailRepository(
            api = FakeEmbyApi(),
            cache = caches.detail,
            limiter = NetworkRequestLimiter(),
            homeCache = caches.home,
            libraryCache = caches.library,
        )
        repository.invalidateAfterUserDataChange(userId, afterUserDataChangeItem())

        assertNull(caches.detail.get(DetailCacheKeys.item(userId, "movie-1")))
        assertNull(caches.home.get(HomeCacheKeys.resume(userId)))
        assertNull(caches.library.get(LibraryCacheKeys.historyPage(userId, 0)))
        assertNull(caches.library.get(LibraryCacheKeys.favoritePage(userId, 0)))
        assertEquals("other-item", caches.detail.get(DetailCacheKeys.item(userId, "movie-2")))
        assertNull(caches.home.get(HomeCacheKeys.nextUp(userId)))
        assertEquals("page", caches.library.get(LibraryCacheKeys.page(userId, "lib-1", 0)))
        assertEquals("meta", caches.metadata.get("settings:system-info:http://emby.test"))
    }

    @Test
    fun inFlightHomeFetch_isNotCachedAfterCacheClear() = runBlocking {
        val caches = EmbyMemoryCaches(clock = { 1_000L })
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val api = FakeEmbyApi().apply {
            onResumeItems = { _ ->
                started.complete(Unit)
                release.await()
                ItemsResultDto(
                    items = listOf(MediaItemDto(id = "movie-1", name = "Movie", type = "Movie")),
                )
            }
        }
        val repository = HomeRepository(
            api = api,
            cache = caches.home,
            limiter = NetworkRequestLimiter(),
        )

        val request = async(Dispatchers.Default) { repository.getResumeItems(userId) }
        started.await()
        caches.home.clear()
        release.complete(Unit)

        assertEquals(listOf("movie-1"), request.await().requireValue().map { it.id })
        assertNull(caches.home.get(HomeCacheKeys.resume(userId)))
    }

    @Test
    fun repositories_scopeCacheKeysByServerUrl() = runBlocking {
        val caches = EmbyMemoryCaches(clock = { 1_000L })
        val store = FakeSessionPersistence(initial = session(), deviceId = "device-1")
        var calls = 0
        val api = FakeEmbyApi().apply {
            onResumeItems = { _ ->
                calls += 1
                ItemsResultDto(
                    items = listOf(MediaItemDto(id = "movie-$calls", name = "Movie", type = "Movie")),
                )
            }
        }
        val repository = HomeRepository(
            api = api,
            cache = caches.home,
            limiter = NetworkRequestLimiter(),
            sessionProvider = store,
        )

        assertEquals(listOf("movie-1"), repository.getResumeItems(userId).requireValue().map { it.id })
        assertNull(caches.home.get(HomeCacheKeys.resume(userId)))
        assertEquals(listOf("movie-1"), repository.getResumeItems(userId).requireValue().map { it.id })
        assertEquals(1, calls)

        store.session = session().copy(serverUrl = "http://emby-b.test")
        assertEquals(listOf("movie-2"), repository.getResumeItems(userId).requireValue().map { it.id })
        assertEquals(2, calls)

        repository.invalidateHomeCache(userId)
        assertEquals(listOf("movie-3"), repository.getResumeItems(userId).requireValue().map { it.id })
        assertEquals(3, calls)
    }

    @Test
    fun clearWatchHistory_invalidatesHomePartition_andKeepsMetadata() = runBlocking {
        val caches = EmbyMemoryCaches(clock = { 1_000L })
        caches.home.put(HomeCacheKeys.resume(userId), listOf("resume"), 60_000L)
        caches.metadata.put("settings:system-info:http://emby.test", "meta", 60_000L)
        val api = FakeEmbyApi().apply {
            onPlayedItems = { _, _, _ ->
                ItemsResultDto(
                    items = listOf(MediaItemDto(id = "movie-1", name = "Movie", type = "Movie")),
                    totalRecordCount = 1,
                )
            }
        }
        val repository = SettingsRepository(
            api = api,
            cache = caches.metadata,
            limiter = NetworkRequestLimiter(),
            sessionProvider = FakeSessionPersistence(),
            homeCache = caches.home,
        )

        val result = repository.clearWatchHistory(userId)

        assertEquals(1, result.clearedCount)
        assertNull(caches.home.get(HomeCacheKeys.resume(userId)))
        assertEquals("meta", caches.metadata.get("settings:system-info:http://emby.test"))
    }

    @Test
    fun sessionManagerLogout_clearsEveryPartition() = runBlocking {
        val caches = EmbyMemoryCaches(clock = { 1_000L })
        seedAllPartitions(caches)
        val api = FakeEmbyApi()
        val store = FakeSessionPersistence(
            initial = session(),
            deviceId = "device-1",
        )
        val manager = SessionManager(
            repository = AuthRepository(api = api, cache = caches.metadata, limiter = NetworkRequestLimiter()),
            sessionStore = store,
            cache = caches.metadata,
            caches = caches,
        )

        manager.logout()

        assertEquals(AuthState.Unauthenticated, manager.authState.value)
        assertNull(store.session)
        assertEquals(listOf(0, 0, 0, 0), caches.partitions.map { it.size })
    }

    @Test
    fun rejectedToken401_clearsEveryPartition() = runBlocking {
        val caches = EmbyMemoryCaches(clock = { 1_000L })
        val api = FakeEmbyApi()
        val store = FakeSessionPersistence(
            initial = session(),
            deviceId = "device-1",
        )
        val events = SessionExpiryEvents()
        val manager = SessionManager(
            repository = AuthRepository(api = api, cache = caches.metadata, limiter = NetworkRequestLimiter()),
            sessionStore = store,
            cache = caches.metadata,
            sessionExpiryEvents = events,
            caches = caches,
        )
        manager.start()
        withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Authenticated }
        }
        seedAllPartitions(caches)

        events.notifyTokenRejected("saved-token")
        withTimeout(5_000L) {
            manager.authState.first { it !is AuthState.Authenticated }
        }

        assertNull(store.session)
        assertEquals(listOf(0, 0, 0, 0), caches.partitions.map { it.size })
    }

    private fun seedAllPartitions(caches: EmbyMemoryCaches) {
        caches.home.put(HomeCacheKeys.views(userId), listOf("views"), 60_000L)
        caches.detail.put(DetailCacheKeys.item(userId, "movie-1"), "detail", 60_000L)
        caches.library.put(LibraryCacheKeys.page(userId, "lib-1", 0), "page", 60_000L)
        caches.metadata.put("server:public:http://emby.test", "meta", 60_000L)
    }

    private fun session() = AuthSession(
        serverUrl = "http://emby.test",
        serverName = "Living Room",
        serverId = "server-1",
        sessionId = "session-1",
        userId = userId,
        userName = "Alice",
        accessToken = "saved-token",
        deviceId = "device-1",
    )

    private fun <T> HomeResult<T>.requireValue(): T = when (this) {
        is HomeResult.Success -> value
        is HomeResult.Failure -> error("unexpected home failure: $error")
    }
}
