package com.neko.tv.core.danmaku

import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.network.NetworkTimeouts
import com.neko.tv.core.network.SanitizedExternalLoggingInterceptor
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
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
 * Generic HTTP danmaku provider. Contract:
 * - `GET {base}/danmaku/search?keyword=...&season=...&episode=...` → JSON candidate list
 * - `GET {base}/danmaku/comments/{candidateId}` → JSON comment list or XML `<d p="...">`
 * - Optional `X-API-Token` header from settings (never logged, never sent to Emby)
 */
class HttpDanmakuProvider(
    private val client: OkHttpClient,
    private val limiter: ExternalRequestLimiter,
    private val maxBodyBytes: Long = DEFAULT_MAX_BODY_BYTES,
) : DanmakuProvider {

    override suspend fun search(
        endpoint: DanmakuEndpoint,
        keyword: String,
        seasonNumber: Int?,
        episodeNumber: Int?,
    ): DanmakuResult<List<DanmakuMatchCandidate>> {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return DanmakuResult.Failure(DanmakuError.EMPTY)
        val base = endpoint.serverUrl.toBaseUrl() ?: return DanmakuResult.Failure(DanmakuError.INVALID_URL)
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
                val candidates = runCatching { DanmakuParser.parseSearch(response.body) }.getOrNull()
                if (candidates == null) {
                    DanmakuResult.Failure(DanmakuError.INVALID_RESPONSE)
                } else if (candidates.isEmpty()) {
                    DanmakuResult.Failure(DanmakuError.EMPTY)
                } else {
                    DanmakuResult.Success(candidates)
                }
            }
            is BodyResult.Failure -> DanmakuResult.Failure(response.error)
        }
    }

    override suspend fun fetchComments(
        endpoint: DanmakuEndpoint,
        candidate: DanmakuMatchCandidate,
    ): DanmakuResult<List<DanmakuComment>> {
        val base = endpoint.serverUrl.toBaseUrl() ?: return DanmakuResult.Failure(DanmakuError.INVALID_URL)
        val url = base.newBuilder()
            .addPathSegment("danmaku")
            .addPathSegment("comments")
            .addPathSegment(candidate.id)
            .build()
        return when (val response = execute(endpoint, url)) {
            is BodyResult.Success -> {
                val comments = runCatching { DanmakuParser.parseComments(response.body) }.getOrNull()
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

    private suspend fun execute(endpoint: DanmakuEndpoint, url: HttpUrl): BodyResult =
        limiter.withPermit {
            suspendCancellableCoroutine { continuation ->
                val builder = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json, application/xml, text/xml")
                    .header("User-Agent", "NekoTV-Danmaku")
                val token = endpoint.apiToken.trim()
                if (token.isNotEmpty()) builder.header("X-API-Token", token)
                val call = client.newCall(builder.build())
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (!continuation.isActive) return
                        continuation.resume(
                            BodyResult.Failure(
                                when (e) {
                                    is SocketTimeoutException -> DanmakuError.TIMEOUT
                                    else -> DanmakuError.NETWORK
                                },
                            ),
                        )
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val outcome = response.use { res ->
                            if (!res.isSuccessful) {
                                BodyResult.Failure(
                                    when (res.code) {
                                        401, 403 -> DanmakuError.AUTH
                                        429 -> DanmakuError.RATE_LIMIT
                                        else -> DanmakuError.HTTP
                                    },
                                )
                            } else {
                                readLimitedBody(res)
                            }
                        }
                        if (continuation.isActive) continuation.resume(outcome)
                    }
                })
            }
        }

    private fun readLimitedBody(response: Response): BodyResult {
        val body = response.body ?: return BodyResult.Failure(DanmakuError.INVALID_RESPONSE)
        if (body.contentLength() > maxBodyBytes) return BodyResult.Failure(DanmakuError.TOO_LARGE)
        val stream = runCatching { body.byteStream() }.getOrNull()
            ?: return BodyResult.Failure(DanmakuError.INVALID_RESPONSE)
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        try {
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBodyBytes) return BodyResult.Failure(DanmakuError.TOO_LARGE)
                output.write(buffer, 0, read)
            }
        } catch (_: SocketTimeoutException) {
            return BodyResult.Failure(DanmakuError.TIMEOUT)
        } catch (_: IOException) {
            return BodyResult.Failure(DanmakuError.NETWORK)
        } finally {
            runCatching { stream.close() }
        }
        return BodyResult.Success(output.toString(Charsets.UTF_8.name()))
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
        data class Failure(val error: DanmakuError) : BodyResult
    }

    companion object {
        const val DEFAULT_MAX_BODY_BYTES: Long = 10L * 1024L * 1024L
    }
}

@Singleton
class DanmakuRepository @Inject constructor(
    private val provider: DanmakuProvider,
    private val cache: DanmakuCacheStore,
    private val configStore: DanmakuConfigStore,
) {
    suspend fun search(
        keyword: String,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
    ): DanmakuResult<List<DanmakuMatchCandidate>> {
        val config = runCatching { configStore.snapshot() }.getOrDefault(configStore.config.value)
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
        cache.get(itemId, candidate.id)?.let { return DanmakuResult.Success(it) }
        val config = runCatching { configStore.snapshot() }.getOrDefault(configStore.config.value)
        if (!config.configured) return DanmakuResult.Failure(DanmakuError.NOT_CONFIGURED)
        val result = provider.fetchComments(
            endpoint = DanmakuEndpoint(config.serverUrl, config.apiToken),
            candidate = candidate,
        )
        if (result is DanmakuResult.Success) {
            cache.put(itemId, candidate.id, result.value)
        }
        return result
    }

    suspend fun clearCache() = cache.clear()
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
        timeouts: NetworkTimeouts,
        limiter: ExternalRequestLimiter,
    ): DanmakuProvider {
        val client = OkHttpClient.Builder()
            .connectTimeout(timeouts.connectSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(timeouts.readSeconds.toLong(), TimeUnit.SECONDS)
            .writeTimeout(timeouts.writeSeconds.toLong(), TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .addInterceptor(SanitizedExternalLoggingInterceptor("DanmakuNetwork"))
            .build()
        return HttpDanmakuProvider(client, limiter)
    }
}
