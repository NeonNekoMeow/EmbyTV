package com.neko.tv.core.danmaku

import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.network.NetworkModule
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlin.coroutines.resume
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

data class DanmakuEndpoint(
    val serverUrl: String,
    val apiToken: String = "",
)

interface DanmakuProvider {
    suspend fun search(
        endpoint: DanmakuEndpoint,
        keyword: String,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
    ): DanmakuResult<List<DanmakuMatchCandidate>>

    suspend fun fetchComments(
        endpoint: DanmakuEndpoint,
        candidate: DanmakuMatchCandidate,
    ): DanmakuResult<List<DanmakuComment>>

    /** Invalidates endpoint-derived provider state (for example cached 404/405 fallback marks). */
    suspend fun clearCache() {}
}

/**
 * Bounded in-memory negative cache for 404/405 generic-contract responses. Once an endpoint is
 * known to need the danmu_api fallback, subsequent calls skip the guaranteed 404/405 until the
 * entry expires or the cache is cleared (config change).
 */
class DanmakuNegativeCache(
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    init {
        require(ttlMillis > 0L) { "ttlMillis must be > 0" }
        require(maxEntries > 0) { "maxEntries must be > 0" }
    }

    private val entries = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun isFallbackRequired(key: String): Boolean {
        val expiresAt = entries[key] ?: return false
        if (clock() >= expiresAt) {
            entries.remove(key)
            return false
        }
        return true
    }

    @Synchronized
    fun markFallbackRequired(key: String) {
        entries[key] = clock() + ttlMillis
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun size(): Int = entries.size

    companion object {
        const val DEFAULT_TTL_MILLIS: Long = 10L * 60L * 1000L
        const val DEFAULT_MAX_ENTRIES: Int = 64
    }
}

object NoOpDanmakuProvider : DanmakuProvider {
    override suspend fun search(
        endpoint: DanmakuEndpoint,
        keyword: String,
        seasonNumber: Int?,
        episodeNumber: Int?,
    ): DanmakuResult<List<DanmakuMatchCandidate>> =
        DanmakuResult.Failure(DanmakuError.NOT_CONFIGURED)

    override suspend fun fetchComments(
        endpoint: DanmakuEndpoint,
        candidate: DanmakuMatchCandidate,
    ): DanmakuResult<List<DanmakuComment>> =
        DanmakuResult.Failure(DanmakuError.NOT_CONFIGURED)
}

/**
 * HTTP danmaku provider supporting two contracts:
 * 1. The generic contract:
 *    - `GET {base}/danmaku/search?keyword=...&season=...&episode=...` → JSON candidate list
 *    - `GET {base}/danmaku/comments/{candidateId}` → JSON comment list or XML `<d p="...">`
 *    - Optional `X-API-Token` header from settings (never logged, never sent to Emby)
 * 2. danmu_api (DanDanPlay-compatible) endpoints, used automatically when the generic search
 *    returns 404 (or 401 with a custom token):
 *    - `POST {base}/api/v2/match` / `GET {base}/api/v2/search/anime` + `bangumi/{animeId}`
 *    - `GET {base}/api/v2/comment/{episodeId}?format=xml`
 *    Token is sent as the URL path prefix for danmu_api instead of a header.
 *
 * The whole generic + fallback chain shares one total deadline; 404/405 generic responses are
 * negatively cached per endpoint for a short TTL so later calls go straight to danmu_api.
 */
class HttpDanmakuProvider(
    private val client: OkHttpClient,
    private val limiter: ExternalRequestLimiter,
    private val maxBodyBytes: Long = DEFAULT_MAX_BODY_BYTES,
    private val overallTimeoutMillis: Long = DEFAULT_OVERALL_TIMEOUT_MILLIS,
    private val commentsTimeoutMillis: Long = DEFAULT_COMMENTS_TIMEOUT_MILLIS,
    private val negativeCache: DanmakuNegativeCache = DanmakuNegativeCache(),
) : DanmakuProvider {

    override suspend fun search(
        endpoint: DanmakuEndpoint,
        keyword: String,
        seasonNumber: Int?,
        episodeNumber: Int?,
    ): DanmakuResult<List<DanmakuMatchCandidate>> {
        val startedAt = System.nanoTime()
        val result = withOverallDeadline(overallTimeoutMillis) {
            searchInternal(endpoint, keyword, seasonNumber, episodeNumber)
        }
        logResult("search", result, startedAt)
        return result
    }

    private suspend fun searchInternal(
        endpoint: DanmakuEndpoint,
        keyword: String,
        seasonNumber: Int?,
        episodeNumber: Int?,
    ): DanmakuResult<List<DanmakuMatchCandidate>> {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return DanmakuResult.Failure(DanmakuError.EMPTY)
        val base = endpoint.serverUrl.toBaseUrl() ?: return DanmakuResult.Failure(DanmakuError.INVALID_URL)
        val fallbackKey = negativeKey(endpoint, NEGATIVE_KEY_SEARCH)
        if (negativeCache.isFallbackRequired(fallbackKey)) {
            return fallbackOrGenericHttpFailure(
                searchDanmuApi(endpoint, trimmed, seasonNumber, episodeNumber),
            )
        }
        val url = base.newBuilder()
            .addPathSegment("danmaku")
            .addPathSegment("search")
            .addQueryParameter("keyword", trimmed)
            .apply {
                seasonNumber?.let { addQueryParameter("season", it.toString()) }
                episodeNumber?.let { addQueryParameter("episode", it.toString()) }
            }
            .build()
        return when (val response = execute(endpoint, url)) {
            is BodyResult.Success -> {
                val candidates = parseOrLogFailure("search", response.body) {
                    DanmakuParser.parseSearch(response.body)
                }
                if (candidates == null) {
                    DanmakuResult.Failure(DanmakuError.INVALID_RESPONSE)
                } else if (candidates.isEmpty()) {
                    DanmakuResult.Failure(DanmakuError.EMPTY)
                } else {
                    DanmakuResult.Success(candidates)
                }
            }
            is BodyResult.Failure -> {
                if (shouldTryDanmuApi(response, endpoint)) {
                    if (response.statusCode == 404 || response.statusCode == 405) {
                        negativeCache.markFallbackRequired(fallbackKey)
                    }
                    val fallback = searchDanmuApi(endpoint, trimmed, seasonNumber, episodeNumber)
                    if (fallback !is DanmakuResult.Failure ||
                        (fallback.error != DanmakuError.HTTP && fallback.error != DanmakuError.INVALID_RESPONSE)
                    ) {
                        return fallback
                    }
                }
                DanmakuResult.Failure(response.error)
            }
        }
    }

    override suspend fun fetchComments(
        endpoint: DanmakuEndpoint,
        candidate: DanmakuMatchCandidate,
    ): DanmakuResult<List<DanmakuComment>> {
        val startedAt = System.nanoTime()
        val result = withOverallDeadline(commentsTimeoutMillis) {
            fetchCommentsInternal(endpoint, candidate)
        }
        logResult("comments", result, startedAt)
        return result
    }

    private suspend fun fetchCommentsInternal(
        endpoint: DanmakuEndpoint,
        candidate: DanmakuMatchCandidate,
    ): DanmakuResult<List<DanmakuComment>> {
        if (candidate.fromDanmuApi) {
            return fetchDanmuApiComments(endpoint, candidate.id)
        }
        val base = endpoint.serverUrl.toBaseUrl() ?: return DanmakuResult.Failure(DanmakuError.INVALID_URL)
        val fallbackKey = negativeKey(endpoint, NEGATIVE_KEY_COMMENTS)
        if (negativeCache.isFallbackRequired(fallbackKey)) {
            return fallbackOrGenericHttpFailure(fetchDanmuApiComments(endpoint, candidate.id))
        }
        val url = base.newBuilder()
            .addPathSegment("danmaku")
            .addPathSegment("comments")
            .addPathSegment(candidate.id)
            .build()
        return when (val response = execute(endpoint, url)) {
            is BodyResult.Success -> {
                val comments = parseOrLogFailure("comments", response.body) {
                    DanmakuParser.parseComments(response.body)
                }
                if (comments == null) {
                    DanmakuResult.Failure(DanmakuError.INVALID_RESPONSE)
                } else if (comments.isEmpty()) {
                    DanmakuResult.Failure(DanmakuError.EMPTY)
                } else {
                    DanmakuResult.Success(comments)
                }
            }
            is BodyResult.Failure -> {
                if (shouldTryDanmuApi(response, endpoint)) {
                    if (response.statusCode == 404 || response.statusCode == 405) {
                        negativeCache.markFallbackRequired(fallbackKey)
                    }
                    val fallback = fetchDanmuApiComments(endpoint, candidate.id)
                    if (fallback !is DanmakuResult.Failure ||
                        (fallback.error != DanmakuError.HTTP && fallback.error != DanmakuError.INVALID_RESPONSE)
                    ) {
                        return fallback
                    }
                }
                DanmakuResult.Failure(response.error)
            }
        }
    }

    override suspend fun clearCache() {
        negativeCache.clear()
    }

    private fun negativeKey(endpoint: DanmakuEndpoint, operation: String): String {
        val base = endpoint.serverUrl.trim().trimEnd('/')
        val token = endpoint.apiToken.trim()
        return "$operation|$base|$token"
    }

    private fun <T> fallbackOrGenericHttpFailure(
        fallback: DanmakuResult<T>,
    ): DanmakuResult<T> = if (
        fallback !is DanmakuResult.Failure ||
        (fallback.error != DanmakuError.HTTP && fallback.error != DanmakuError.INVALID_RESPONSE)
    ) {
        fallback
    } else {
        DanmakuResult.Failure(DanmakuError.HTTP)
    }

    private suspend fun <T> withOverallDeadline(
        timeoutMillis: Long,
        block: suspend () -> DanmakuResult<T>,
    ): DanmakuResult<T> {
        val result = try {
            withTimeoutOrNull(timeoutMillis) { block() }
        } catch (cancellation: CancellationException) {
            throw cancellation
        }
        return result ?: DanmakuResult.Failure(DanmakuError.TIMEOUT)
    }

    private fun <T> logResult(
        operation: String,
        result: DanmakuResult<T>,
        startedAtNanos: Long,
    ) {
        val elapsedMs = (System.nanoTime() - startedAtNanos) / 1_000_000L
        when (result) {
            is DanmakuResult.Success -> {
                val count = (result.value as? Collection<*>)?.size ?: 1
                DiagnosticLog.i(TAG, "$operation ok count=$count ms=$elapsedMs")
            }
            is DanmakuResult.Failure ->
                DiagnosticLog.w(TAG, "$operation failed error=${result.error.name} ms=$elapsedMs")
        }
    }

    private fun <T> parseOrLogFailure(kind: String, body: String, parse: () -> T): T? =
        try {
            parse()
        } catch (error: Throwable) {
            DiagnosticLog.w(
                TAG,
                "$kind parse failed ${DanmakuParser.describeBody(body)} error=${error.javaClass.simpleName}",
            )
            null
        }

    private fun shouldTryDanmuApi(failure: BodyResult.Failure, endpoint: DanmakuEndpoint): Boolean {
        return when (failure.statusCode) {
            404, 405 -> true
            401 -> {
                val token = endpoint.apiToken.trim()
                token.isNotEmpty() && token != DanmuApiUrlResolver.DEFAULT_TOKEN
            }
            else -> false
        }
    }

    private suspend fun searchDanmuApi(
        endpoint: DanmakuEndpoint,
        keyword: String,
        seasonNumber: Int?,
        episodeNumber: Int?,
    ): DanmakuResult<List<DanmakuMatchCandidate>> {
        val base = DanmuApiUrlResolver.base(endpoint.serverUrl, endpoint.apiToken)
            ?: return DanmakuResult.Failure(DanmakuError.INVALID_URL)
        // 1. Try the exact match endpoint first so a known episode resolves to a single candidate.
        val matchUrl = base.newBuilder().addPathSegments("api/v2/match").build()
        val fileBody = buildJsonObject {
            put("fileName", JsonPrimitive(buildMatchFileName(keyword, seasonNumber, episodeNumber)))
        }.toString()
        val matchResult = execute(endpoint, matchUrl, jsonBody = fileBody)
        if (matchResult is BodyResult.Success) {
            val candidates = runCatching {
                DanmakuParser.parseDanmuApiMatch(matchResult.body, seasonNumber, episodeNumber)
            }.getOrNull() ?: return DanmakuResult.Failure(DanmakuError.INVALID_RESPONSE)
            if (candidates.isNotEmpty()) return DanmakuResult.Success(candidates)
        } else if (matchResult is BodyResult.Failure &&
            matchResult.error != DanmakuError.HTTP &&
            matchResult.error != DanmakuError.INVALID_RESPONSE
        ) {
            return DanmakuResult.Failure(matchResult.error)
        }
        // 2. Fall back to title search + bangumi details filtered to the requested episode.
        val searchUrl = base.newBuilder()
            .addPathSegments("api/v2/search/anime")
            .addQueryParameter("keyword", keyword)
            .apply {
                seasonNumber?.let { addQueryParameter("season", it.toString()) }
                episodeNumber?.let { addQueryParameter("episode", it.toString()) }
            }
            .build()
        val searchBody = when (val response = execute(endpoint, searchUrl)) {
            is BodyResult.Success -> response.body
            is BodyResult.Failure -> return DanmakuResult.Failure(response.error)
        }
        val animes = runCatching { DanmakuParser.parseDanmuApiAnimes(searchBody) }.getOrNull()
            ?: return DanmakuResult.Failure(DanmakuError.INVALID_RESPONSE)
        if (animes.isEmpty()) return DanmakuResult.Failure(DanmakuError.EMPTY)

        val candidates = mutableListOf<DanmakuMatchCandidate>()
        var lastFailure: DanmakuError? = null
        for (anime in animes.take(MAX_DANMU_API_ANIME_LOOKUPS)) {
            val bangumiUrl = base.newBuilder()
                .addPathSegments("api/v2/bangumi")
                .addPathSegment(anime.id)
                .build()
            when (val response = execute(endpoint, bangumiUrl)) {
                is BodyResult.Success -> {
                    val episodes = runCatching { DanmakuParser.parseDanmuApiEpisodes(response.body) }.getOrNull()
                    if (episodes == null) {
                        lastFailure = DanmakuError.INVALID_RESPONSE
                        continue
                    }
                    val matched = selectDanmuApiEpisode(episodes, episodeNumber)
                    if (matched != null) {
                        val title = listOf(anime.title, matched.title)
                            .filter { it.isNotBlank() }
                            .distinct()
                            .joinToString(" - ")
                            .ifBlank { matched.id }
                        candidates.add(
                            DanmakuMatchCandidate(
                                id = matched.id,
                                title = title,
                                seasonNumber = seasonNumber,
                                episodeNumber = episodeNumber ?: matched.episodeNumber,
                                source = anime.source,
                                fromDanmuApi = true,
                                episodeTitle = matched.title.takeIf { it.isNotBlank() },
                            ),
                        )
                    } else {
                        lastFailure = DanmakuError.EMPTY
                    }
                }
                is BodyResult.Failure -> lastFailure = response.error
            }
            if (candidates.size >= DanmakuParser.MAX_CANDIDATES) break
        }
        return if (candidates.isNotEmpty()) {
            DanmakuResult.Success(candidates.distinctBy { it.id })
        } else {
            DanmakuResult.Failure(lastFailure ?: DanmakuError.EMPTY)
        }
    }

    private fun selectDanmuApiEpisode(
        episodes: List<DanmuApiEpisode>,
        episodeNumber: Int?,
    ): DanmuApiEpisode? {
        if (episodes.isEmpty()) return null
        if (episodeNumber == null) return episodes.firstOrNull()
        return episodes.firstOrNull { it.episodeNumber == episodeNumber }
            ?: episodes.singleOrNull()?.takeIf { it.episodeNumber == null }
    }

    private fun buildMatchFileName(
        keyword: String,
        seasonNumber: Int?,
        episodeNumber: Int?,
    ): String {
        val title = keyword.trim()
        if (episodeNumber == null) return title
        val season = (seasonNumber ?: 1).coerceAtLeast(1)
        return "$title S${season.toString().padStart(2, '0')}E${episodeNumber.toString().padStart(2, '0')}"
    }

    private suspend fun fetchDanmuApiComments(
        endpoint: DanmakuEndpoint,
        commentId: String,
    ): DanmakuResult<List<DanmakuComment>> {
        val base = DanmuApiUrlResolver.base(endpoint.serverUrl, endpoint.apiToken)
            ?: return DanmakuResult.Failure(DanmakuError.INVALID_URL)
        val url = base.newBuilder()
            .addPathSegments("api/v2/comment")
            .addPathSegment(commentId)
            .addQueryParameter("format", "xml")
            .build()
        return when (val response = execute(endpoint, url)) {
            is BodyResult.Success -> {
                val comments = parseOrLogFailure("comments", response.body) {
                    DanmakuParser.parseComments(response.body)
                }
                if (comments == null) {
                    DanmakuResult.Failure(DanmakuError.INVALID_RESPONSE)
                } else if (comments.isEmpty()) {
                    DanmakuResult.Failure(DanmakuError.EMPTY)
                } else {
                    DanmakuResult.Success(comments)
                }
            }
            is BodyResult.Failure -> DanmakuResult.Failure(response.error)
        }
    }

    private suspend fun execute(
        endpoint: DanmakuEndpoint,
        url: HttpUrl,
        jsonBody: String? = null,
    ): BodyResult =
        limiter.withPermit {
            suspendCancellableCoroutine { continuation ->
                val builder = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json, application/xml, text/xml")
                    .header("User-Agent", "NekoTV-Danmaku")
                val token = endpoint.apiToken.trim()
                if (token.isNotEmpty()) builder.header("X-API-Token", token)
                if (jsonBody != null) {
                    builder.post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
                }
                val call = client.newCall(builder.build())
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (!continuation.isActive) return
                        continuation.resume(
                            BodyResult.Failure(
                                when (e) {
                                    is SocketTimeoutException, is InterruptedIOException -> DanmakuError.TIMEOUT
                                    else -> DanmakuError.NETWORK
                                },
                            ),
                        )
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val outcome = try {
                            response.use { res ->
                                if (!res.isSuccessful) {
                                    BodyResult.Failure(
                                        when (res.code) {
                                            401, 403 -> DanmakuError.AUTH
                                            429 -> DanmakuError.RATE_LIMIT
                                            else -> DanmakuError.HTTP
                                        },
                                        statusCode = res.code,
                                    )
                                } else {
                                    readLimitedBody(res)
                                }
                            }
                        } catch (_: SocketTimeoutException) {
                            BodyResult.Failure(DanmakuError.TIMEOUT)
                        } catch (_: InterruptedIOException) {
                            BodyResult.Failure(DanmakuError.TIMEOUT)
                        } catch (_: IOException) {
                            BodyResult.Failure(DanmakuError.NETWORK)
                        } catch (_: Throwable) {
                            BodyResult.Failure(DanmakuError.INVALID_RESPONSE)
                        }
                        if (!continuation.isActive) return
                        continuation.resume(outcome)
                    }
                })
            }
        }

    private fun readLimitedBody(response: Response): BodyResult {
        val body = response.body ?: return BodyResult.Failure(DanmakuError.INVALID_RESPONSE)
        if (body.contentLength() > maxBodyBytes) return BodyResult.Failure(DanmakuError.TOO_LARGE)
        val stream = try {
            body.byteStream()
        } catch (_: Throwable) {
            return BodyResult.Failure(DanmakuError.INVALID_RESPONSE)
        }
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        val startedAt = System.nanoTime()
        try {
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBodyBytes) {
                    logBody("too_large", total, startedAt)
                    return BodyResult.Failure(DanmakuError.TOO_LARGE)
                }
                output.write(buffer, 0, read)
            }
        } catch (_: SocketTimeoutException) {
            logBody("timeout", total, startedAt)
            return BodyResult.Failure(DanmakuError.TIMEOUT)
        } catch (_: InterruptedIOException) {
            logBody("timeout", total, startedAt)
            return BodyResult.Failure(DanmakuError.TIMEOUT)
        } catch (_: IOException) {
            logBody("network", total, startedAt)
            return BodyResult.Failure(DanmakuError.NETWORK)
        } finally {
            runCatching { stream.close() }
        }
        logBody("ok", total, startedAt)
        return BodyResult.Success(output.toString(Charsets.UTF_8.name()))
    }

    private fun logBody(status: String, bytes: Long, startedAtNanos: Long) {
        val elapsedMs = (System.nanoTime() - startedAtNanos) / 1_000_000L
        DiagnosticLog.i(TAG, "body status=$status bytes=$bytes ms=$elapsedMs")
    }

    private fun String.toBaseUrl(): HttpUrl? {
        val raw = trim().trimEnd('/')
        if (raw.isEmpty()) return null
        val parsed = raw.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "http" && parsed.scheme != "https") return null
        return parsed
    }

    private sealed interface BodyResult {
        data class Success(val body: String) : BodyResult
        data class Failure(val error: DanmakuError, val statusCode: Int? = null) : BodyResult
    }

    companion object {
        const val TAG: String = "Danmaku"
        const val DEFAULT_MAX_BODY_BYTES: Long = 10L * 1024L * 1024L
        const val MAX_DANMU_API_ANIME_LOOKUPS: Int = 6
        const val DEFAULT_OVERALL_TIMEOUT_MILLIS: Long = 15_000L
        /** Comment responses are generated server-side (~5s) and can be several hundred KB. */
        const val DEFAULT_COMMENTS_TIMEOUT_MILLIS: Long = 60_000L
        private const val NEGATIVE_KEY_SEARCH: String = "search"
        private const val NEGATIVE_KEY_COMMENTS: String = "comments"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * Resolves the danmu_api base URL from the user's configured server URL and token.
 * - Strips a trailing `/api/v2` (some clients ask users to enter it) to avoid doubled prefixes.
 * - Appends a custom token as the first path segment (danmu_api's path-based auth); the default
 *   token `87654321` may be omitted. An already-present token segment is never duplicated.
 */
internal object DanmuApiUrlResolver {
    const val DEFAULT_TOKEN: String = "87654321"

    fun base(serverUrl: String, apiToken: String): HttpUrl? {
        val raw = serverUrl.trim().trimEnd('/')
        if (raw.isEmpty()) return null
        val parsed = raw.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "http" && parsed.scheme != "https") return null
        val segments = parsed.pathSegments.filter { it.isNotBlank() }.toMutableList()
        if (segments.size >= 2 &&
            segments[segments.size - 2].equals("api", ignoreCase = true) &&
            segments.last().equals("v2", ignoreCase = true)
        ) {
            segments.removeAt(segments.size - 1)
            segments.removeAt(segments.size - 1)
        }
        val token = apiToken.trim()
        if (token.isNotEmpty() && token != DEFAULT_TOKEN && segments.lastOrNull() != token) {
            segments.add(token)
        }
        val builder = parsed.newBuilder().encodedPath("/")
        segments.forEach { builder.addPathSegment(it) }
        return builder.build()
    }
}

@Singleton
class DanmakuRepository @Inject constructor(
    private val provider: DanmakuProvider,
    private val cache: DanmakuCacheStore,
    private val configStore: DanmakuConfigStore,
) {
    private val cacheMutex = Mutex()
    private val cacheGeneration = AtomicLong(0L)

    private suspend fun configSnapshot(): DanmakuConfig = try {
        configStore.snapshot()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        configStore.config.value
    }

    suspend fun search(
        keyword: String,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
    ): DanmakuResult<List<DanmakuMatchCandidate>> {
        val config = configSnapshot()
        if (!config.configured) return DanmakuResult.Failure(DanmakuError.NOT_CONFIGURED)
        return provider.search(
            endpoint = DanmakuEndpoint(config.serverUrl, config.apiToken),
            keyword = keyword,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
        )
    }

    suspend fun fetchComments(
        itemId: String,
        candidate: DanmakuMatchCandidate,
    ): DanmakuResult<List<DanmakuComment>> {
        val config = configSnapshot()
        val serverUrl = config.serverUrl.trim().trimEnd('/')
        val generation = cacheGeneration.get()
        val cached = cacheMutex.withLock {
            cache.get(itemId, candidate.id, serverUrl, candidate.source)
        }
        if (cached != null) {
            DiagnosticLog.i(HttpDanmakuProvider.TAG, "comments cache hit count=${cached.size}")
            return DanmakuResult.Success(cached)
        }
        if (!config.configured) return DanmakuResult.Failure(DanmakuError.NOT_CONFIGURED)
        val result = provider.fetchComments(
            endpoint = DanmakuEndpoint(config.serverUrl, config.apiToken),
            candidate = candidate,
        )
        if (result is DanmakuResult.Success) {
            cacheMutex.withLock {
                if (generation == cacheGeneration.get()) {
                    cache.put(itemId, candidate.id, result.value, serverUrl, candidate.source)
                }
            }
        }
        return result
    }

    suspend fun clearCache() {
        cacheGeneration.incrementAndGet()
        cacheMutex.withLock {
            try {
                cache.clear()
            } finally {
                provider.clearCache()
            }
        }
        DiagnosticLog.i(HttpDanmakuProvider.TAG, "cache cleared")
    }
}

object NoOpDanmakuRepositoryHolder {
    val repository: DanmakuRepository by lazy {
        DanmakuRepository(
            provider = NoOpDanmakuProvider,
            cache = InMemoryDanmakuCacheStore(),
            configStore = InMemoryDanmakuConfigStore(),
        )
    }
}

@dagger.Module
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
object DanmakuNetworkModule {
    @dagger.Provides
    @javax.inject.Singleton
    fun provideDanmakuProvider(
        limiter: ExternalRequestLimiter,
    ): DanmakuProvider {
        val client = NetworkModule.buildExternalHttpClient(
            connectSeconds = NetworkModule.EXTERNAL_CONNECT_TIMEOUT_SECONDS,
            readSeconds = NetworkModule.EXTERNAL_READ_TIMEOUT_SECONDS,
            writeSeconds = NetworkModule.EXTERNAL_WRITE_TIMEOUT_SECONDS,
            tag = "DanmakuNetwork",
            callTimeoutSeconds = NetworkModule.EXTERNAL_LONG_CALL_TIMEOUT_SECONDS,
        )
        return HttpDanmakuProvider(client, limiter)
    }
}
