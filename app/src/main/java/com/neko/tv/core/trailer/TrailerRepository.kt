package com.neko.tv.core.trailer

import com.neko.tv.BuildConfig
import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.network.NetworkModule
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import java.net.SocketTimeoutException
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** One resolver candidate before ranking; kept internal for plain JVM tests. */
internal data class TrailerStreamCandidate(
    val url: String,
    val isMp4: Boolean,
    val height: Int,
    val qualityLabel: String?,
)

/**
 * Picks the best progressive (audio+video) stream: MP4 first, highest resolution up to 1080p,
 * falling back to the smallest stream above 1080p when that is the only option. Only http/https
 * URLs are accepted.
 */
internal fun selectBestTrailerStream(candidates: List<TrailerStreamCandidate>): TrailerStreamCandidate? {
    val playable = candidates.filter { candidate ->
        val parsed = candidate.url.toHttpUrlOrNull()
        parsed != null && (parsed.scheme == "http" || parsed.scheme == "https")
    }
    if (playable.isEmpty()) return null
    val mp4 = playable.filter { it.isMp4 }
    val pool = if (mp4.isNotEmpty()) mp4 else playable
    val capped = pool.filter { it.height in 1..MAX_TRAILER_HEIGHT }
    val chosen = when {
        capped.isNotEmpty() -> capped.maxByOrNull { it.height }
        pool.any { it.height > MAX_TRAILER_HEIGHT } ->
            pool.filter { it.height > MAX_TRAILER_HEIGHT }.minByOrNull { it.height }
        else -> pool.first()
    }
    return chosen
}

internal fun parseStreamHeight(raw: String?): Int {
    val match = STREAM_HEIGHT_REGEX.find(raw.orEmpty()) ?: return 0
    return match.value.toIntOrNull() ?: 0
}

private val STREAM_HEIGHT_REGEX = Regex("\\d{3,4}")
private const val MAX_TRAILER_HEIGHT = 1080

/**
 * YouTube Data API v3 search plus a third-party stream resolver chain (Piped, then Invidious) on
 * a dedicated external OkHttp stack: no Emby interceptors/auth headers, short timeouts, sanitized
 * host/status logging only. Keys, URLs and response bodies are never logged or cached.
 */
class YoutubeTrailerRepository(
    private val client: OkHttpClient,
    private val keyProvider: YoutubeApiKeyProvider,
    private val limiter: ExternalRequestLimiter = ExternalRequestLimiter(),
    private val searchBaseUrl: HttpUrl = DEFAULT_SEARCH_BASE_URL,
    private val pipedBaseUrls: List<HttpUrl> = DEFAULT_PIPED_BASE_URLS,
    private val invidiousBaseUrls: List<HttpUrl> = DEFAULT_INVIDIOUS_BASE_URLS,
    private val json: Json = DEFAULT_JSON,
    private val userAgent: String = "NekoTV/${BuildConfig.VERSION_NAME}",
) : TrailerRepository {

    override suspend fun isConfigured(): Boolean = apiKeyOrEmpty().isNotEmpty()

    override suspend fun searchTrailers(query: String): TrailerResult<List<TrailerVideo>> {
        val key = apiKeyOrEmpty()
        if (key.isEmpty()) return TrailerResult.Failure(TrailerError.NOT_CONFIGURED)
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return TrailerResult.Failure(TrailerError.EMPTY)
        val url = searchBaseUrl.newBuilder()
            .addPathSegments("youtube/v3/search")
            .addQueryParameter("part", "snippet")
            .addQueryParameter("type", "video")
            .addQueryParameter("maxResults", SEARCH_MAX_RESULTS.toString())
            .addQueryParameter("videoEmbeddable", "true")
            .addQueryParameter("q", trimmed)
            .addQueryParameter("key", key)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", userAgent)
            .get()
            .build()
        val body = when (val textResult = executeText(request)) {
            is TrailerResult.Success -> textResult.value
            is TrailerResult.Failure -> return textResult
        }
        val response = try {
            json.decodeFromString(YoutubeSearchResponse.serializer(), body)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            return TrailerResult.Failure(TrailerError.INVALID_RESPONSE)
        }
        val videos = response.items.mapNotNull { item ->
            val videoId = item.id?.videoId?.trim().orEmpty()
            if (videoId.isEmpty()) return@mapNotNull null
            val snippet = item.snippet ?: return@mapNotNull null
            val title = unescapeYoutubeText(snippet.title.orEmpty())
            if (title.isEmpty()) return@mapNotNull null
            val thumbnail = listOfNotNull(
                snippet.thumbnails?.high?.url,
                snippet.thumbnails?.medium?.url,
                snippet.thumbnails?.default?.url,
            ).firstOrNull { !it.isNullOrBlank() && it.toHttpUrlOrNull() != null }
            TrailerVideo(
                videoId = videoId,
                title = title,
                channelTitle = unescapeYoutubeText(snippet.channelTitle.orEmpty()),
                thumbnailUrl = thumbnail,
            )
        }.distinctBy { it.videoId }.take(SEARCH_MAX_RESULTS)
        return if (videos.isEmpty()) {
            TrailerResult.Failure(TrailerError.EMPTY)
        } else {
            TrailerResult.Success(videos)
        }
    }

    override suspend fun resolveStream(videoId: String): TrailerResult<TrailerStream> {
        val key = apiKeyOrEmpty()
        if (key.isEmpty()) return TrailerResult.Failure(TrailerError.NOT_CONFIGURED)
        val id = videoId.trim()
        if (id.isEmpty() || !VIDEO_ID_PATTERN.matches(id)) {
            return TrailerResult.Failure(TrailerError.INVALID_RESPONSE)
        }
        for (base in pipedBaseUrls) {
            val url = base.newBuilder()
                .addPathSegment("streams")
                .addPathSegment(id)
                .build()
            val body = executeEndpointText(url) ?: continue
            parsePipedStream(body)?.let { return TrailerResult.Success(it) }
        }
        for (base in invidiousBaseUrls) {
            val url = base.newBuilder()
                .addPathSegment("api")
                .addPathSegment("v1")
                .addPathSegment("videos")
                .addPathSegment(id)
                .addQueryParameter("local", "true")
                .build()
            val body = executeEndpointText(url) ?: continue
            parseInvidiousStream(body)?.let { return TrailerResult.Success(it) }
        }
        return TrailerResult.Failure(TrailerError.RESOLVE_FAILED)
    }

    private suspend fun apiKeyOrEmpty(): String = try {
        keyProvider.apiKey().trim()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        ""
    }

    private fun parsePipedStream(body: String): TrailerStream? {
        val response = runCatching {
            json.decodeFromString(PipedStreamResponse.serializer(), body)
        }.getOrNull() ?: return null
        if (!response.error.isNullOrBlank()) return null
        val candidates = response.videoStreams.mapNotNull { stream ->
            if (stream.videoOnly) return@mapNotNull null
            val url = stream.url?.trim().orEmpty()
            if (url.isEmpty()) return@mapNotNull null
            val mime = stream.mimeType.orEmpty().lowercase()
            val format = stream.format.orEmpty().lowercase()
            TrailerStreamCandidate(
                url = url,
                isMp4 = mime.contains("mp4") || format == "mpeg_4" || format == "mp4",
                height = parseStreamHeight(stream.quality),
                qualityLabel = stream.quality?.takeIf { it.isNotBlank() },
            )
        }
        val chosen = selectBestTrailerStream(candidates) ?: return null
        return TrailerStream(
            url = chosen.url,
            title = response.title?.trim().orEmpty(),
            qualityLabel = chosen.qualityLabel,
        )
    }

    private fun parseInvidiousStream(body: String): TrailerStream? {
        val response = runCatching {
            json.decodeFromString(InvidiousVideoResponse.serializer(), body)
        }.getOrNull() ?: return null
        val candidates = response.formatStreams.mapNotNull { stream ->
            val url = stream.url?.trim().orEmpty()
            if (url.isEmpty()) return@mapNotNull null
            val container = stream.container.orEmpty().lowercase()
            val type = stream.type.orEmpty().lowercase()
            val height = stream.height
                ?: parseStreamHeight(stream.qualityLabel).takeIf { it > 0 }
                ?: parseStreamHeight(stream.quality)
            TrailerStreamCandidate(
                url = url,
                isMp4 = container == "mp4" || type.contains("video/mp4"),
                height = height,
                qualityLabel = stream.qualityLabel?.takeIf { it.isNotBlank() }
                    ?: stream.quality?.takeIf { it.isNotBlank() },
            )
        }
        val chosen = selectBestTrailerStream(candidates) ?: return null
        return TrailerStream(
            url = chosen.url,
            title = response.title?.trim().orEmpty(),
            qualityLabel = chosen.qualityLabel,
        )
    }

    private suspend fun executeText(request: Request): TrailerResult<String> = limiter.withPermit {
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    continuation.resume(
                        TrailerResult.Failure(
                            if (e is SocketTimeoutException) TrailerError.TIMEOUT else TrailerError.NETWORK,
                        ),
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    val outcome = try {
                        response.use { result ->
                            when {
                                result.isSuccessful -> {
                                    val text = result.body?.string().orEmpty()
                                    if (text.isBlank()) {
                                        TrailerResult.Failure(TrailerError.INVALID_RESPONSE)
                                    } else {
                                        TrailerResult.Success(text)
                                    }
                                }
                                result.code == 401 || result.code == 403 ->
                                    TrailerResult.Failure(TrailerError.AUTH)
                                result.code == 429 ->
                                    TrailerResult.Failure(TrailerError.RATE_LIMIT)
                                result.code == 400 ->
                                    TrailerResult.Failure(TrailerError.INVALID_RESPONSE)
                                else -> TrailerResult.Failure(TrailerError.NETWORK)
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        TrailerResult.Failure(TrailerError.TIMEOUT)
                    } catch (_: IOException) {
                        TrailerResult.Failure(TrailerError.NETWORK)
                    } catch (_: Throwable) {
                        TrailerResult.Failure(TrailerError.INVALID_RESPONSE)
                    }
                    if (!continuation.isActive) return
                    continuation.resume(outcome)
                }
            })
        }
    }

    /** Resolver endpoints are best-effort: any failure/timeout silently moves to the next one. */
    private suspend fun executeEndpointText(url: HttpUrl): String? = limiter.withPermit {
        suspendCancellableCoroutine { continuation ->
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", userAgent)
                .get()
                .build()
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    val text = try {
                        response.use { result ->
                            if (!result.isSuccessful) null else result.body?.string()?.takeIf { it.isNotBlank() }
                        }
                    } catch (_: Throwable) {
                        null
                    }
                    if (continuation.isActive) continuation.resume(text)
                }
            })
        }
    }

    @Serializable
    private data class YoutubeSearchResponse(
        @SerialName("items") val items: List<YoutubeSearchItem> = emptyList(),
    )

    @Serializable
    private data class YoutubeSearchItem(
        @SerialName("id") val id: YoutubeVideoId? = null,
        @SerialName("snippet") val snippet: YoutubeSnippet? = null,
    )

    @Serializable
    private data class YoutubeVideoId(
        @SerialName("videoId") val videoId: String? = null,
    )

    @Serializable
    private data class YoutubeSnippet(
        @SerialName("title") val title: String? = null,
        @SerialName("channelTitle") val channelTitle: String? = null,
        @SerialName("thumbnails") val thumbnails: YoutubeThumbnails? = null,
    )

    @Serializable
    private data class YoutubeThumbnails(
        @SerialName("high") val high: YoutubeThumbnail? = null,
        @SerialName("medium") val medium: YoutubeThumbnail? = null,
        @SerialName("default") val default: YoutubeThumbnail? = null,
    )

    @Serializable
    private data class YoutubeThumbnail(
        @SerialName("url") val url: String? = null,
    )

    @Serializable
    private data class PipedStreamResponse(
        @SerialName("title") val title: String? = null,
        @SerialName("videoStreams") val videoStreams: List<PipedVideoStream> = emptyList(),
        @SerialName("error") val error: String? = null,
    )

    @Serializable
    private data class PipedVideoStream(
        @SerialName("url") val url: String? = null,
        @SerialName("format") val format: String? = null,
        @SerialName("mimeType") val mimeType: String? = null,
        @SerialName("quality") val quality: String? = null,
        @SerialName("videoOnly") val videoOnly: Boolean = false,
    )

    @Serializable
    private data class InvidiousVideoResponse(
        @SerialName("title") val title: String? = null,
        @SerialName("formatStreams") val formatStreams: List<InvidiousFormatStream> = emptyList(),
    )

    @Serializable
    private data class InvidiousFormatStream(
        @SerialName("url") val url: String? = null,
        @SerialName("container") val container: String? = null,
        @SerialName("type") val type: String? = null,
        @SerialName("quality") val quality: String? = null,
        @SerialName("qualityLabel") val qualityLabel: String? = null,
        @SerialName("height") val height: Int? = null,
    )

    companion object {
        private const val SEARCH_MAX_RESULTS = 10
        private val VIDEO_ID_PATTERN = Regex("^[A-Za-z0-9_-]{6,20}$")
        val DEFAULT_JSON: Json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            isLenient = true
        }
        val DEFAULT_SEARCH_BASE_URL: HttpUrl = "https://www.googleapis.com/".toHttpUrl()
        val DEFAULT_PIPED_BASE_URLS: List<HttpUrl> = listOf(
            "https://pipedapi.kavin.rocks/",
            "https://pipedapi.adminforge.de/",
            "https://api.piped.private.coffee/",
        ).map { it.toHttpUrl() }
        val DEFAULT_INVIDIOUS_BASE_URLS: List<HttpUrl> = listOf(
            "https://inv.nadeko.net/",
            "https://yewtu.be/",
            "https://invidious.nerdvpn.de/",
        ).map { it.toHttpUrl() }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object TrailerRepositoryModule {
    @Provides
    @Singleton
    fun provideTrailerRepository(
        keyProvider: YoutubeApiKeyProvider,
        limiter: ExternalRequestLimiter,
    ): TrailerRepository {
        val client = NetworkModule.buildExternalHttpClient(
            connectSeconds = NetworkModule.EXTERNAL_CONNECT_TIMEOUT_SECONDS,
            readSeconds = NetworkModule.EXTERNAL_READ_TIMEOUT_SECONDS,
            writeSeconds = NetworkModule.EXTERNAL_WRITE_TIMEOUT_SECONDS,
            tag = "YoutubeTrailerNetwork",
        )
        return YoutubeTrailerRepository(
            client = client,
            keyProvider = keyProvider,
            limiter = limiter,
        )
    }
}
