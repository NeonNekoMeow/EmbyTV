package com.neko.tv.core.trailer

import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.network.NetworkModule
import com.neko.tv.core.network.TransportErrorCategory
import com.neko.tv.core.network.TransportErrorClassifier
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

internal fun classifyTrailerNetworkError(error: Throwable): TrailerError =
    if (TransportErrorClassifier.classify(error) == TransportErrorCategory.TIMEOUT) {
        TrailerError.TIMEOUT
    } else {
        TrailerError.NETWORK
    }

/** Public YouTube client profile (same technique as yt-dlp; never a user-configured key). */
data class InnerTubeClient(
    val clientName: String,
    val clientVersion: String,
    val clientId: Int,
    val userAgent: String,
    val androidSdkVersion: Int? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val osName: String? = null,
    val osVersion: String? = null,
)

/**
 * Keyless yt-dlp-style trailer client:
 * 1. Search and stream resolution talk directly to YouTube's InnerTube web/player endpoints
 *    using YouTube's public client profile (no user API key, no Python runtime needed).
 * 2. Piped and Invidious public instances are kept only as fallback providers/resolvers.
 *
 * All requests use the dedicated external OkHttp stack: no Emby interceptors/auth headers, short
 * timeouts, sanitized host/status logging only. Query strings, URLs and response bodies are never
 * logged or cached.
 */
class YoutubeTrailerRepository(
    private val client: OkHttpClient,
    private val limiter: ExternalRequestLimiter = ExternalRequestLimiter(),
    private val youtubeBaseUrl: HttpUrl = DEFAULT_YOUTUBE_BASE_URL,
    private val searchClient: InnerTubeClient = DEFAULT_SEARCH_CLIENT,
    private val playerClients: List<InnerTubeClient> = DEFAULT_PLAYER_CLIENTS,
    private val pipedBaseUrls: List<HttpUrl> = DEFAULT_PIPED_BASE_URLS,
    private val invidiousBaseUrls: List<HttpUrl> = DEFAULT_INVIDIOUS_BASE_URLS,
    private val json: Json = DEFAULT_JSON,
) : TrailerRepository {

    override suspend fun searchTrailers(query: String): TrailerResult<List<TrailerVideo>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return TrailerResult.Failure(TrailerError.EMPTY)
        var lastError: TrailerError? = null
        var sawEmpty = false
        fun record(error: TrailerError) {
            if (error == TrailerError.EMPTY) {
                sawEmpty = true
                return
            }
            if (lastError == null || errorRank(error) > errorRank(lastError!!)) {
                lastError = error
            }
        }

        when (val innerTube = searchInnerTube(trimmed)) {
            is TrailerResult.Success -> return innerTube
            is TrailerResult.Failure -> record(innerTube.error)
        }
        for (base in pipedBaseUrls.take(SEARCH_FALLBACK_ENDPOINTS)) {
            when (val result = searchPiped(base, trimmed)) {
                is TrailerResult.Success -> return result
                is TrailerResult.Failure -> record(result.error)
            }
        }
        for (base in invidiousBaseUrls.take(SEARCH_FALLBACK_ENDPOINTS)) {
            when (val result = searchInvidious(base, trimmed)) {
                is TrailerResult.Success -> return result
                is TrailerResult.Failure -> record(result.error)
            }
        }
        val error = lastError ?: if (sawEmpty) TrailerError.EMPTY else TrailerError.NETWORK
        return TrailerResult.Failure(error)
    }

    override suspend fun resolveStream(videoId: String): TrailerResult<TrailerStream> {
        val id = videoId.trim()
        if (id.isEmpty() || !VIDEO_ID_PATTERN.matches(id)) {
            return TrailerResult.Failure(TrailerError.INVALID_RESPONSE)
        }
        for (profile in playerClients) {
            val body = executeEndpointText(buildInnerTubePlayerRequest(id, profile)) ?: continue
            parseInnerTubePlayer(body)?.let { return TrailerResult.Success(it) }
        }
        for (base in pipedBaseUrls) {
            val url = base.newBuilder()
                .addPathSegment("streams")
                .addPathSegment(id)
                .build()
            val body = executeEndpointText(getJsonRequest(url)) ?: continue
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
            val body = executeEndpointText(getJsonRequest(url)) ?: continue
            parseInvidiousStream(body)?.let { return TrailerResult.Success(it) }
        }
        return TrailerResult.Failure(TrailerError.RESOLVE_FAILED)
    }

    // --- Search providers ---

    private suspend fun searchInnerTube(query: String): TrailerResult<List<TrailerVideo>> {
        val text = when (val result = executeText(buildInnerTubeSearchRequest(query))) {
            is TrailerResult.Success -> result.value
            is TrailerResult.Failure -> return result
        }
        return parseInnerTubeSearch(text)
    }

    private suspend fun searchPiped(base: HttpUrl, query: String): TrailerResult<List<TrailerVideo>> {
        val url = base.newBuilder()
            .addPathSegment("search")
            .addQueryParameter("q", query)
            .addQueryParameter("filter", "videos")
            .build()
        val text = when (val result = executeText(getJsonRequest(url))) {
            is TrailerResult.Success -> result.value
            is TrailerResult.Failure -> return result
        }
        return parsePipedSearch(text)
    }

    private suspend fun searchInvidious(base: HttpUrl, query: String): TrailerResult<List<TrailerVideo>> {
        val url = base.newBuilder()
            .addPathSegment("api")
            .addPathSegment("v1")
            .addPathSegment("search")
            .addQueryParameter("q", query)
            .addQueryParameter("type", "video")
            .build()
        val text = when (val result = executeText(getJsonRequest(url))) {
            is TrailerResult.Success -> result.value
            is TrailerResult.Failure -> return result
        }
        return parseInvidiousSearch(text)
    }

    private fun parseInnerTubeSearch(body: String): TrailerResult<List<TrailerVideo>> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: return TrailerResult.Failure(TrailerError.INVALID_RESPONSE)
        if (root["error"] != null) return TrailerResult.Failure(TrailerError.INVALID_RESPONSE)
        val renderers = mutableListOf<JsonObject>()
        collectVideoRenderers(root, renderers)
        val videos = renderers.mapNotNull { mapInnerTubeVideo(it) }
            .distinctBy { it.videoId }
            .take(SEARCH_MAX_RESULTS)
        return if (videos.isEmpty()) {
            TrailerResult.Failure(TrailerError.EMPTY)
        } else {
            TrailerResult.Success(videos)
        }
    }

    private fun collectVideoRenderers(element: JsonElement, out: MutableList<JsonObject>) {
        when (element) {
            is JsonObject -> {
                val renderer = element["videoRenderer"]
                if (renderer is JsonObject) out += renderer
                element.values.forEach { collectVideoRenderers(it, out) }
            }
            is JsonArray -> element.forEach { collectVideoRenderers(it, out) }
            else -> Unit
        }
    }

    private fun mapInnerTubeVideo(renderer: JsonObject): TrailerVideo? {
        val videoId = renderer.string("videoId")?.trim().orEmpty()
        if (!VIDEO_ID_PATTERN.matches(videoId)) return null
        val title = unescapeYoutubeText(renderer.textFromRuns("title").orEmpty())
        if (title.isEmpty()) return null
        val channel = unescapeYoutubeText(
            renderer.textFromRuns("ownerText")
                ?: renderer.textFromRuns("longBylineText")
                ?: "",
        )
        return TrailerVideo(
            videoId = videoId,
            title = title,
            channelTitle = channel,
            thumbnailUrl = renderer.thumbnailUrl("thumbnail"),
        )
    }

    private fun parsePipedSearch(body: String): TrailerResult<List<TrailerVideo>> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: return TrailerResult.Failure(TrailerError.INVALID_RESPONSE)
        val items = root["items"] as? JsonArray
            ?: return TrailerResult.Failure(TrailerError.INVALID_RESPONSE)
        val videos = items.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val type = item.string("type")
            if (type != null && type != "stream") return@mapNotNull null
            val videoId = item.string("url")?.let(::videoIdFromWatchUrl) ?: return@mapNotNull null
            val title = unescapeYoutubeText(item.string("title").orEmpty())
            if (title.isEmpty()) return@mapNotNull null
            TrailerVideo(
                videoId = videoId,
                title = title,
                channelTitle = unescapeYoutubeText(item.string("uploaderName").orEmpty()),
                thumbnailUrl = item.string("thumbnail")?.takeIf { it.toHttpUrlOrNull() != null },
            )
        }.distinctBy { it.videoId }.take(SEARCH_MAX_RESULTS)
        return if (videos.isEmpty()) {
            TrailerResult.Failure(TrailerError.EMPTY)
        } else {
            TrailerResult.Success(videos)
        }
    }

    private fun parseInvidiousSearch(body: String): TrailerResult<List<TrailerVideo>> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonArray
            ?: return TrailerResult.Failure(TrailerError.INVALID_RESPONSE)
        val videos = root.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val videoId = item.string("videoId")?.trim().orEmpty()
            if (!VIDEO_ID_PATTERN.matches(videoId)) return@mapNotNull null
            val title = unescapeYoutubeText(item.string("title").orEmpty())
            if (title.isEmpty()) return@mapNotNull null
            val thumbnail = (item["videoThumbnails"] as? JsonArray)?.let { thumbnails ->
                thumbnails.mapNotNull { thumb ->
                    val obj = thumb as? JsonObject ?: return@mapNotNull null
                    val url = obj.string("url")?.takeIf { it.toHttpUrlOrNull() != null }
                        ?: return@mapNotNull null
                    url to ((obj["width"] as? JsonPrimitive)?.intOrNull ?: 0)
                }.maxByOrNull { it.second }?.first
            }
            TrailerVideo(
                videoId = videoId,
                title = title,
                channelTitle = unescapeYoutubeText(item.string("author").orEmpty()),
                thumbnailUrl = thumbnail,
            )
        }.distinctBy { it.videoId }.take(SEARCH_MAX_RESULTS)
        return if (videos.isEmpty()) {
            TrailerResult.Failure(TrailerError.EMPTY)
        } else {
            TrailerResult.Success(videos)
        }
    }

    // --- Stream resolvers ---

    private fun parseInnerTubePlayer(body: String): TrailerStream? {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        val status = (root["playabilityStatus"] as? JsonObject)?.string("status")
        if (status != null && !status.equals("OK", ignoreCase = true)) return null
        val streamingData = root["streamingData"] as? JsonObject ?: return null
        val formats = streamingData["formats"] as? JsonArray ?: return null
        val candidates = formats.mapNotNull { element ->
            val format = element as? JsonObject ?: return@mapNotNull null
            val url = format.string("url")?.trim().orEmpty()
            if (url.isEmpty()) return@mapNotNull null
            val mime = format.string("mimeType").orEmpty().lowercase()
            val qualityLabel = format.string("qualityLabel")?.takeIf { it.isNotBlank() }
                ?: format.string("quality")?.takeIf { it.isNotBlank() }
            val height = (format["height"] as? JsonPrimitive)?.intOrNull
                ?: parseStreamHeight(qualityLabel)
            TrailerStreamCandidate(
                url = url,
                isMp4 = mime.contains("mp4"),
                height = height,
                qualityLabel = qualityLabel,
            )
        }
        val chosen = selectBestTrailerStream(candidates) ?: return null
        val title = (root["videoDetails"] as? JsonObject)?.string("title").orEmpty()
        return TrailerStream(
            url = chosen.url,
            title = title.trim(),
            qualityLabel = chosen.qualityLabel,
        )
    }

    private fun parsePipedStream(body: String): TrailerStream? {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        if (!root.string("error").isNullOrBlank()) return null
        val streams = root["videoStreams"] as? JsonArray ?: return null
        val candidates = streams.mapNotNull { element ->
            val stream = element as? JsonObject ?: return@mapNotNull null
            val videoOnly = (stream["videoOnly"] as? JsonPrimitive)?.contentOrNull?.toBoolean() ?: false
            if (videoOnly) return@mapNotNull null
            val url = stream.string("url")?.trim().orEmpty()
            if (url.isEmpty()) return@mapNotNull null
            val mime = stream.string("mimeType").orEmpty().lowercase()
            val format = stream.string("format").orEmpty().lowercase()
            TrailerStreamCandidate(
                url = url,
                isMp4 = mime.contains("mp4") || format == "mpeg_4" || format == "mp4",
                height = parseStreamHeight(stream.string("quality")),
                qualityLabel = stream.string("quality")?.takeIf { it.isNotBlank() },
            )
        }
        val chosen = selectBestTrailerStream(candidates) ?: return null
        return TrailerStream(
            url = chosen.url,
            title = root.string("title").orEmpty().trim(),
            qualityLabel = chosen.qualityLabel,
        )
    }

    private fun parseInvidiousStream(body: String): TrailerStream? {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        val streams = root["formatStreams"] as? JsonArray ?: return null
        val candidates = streams.mapNotNull { element ->
            val stream = element as? JsonObject ?: return@mapNotNull null
            val url = stream.string("url")?.trim().orEmpty()
            if (url.isEmpty()) return@mapNotNull null
            val container = stream.string("container").orEmpty().lowercase()
            val type = stream.string("type").orEmpty().lowercase()
            val qualityLabel = stream.string("qualityLabel")?.takeIf { it.isNotBlank() }
                ?: stream.string("quality")?.takeIf { it.isNotBlank() }
            val height = (stream["height"] as? JsonPrimitive)?.intOrNull
                ?: parseStreamHeight(stream.string("qualityLabel")).takeIf { it > 0 }
                ?: parseStreamHeight(stream.string("quality"))
            TrailerStreamCandidate(
                url = url,
                isMp4 = container == "mp4" || type.contains("video/mp4"),
                height = height,
                qualityLabel = qualityLabel,
            )
        }
        val chosen = selectBestTrailerStream(candidates) ?: return null
        return TrailerStream(
            url = chosen.url,
            title = root.string("title").orEmpty().trim(),
            qualityLabel = chosen.qualityLabel,
        )
    }

    // --- Requests / parsing helpers ---

    private fun buildInnerTubeSearchRequest(query: String): Request {
        val payload = buildJsonObject {
            put("context", buildJsonObject { put("client", clientContext(searchClient)) })
            put("query", query)
        }
        return buildInnerTubeRequest("search", searchClient, payload)
    }

    private fun buildInnerTubePlayerRequest(videoId: String, profile: InnerTubeClient): Request {
        val payload = buildJsonObject {
            put("context", buildJsonObject { put("client", clientContext(profile)) })
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        return buildInnerTubeRequest("player", profile, payload)
    }

    private fun clientContext(profile: InnerTubeClient) = buildJsonObject {
        put("clientName", profile.clientName)
        put("clientVersion", profile.clientVersion)
        put("hl", "zh-CN")
        put("gl", "US")
        profile.androidSdkVersion?.let { put("androidSdkVersion", it) }
        profile.deviceMake?.let { put("deviceMake", it) }
        profile.deviceModel?.let { put("deviceModel", it) }
        profile.osName?.let { put("osName", it) }
        profile.osVersion?.let { put("osVersion", it) }
    }

    private fun buildInnerTubeRequest(
        endpoint: String,
        profile: InnerTubeClient,
        payload: JsonObject,
    ): Request {
        val url = youtubeBaseUrl.newBuilder()
            .addPathSegment("youtubei")
            .addPathSegment("v1")
            .addPathSegment(endpoint)
            .addQueryParameter("key", INNERTUBE_PUBLIC_KEY)
            .build()
        return Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("User-Agent", profile.userAgent)
            .header("X-YouTube-Client-Name", profile.clientId.toString())
            .header("X-YouTube-Client-Version", profile.clientVersion)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
    }

    private fun getJsonRequest(url: HttpUrl): Request = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .header("User-Agent", API_USER_AGENT)
        .get()
        .build()

    private suspend fun executeText(request: Request): TrailerResult<String> = limiter.withPermit {
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    continuation.resume(
                        TrailerResult.Failure(classifyTrailerNetworkError(e)),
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
                    } catch (error: IOException) {
                        TrailerResult.Failure(classifyTrailerNetworkError(error))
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
    private suspend fun executeEndpointText(request: Request): String? = limiter.withPermit {
        suspendCancellableCoroutine { continuation ->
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

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.textFromRuns(key: String): String? {
        val element = this[key] as? JsonObject ?: return null
        element.string("simpleText")?.let { return it }
        val runs = element["runs"] as? JsonArray ?: return null
        return runs.joinToString("") { run ->
            (run as? JsonObject)?.string("text").orEmpty()
        }.takeIf { it.isNotBlank() }
    }

    private fun JsonObject.thumbnailUrl(key: String): String? {
        val thumbnails = ((this[key] as? JsonObject)?.get("thumbnails") as? JsonArray) ?: return null
        return thumbnails.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val url = obj.string("url")?.takeIf { it.toHttpUrlOrNull() != null }
                ?: return@mapNotNull null
            url to ((obj["width"] as? JsonPrimitive)?.intOrNull ?: 0)
        }.maxByOrNull { it.second }?.first
    }

    private fun videoIdFromWatchUrl(raw: String): String? {
        val normalized = if (raw.startsWith("http://") || raw.startsWith("https://")) {
            raw
        } else {
            "https://www.youtube.com$raw"
        }
        return normalized.toHttpUrlOrNull()?.queryParameter("v")?.takeIf {
            VIDEO_ID_PATTERN.matches(it)
        }
    }

    private fun errorRank(error: TrailerError): Int = when (error) {
        TrailerError.AUTH -> 5
        TrailerError.RATE_LIMIT -> 4
        TrailerError.TIMEOUT -> 3
        TrailerError.INVALID_RESPONSE -> 2
        TrailerError.NETWORK -> 1
        TrailerError.EMPTY, TrailerError.RESOLVE_FAILED -> 0
    }

    companion object {
        private const val SEARCH_MAX_RESULTS = 10
        private const val SEARCH_FALLBACK_ENDPOINTS = 2
        private const val INNERTUBE_PUBLIC_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
        private const val API_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val VIDEO_ID_PATTERN = Regex("^[A-Za-z0-9_-]{6,20}$")
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val DEFAULT_JSON: Json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            isLenient = true
        }
        val DEFAULT_YOUTUBE_BASE_URL: HttpUrl = "https://www.youtube.com/".toHttpUrl()
        val DEFAULT_SEARCH_CLIENT: InnerTubeClient = InnerTubeClient(
            clientName = "WEB",
            clientVersion = "2.20250101.00.00",
            clientId = 1,
            userAgent = API_USER_AGENT,
        )
        val DEFAULT_PLAYER_CLIENTS: List<InnerTubeClient> = listOf(
            InnerTubeClient(
                clientName = "ANDROID_VR",
                clientVersion = "1.60.19",
                clientId = 28,
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12; GB) gzip",
                androidSdkVersion = 32,
                deviceMake = "Oculus",
                deviceModel = "Quest 3",
                osName = "Android",
                osVersion = "12",
            ),
            InnerTubeClient(
                clientName = "IOS",
                clientVersion = "19.45.4",
                clientId = 5,
                userAgent = "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X;)",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                osName = "iPhone",
                osVersion = "18.1.0.22B83",
            ),
            InnerTubeClient(
                clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                clientVersion = "2.0",
                clientId = 85,
                userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            ),
            InnerTubeClient(
                clientName = "ANDROID",
                clientVersion = "19.44.38",
                clientId = 3,
                userAgent = "com.google.android.youtube/19.44.38 (Linux; U; Android 11) gzip",
                androidSdkVersion = 30,
                deviceMake = "Google",
                deviceModel = "Pixel 7",
                osName = "Android",
                osVersion = "11",
            ),
        )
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
    fun provideTrailerRepository(limiter: ExternalRequestLimiter): TrailerRepository {
        val client = NetworkModule.buildExternalHttpClient(
            connectSeconds = NetworkModule.EXTERNAL_CONNECT_TIMEOUT_SECONDS,
            readSeconds = NetworkModule.EXTERNAL_READ_TIMEOUT_SECONDS,
            writeSeconds = NetworkModule.EXTERNAL_WRITE_TIMEOUT_SECONDS,
            tag = "YoutubeTrailerNetwork",
        )
        return YoutubeTrailerRepository(client = client, limiter = limiter)
    }
}
