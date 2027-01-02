package com.neko.tv.core.danmaku

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DanmakuRepositoryTest {

    private class CountingProvider(
        private val comments: List<DanmakuComment> = listOf(DanmakuComment(1, 100, "ok")),
    ) : DanmakuProvider {
        var commentCalls = 0
        var clearCalls = 0

        override suspend fun search(
            endpoint: DanmakuEndpoint,
            keyword: String,
            seasonNumber: Int?,
            episodeNumber: Int?,
        ): DanmakuResult<List<DanmakuMatchCandidate>> = DanmakuResult.Success(emptyList())

        override suspend fun fetchComments(
            endpoint: DanmakuEndpoint,
            candidate: DanmakuMatchCandidate,
        ): DanmakuResult<List<DanmakuComment>> {
            commentCalls += 1
            return DanmakuResult.Success(comments)
        }

        override suspend fun clearCache() {
            clearCalls += 1
        }
    }

    private fun config(serverUrl: String) = DanmakuConfig(enabled = true, serverUrl = serverUrl)

    @Test
    fun fetchComments_cacheKeyIncludesServerUrlAndCandidateSource() = runTest {
        val provider = CountingProvider()
        val configStore = InMemoryDanmakuConfigStore(config("http://server-a"))
        val repository = DanmakuRepository(provider, InMemoryDanmakuCacheStore(), configStore)
        val iqiyi = DanmakuMatchCandidate("c1", "Show", source = "iqiyi")
        val otherSource = DanmakuMatchCandidate("c1", "Show", source = "360")

        assertTrue(repository.fetchComments("item", iqiyi) is DanmakuResult.Success)
        assertEquals(1, provider.commentCalls)
        assertTrue(repository.fetchComments("item", iqiyi) is DanmakuResult.Success)
        assertEquals(1, provider.commentCalls)

        assertTrue(repository.fetchComments("item", otherSource) is DanmakuResult.Success)
        assertEquals(2, provider.commentCalls)

        configStore.update { it.copy(serverUrl = "http://server-b") }
        assertTrue(repository.fetchComments("item", iqiyi) is DanmakuResult.Success)
        assertEquals(3, provider.commentCalls)

        configStore.update { it.copy(serverUrl = "http://server-a") }
        assertTrue(repository.fetchComments("item", otherSource) is DanmakuResult.Success)
        assertEquals(3, provider.commentCalls)
    }

    @Test
    fun clearCache_serializesWithCacheReadsWrites_andInvokesProviderClear() = runTest {
        val events = mutableListOf<String>()
        val clearStarted = CompletableDeferred<Unit>()
        val clearGate = CompletableDeferred<Unit>()
        var getCalls = 0
        var putCalls = 0
        val store = object : DanmakuCacheStore {
            override suspend fun get(
                itemId: String,
                candidateId: String,
                serverUrl: String,
                source: String?,
            ): List<DanmakuComment>? {
                events += "get"
                getCalls += 1
                return null
            }

            override suspend fun put(
                itemId: String,
                candidateId: String,
                comments: List<DanmakuComment>,
                serverUrl: String,
                source: String?,
            ) {
                events += "put"
                putCalls += 1
            }

            override suspend fun clear() {
                events += "clear-start"
                clearStarted.complete(Unit)
                clearGate.await()
                events += "clear-end"
            }
        }
        val provider = CountingProvider()
        val repository = DanmakuRepository(
            provider,
            store,
            InMemoryDanmakuConfigStore(config("http://server-a")),
        )
        val candidate = DanmakuMatchCandidate("c1", "Show", source = "iqiyi")

        val clearJob = launch { repository.clearCache() }
        runCurrent()
        assertTrue(clearStarted.isCompleted)

        val fetch = async { repository.fetchComments("item", candidate) }
        runCurrent()
        assertEquals(listOf("clear-start"), events)
        assertEquals(0, getCalls)
        assertEquals(0, provider.commentCalls)

        clearGate.complete(Unit)
        clearJob.join()
        val result = fetch.await()
        assertTrue(result is DanmakuResult.Success)
        assertEquals(1, getCalls)
        assertEquals(1, putCalls)
        assertEquals(1, provider.commentCalls)
        assertEquals(1, provider.clearCalls)
        assertEquals(listOf("clear-start", "clear-end", "get", "put"), events)
    }

    @Test
    fun clearCache_duringInFlightFetch_discardsStalePut() = runTest {
        val fetchStarted = CompletableDeferred<Unit>()
        val fetchGate = CompletableDeferred<Unit>()
        var calls = 0
        val provider = object : DanmakuProvider {
            override suspend fun search(
                endpoint: DanmakuEndpoint,
                keyword: String,
                seasonNumber: Int?,
                episodeNumber: Int?,
            ): DanmakuResult<List<DanmakuMatchCandidate>> = DanmakuResult.Success(emptyList())

            override suspend fun fetchComments(
                endpoint: DanmakuEndpoint,
                candidate: DanmakuMatchCandidate,
            ): DanmakuResult<List<DanmakuComment>> {
                calls += 1
                if (calls == 1) {
                    fetchStarted.complete(Unit)
                    fetchGate.await()
                }
                return DanmakuResult.Success(listOf(DanmakuComment(calls.toLong(), 100, "c$calls")))
            }
        }
        val repository = DanmakuRepository(
            provider,
            InMemoryDanmakuCacheStore(),
            InMemoryDanmakuConfigStore(config("http://server-a")),
        )
        val candidate = DanmakuMatchCandidate("c1", "Show", source = "iqiyi")

        val fetch = async { repository.fetchComments("item", candidate) }
        runCurrent()
        assertTrue(fetchStarted.isCompleted)

        repository.clearCache()
        fetchGate.complete(Unit)
        val first = fetch.await()
        assertTrue(first is DanmakuResult.Success)

        val second = repository.fetchComments("item", candidate)
        assertTrue(second is DanmakuResult.Success)
        assertEquals(2, calls)
        assertEquals("c2", (second as DanmakuResult.Success).value.single().text)
    }
}
