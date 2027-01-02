package com.neko.tv.core.subtitles

import android.content.Context
import com.neko.tv.BuildConfig
import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.network.NetworkModule
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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

/** Request for an online subtitle search (OpenSubtitles REST v1). */
data class SubtitleSearchRequest(
    val query: String,
    val languages: List<String> = emptyList(),
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val year: Int? = null,
)

/** One downloadable subtitle entry normalized for the TV UI. */
data class SubtitleSearchResult(
    val fileId: Long,
    val fileName: String,
    val language: String,
    val format: String,
    val release: String? = null,
    val downloadCount: Int = 0,
    val hearingImpaired: Boolean = false,
    val forced: Boolean = false,
    val featureTitle: String? = null,
)

/** A subtitle file downloaded into the app cache; [file] is the final non-empty file. */
data class DownloadedSubtitle(
    val file: File,
    val fileName: String,
    val format: String,
    val language: String,
) {
    val displayName: String get() = fileName
}

enum class SubtitleError {
    NOT_CONFIGURED,
    AUTH,
    RATE_LIMIT,
    TIMEOUT,
    NETWORK,
    INVALID_RESPONSE,
    EMPTY,
    DOWNLOAD_FAILED,
    FILE_TOO_LARGE,
}

sealed interface SubtitleResult<out T> {
    data class Success<T>(val value: T) : SubtitleResult<T>
    data class Failure(val error: SubtitleError) : SubtitleResult<Nothing>
}

interface SubtitleRepository {
    suspend fun isConfigured(): Boolean

    suspend fun search(request: SubtitleSearchRequest): SubtitleResult<List<SubtitleSearchResult>>

    suspend fun download(result: SubtitleSearchResult): SubtitleResult<DownloadedSubtitle>
}

/** Used by secondary/test constructors; behaves as an unconfigured provider. */
object NoOpSubtitleRepository : SubtitleRepository {
    override suspend fun isConfigured(): Boolean = false

    override suspend fun search(request: SubtitleSearchRequest): SubtitleResult<List<SubtitleSearchResult>> =
        SubtitleResult.Failure(SubtitleError.NOT_CONFIGURED)

    override suspend fun download(result: SubtitleSearchResult): SubtitleResult<DownloadedSubtitle> =
        SubtitleResult.Failure(SubtitleError.NOT_CONFIGURED)
}

/**
 * OpenSubtitles.com REST v1 client isolated from the Emby network stack: no Emby auth headers,
 * no request/response logging, and no API key in URLs.
 */
class OpenSubtitlesRepository(
    private val client: OkHttpClient,
    private val keyProvider: SubtitleApiKeyProvider,
    private val cacheDir: File,
    private val json: Json = DEFAULT_JSON,
    private val baseUrl: HttpUrl = DEFAULT_BASE_URL,
    private val userAgent: String = "NekoTV/${BuildConfig.VERSION_NAME}",
    private val downloadClient: OkHttpClient = client,
    private val maxSubtitleBytes: Long = DEFAULT_MAX_SUBTITLE_BYTES,
    private val limiter: ExternalRequestLimiter = ExternalRequestLimiter(),
) : SubtitleRepository {

    private val guardedDownloadClient: OkHttpClient by lazy {
        downloadClient.newBuilder()
            .callTimeout(DOWNLOAD_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                // Redirects are re-checked per hop: an untrusted target never receives the key.
                if (isAllowedDownloadUrl(request.url, baseUrl)) {
                    chain.proceed(request)
                } else {
                    chain.proceed(request.newBuilder().removeHeader(API_KEY_HEADER).build())
                }
            }
            .build()
    }

    override suspend fun isConfigured(): Boolean = apiKeyOrEmpty().isNotEmpty()

    private suspend fun apiKeyOrEmpty(): String = try {
        keyProvider.apiKey().trim()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        ""
    }

    private fun readLimitedBody(response: Response): String {
        val body = response.body ?: return ""
        if (body.contentLength() > MAX_JSON_RESPONSE_BYTES) {
            error("Subtitle JSON response too large")
        }
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        body.byteStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_JSON_RESPONSE_BYTES) {
                    error("Subtitle JSON response too large")
                }
                output.write(buffer, 0, read)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }

    override suspend fun search(
        request: SubtitleSearchRequest,
    ): SubtitleResult<List<SubtitleSearchResult>> {
        val key = apiKeyOrEmpty()
        if (key.isEmpty()) return SubtitleResult.Failure(SubtitleError.NOT_CONFIGURED)
        val query = request.query.trim()
        if (query.isEmpty() && request.seasonNumber == null && request.episodeNumber == null) {
            return SubtitleResult.Failure(SubtitleError.EMPTY)
        }
        val url = searchUrl(request)
        val httpRequest = Request.Builder()
            .url(url)
            .header("Api-Key", key)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .get()
            .build()
        val body = when (val textResult = executeText(httpRequest)) {
            is SubtitleResult.Success -> textResult.value
            is SubtitleResult.Failure -> return textResult
        }
        val response = runCatching {
            json.decodeFromString(OpenSubtitlesSearchResponse.serializer(), body)
        }.getOrElse { return SubtitleResult.Failure(SubtitleError.INVALID_RESPONSE) }
        val results = response.data.mapNotNull { item -> item.toResult() }
        return SubtitleResult.Success(results)
    }

    override suspend fun download(
        result: SubtitleSearchResult,
    ): SubtitleResult<DownloadedSubtitle> {
        val key = apiKeyOrEmpty()
        if (key.isEmpty()) return SubtitleResult.Failure(SubtitleError.NOT_CONFIGURED)
        val payload = json.encodeToString(OpenSubtitlesDownloadRequest(fileId = result.fileId))
            .toRequestBody(JSON_MEDIA_TYPE)
        val url = baseUrl.newBuilder()
            .addPathSegment("download")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Api-Key", key)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .post(payload)
            .build()
        val body = when (val textResult = executeText(request)) {
            is SubtitleResult.Success -> textResult.value
            is SubtitleResult.Failure -> return textResult
        }
        val parsed = runCatching {
            json.decodeFromString(OpenSubtitlesDownloadResponse.serializer(), body)
        }.getOrElse { return SubtitleResult.Failure(SubtitleError.INVALID_RESPONSE) }
        val link = parsed.link?.trim().orEmpty()
        if (link.isEmpty()) return SubtitleResult.Failure(SubtitleError.DOWNLOAD_FAILED)
        val parsedLink = link.toHttpUrlOrNull()
        if (parsedLink == null || !isAllowedDownloadUrl(parsedLink, baseUrl)) {
            return SubtitleResult.Failure(SubtitleError.DOWNLOAD_FAILED)
        }

        return performFileDownload(
            link = link,
            key = key,
            result = result,
            responseFileName = parsed.fileName,
        )
    }

    private suspend fun performFileDownload(
        link: String,
        key: String,
        result: SubtitleSearchResult,
        responseFileName: String?,
    ): SubtitleResult<DownloadedSubtitle> = limiter.withPermit {
        val downloadRequest = Request.Builder()
            .url(link)
            .header(API_KEY_HEADER, key)
            .header("User-Agent", userAgent)
            .header("Accept", "*/*")
            .get()
            .build()
        suspendCancellableCoroutine { continuation ->
            val call = guardedDownloadClient.newCall(downloadRequest)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    val token = continuation.tryResume(
                        SubtitleResult.Failure(
                            if (e is SocketTimeoutException) SubtitleError.TIMEOUT else SubtitleError.NETWORK,
                        ),
                    ) ?: return
                    continuation.completeResume(token)
                }

                override fun onResponse(call: Call, response: Response) {
                    val outcome = try {
                        response.use { handleDownloadResponse(it, result, responseFileName, continuation) }
                    } catch (_: SocketTimeoutException) {
                        SubtitleResult.Failure(SubtitleError.TIMEOUT)
                    } catch (_: IOException) {
                        SubtitleResult.Failure(SubtitleError.NETWORK)
                    } catch (_: Throwable) {
                        SubtitleResult.Failure(SubtitleError.DOWNLOAD_FAILED)
                    }
                    if (outcome == null) return
                    val token = continuation.tryResume(outcome) ?: return
                    continuation.completeResume(token)
                }
            })
        }
    }

    /**
     * Streams the downloaded body to a `.part` file while checking [limit] cancellation between
     * chunks. Returns null when cancelled (the continuation owns the final cancellation result).
     */
    private fun handleDownloadResponse(
        response: Response,
        result: SubtitleSearchResult,
        responseFileName: String?,
        continuation: kotlinx.coroutines.CancellableContinuation<SubtitleResult<DownloadedSubtitle>>,
    ): SubtitleResult<DownloadedSubtitle>? {
        if (!response.isSuccessful) {
            return SubtitleResult.Failure(
                errorForCode(response.code, fallback = SubtitleError.DOWNLOAD_FAILED),
            )
        }
        val responseBody = response.body ?: return SubtitleResult.Failure(SubtitleError.DOWNLOAD_FAILED)
        if (responseBody.contentLength() > maxSubtitleBytes) {
            return SubtitleResult.Failure(SubtitleError.FILE_TOO_LARGE)
        }
        cacheDir.mkdirs()
        val safeName = sanitizeFileName(responseFileName ?: result.fileName, result.format)
        val targetFile = File(cacheDir, "${result.fileId}-$safeName")
        val tempFile = File(cacheDir, "${targetFile.name}.part")
        var total = 0L
        var tooLarge = false
        try {
            tempFile.outputStream().use { output ->
                responseBody.byteStream().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (continuation.isActive) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > maxSubtitleBytes) {
                            tooLarge = true
                            break
                        }
                        output.write(buffer, 0, read)
                    }
                    if (continuation.isActive) output.flush()
                }
            }
        } catch (timeout: SocketTimeoutException) {
            tempFile.delete()
            return SubtitleResult.Failure(SubtitleError.TIMEOUT)
        } catch (_: IOException) {
            tempFile.delete()
            return SubtitleResult.Failure(SubtitleError.NETWORK)
        } catch (_: Throwable) {
            tempFile.delete()
            return SubtitleResult.Failure(SubtitleError.DOWNLOAD_FAILED)
        }
        if (!continuation.isActive) {
            tempFile.delete()
            return null
        }
        if (tooLarge) {
            tempFile.delete()
            return SubtitleResult.Failure(SubtitleError.FILE_TOO_LARGE)
        }
        if (total <= 0L) {
            tempFile.delete()
            return SubtitleResult.Failure(SubtitleError.DOWNLOAD_FAILED)
        }
        try {
            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
        } catch (_: Throwable) {
            tempFile.delete()
            targetFile.delete()
            return SubtitleResult.Failure(SubtitleError.DOWNLOAD_FAILED)
        }
        return SubtitleResult.Success(
            DownloadedSubtitle(
                file = targetFile,
                fileName = safeName,
                format = extensionOrFallback(safeName, result.format),
                language = result.language,
            ),
        )
    }

    private suspend fun executeText(request: Request): SubtitleResult<String> =
        limiter.withPermit {
            suspendCancellableCoroutine { continuation ->
                val call = client.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        val token = continuation.tryResume(
                            SubtitleResult.Failure(
                                if (e is SocketTimeoutException) SubtitleError.TIMEOUT else SubtitleError.NETWORK,
                            ),
                        ) ?: return
                        continuation.completeResume(token)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val outcome = try {
                            response.use { result ->
                                if (!result.isSuccessful) {
                                    SubtitleResult.Failure(errorForCode(result.code))
                                } else {
                                    val body = readLimitedBody(result)
                                    if (body.isBlank()) {
                                        SubtitleResult.Failure(SubtitleError.INVALID_RESPONSE)
                                    } else {
                                        SubtitleResult.Success(body)
                                    }
                                }
                            }
                        } catch (_: SocketTimeoutException) {
                            SubtitleResult.Failure(SubtitleError.TIMEOUT)
                        } catch (_: IOException) {
                            SubtitleResult.Failure(SubtitleError.NETWORK)
                        } catch (_: Throwable) {
                            SubtitleResult.Failure(SubtitleError.INVALID_RESPONSE)
                        }
                        val token = continuation.tryResume(outcome) ?: return
                        continuation.completeResume(token)
                    }
                })
            }
        }

    private fun errorForCode(code: Int, fallback: SubtitleError = SubtitleError.NETWORK): SubtitleError =
        when (code) {
            401, 403 -> SubtitleError.AUTH
            429 -> SubtitleError.RATE_LIMIT
            else -> if (fallback == SubtitleError.DOWNLOAD_FAILED) fallback else SubtitleError.NETWORK
        }

    private fun searchUrl(request: SubtitleSearchRequest): HttpUrl {
        val builder = baseUrl.newBuilder().addPathSegment("subtitles")
        request.query.trim().takeIf { it.isNotEmpty() }?.let { builder.addQueryParameter("query", it) }
        if (request.languages.isNotEmpty()) {
            builder.addQueryParameter("languages", request.languages.joinToString(","))
        }
        request.seasonNumber?.let { builder.addQueryParameter("season_number", it.toString()) }
        request.episodeNumber?.let { builder.addQueryParameter("episode_number", it.toString()) }
        request.year?.let { builder.addQueryParameter("year", it.toString()) }
        builder.addQueryParameter("order_by", "download_count")
        builder.addQueryParameter("order_direction", "desc")
        return builder.build()
    }

    private fun OpenSubtitlesSearchItem.toResult(): SubtitleSearchResult? {
        val attrs = attributes ?: return null
        val file = attrs.files.firstOrNull() ?: return null
        val fileId = file.fileId ?: return null
        val name = file.fileName?.trim()?.takeIf { it.isNotEmpty() } ?: "subtitle"
        val language = attrs.language.trim().ifEmpty { "und" }
        val featureTitle = attrs.featureDetails?.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: attrs.featureDetails?.movieName?.trim()?.takeIf { it.isNotEmpty() }
        return SubtitleSearchResult(
            fileId = fileId,
            fileName = name,
            language = language,
            format = extensionOrFallback(name, "srt"),
            release = attrs.release?.trim()?.takeIf { it.isNotEmpty() } ?: featureTitle,
            downloadCount = attrs.downloadCount,
            hearingImpaired = attrs.hearingImpaired,
            forced = attrs.forced || attrs.foreignPartsOnly,
            featureTitle = featureTitle,
        )
    }

    @Serializable
    private data class OpenSubtitlesSearchResponse(
        @SerialName("data") val data: List<OpenSubtitlesSearchItem> = emptyList(),
    )

    @Serializable
    private data class OpenSubtitlesSearchItem(
        @SerialName("attributes") val attributes: OpenSubtitlesAttributes? = null,
    )

    @Serializable
    private data class OpenSubtitlesAttributes(
        @SerialName("language") val language: String = "",
        @SerialName("download_count") val downloadCount: Int = 0,
        @SerialName("release") val release: String? = null,
        @SerialName("hearing_impaired") val hearingImpaired: Boolean = false,
        @SerialName("foreign_parts_only") val foreignPartsOnly: Boolean = false,
        @SerialName("forced") val forced: Boolean = false,
        @SerialName("files") val files: List<OpenSubtitlesFile> = emptyList(),
        @SerialName("feature_details") val featureDetails: OpenSubtitlesFeatureDetails? = null,
    )

    @Serializable
    private data class OpenSubtitlesFile(
        @SerialName("file_id") val fileId: Long? = null,
        @SerialName("file_name") val fileName: String? = null,
    )

    @Serializable
    private data class OpenSubtitlesFeatureDetails(
        @SerialName("title") val title: String? = null,
        @SerialName("movie_name") val movieName: String? = null,
        @SerialName("year") val year: Int? = null,
    )

    @Serializable
    private data class OpenSubtitlesDownloadRequest(
        @SerialName("file_id") val fileId: Long,
    )

    @Serializable
    private data class OpenSubtitlesDownloadResponse(
        @SerialName("link") val link: String? = null,
        @SerialName("file_name") val fileName: String? = null,
    )

    companion object {
        private const val API_KEY_HEADER = "Api-Key"
        private const val DOWNLOAD_CALL_TIMEOUT_SECONDS: Long = 60L
        private const val MAX_JSON_RESPONSE_BYTES: Long = 4L * 1024L * 1024L
        val DEFAULT_BASE_URL: HttpUrl = "https://api.opensubtitles.com/api/v1/".toHttpUrl()
        const val DEFAULT_MAX_SUBTITLE_BYTES: Long = 10L * 1024L * 1024L
        val DEFAULT_JSON: Json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            isLenient = true
        }
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * A download link is trusted only when it uses the same scheme/port/host family as the
         * configured API base URL. OpenSubtitles returns links on sibling subdomains such as
         * `dl.opensubtitles.com`; subdomain matching is limited to the base host's registrable
         * suffix, while localhost/IP hosts require an exact match.
         */
        internal fun isAllowedDownloadUrl(url: HttpUrl, baseUrl: HttpUrl): Boolean {
            if (url.scheme != baseUrl.scheme) return false
            if (url.port != baseUrl.port) return false
            return isAllowedDownloadHost(url.host, baseUrl.host)
        }

        internal fun isAllowedDownloadHost(host: String, baseHost: String): Boolean {
            val candidate = host.lowercase(Locale.ROOT)
            val base = baseHost.lowercase(Locale.ROOT)
            if (candidate == base) return true
            if (base == "localhost" || base.contains(':') || base.all { it.isDigit() || it == '.' }) {
                return false
            }
            val labels = base.split('.').filter { it.isNotEmpty() }
            if (labels.size < 2) return false
            val suffix = labels.takeLast(2).joinToString(".")
            return candidate == suffix || candidate.endsWith(".$suffix")
        }

        internal fun extensionOrFallback(fileName: String, fallback: String): String {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            val supported = setOf("srt", "vtt", "ass", "ssa", "sub")
            if (ext in supported) return ext
            val fallbackExt = fallback.lowercase()
            return if (fallbackExt in supported) fallbackExt else "srt"
        }

        internal fun sanitizeFileName(raw: String, format: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
            val cleaned = base.map { ch ->
                if (ch.isLetterOrDigit() || ch in "._-" ) ch else '_'
            }.joinToString("").trim('_', '.')
            val safeBase = cleaned.ifEmpty { "subtitle" }.take(120)
            return if ('.' in safeBase && safeBase.substringAfterLast('.').lowercase() in
                setOf("srt", "vtt", "ass", "ssa", "sub")
            ) {
                safeBase
            } else {
                "$safeBase.${extensionOrFallback("x.$format", "srt")}"
            }
        }


    }
}

@Module
@InstallIn(SingletonComponent::class)
object SubtitleModule {
    @Provides
    @Singleton
    fun provideSubtitleRepository(
        @ApplicationContext context: Context,
        keyProvider: SubtitleApiKeyProvider,
        limiter: ExternalRequestLimiter,
    ): SubtitleRepository {
        val client = NetworkModule.buildExternalHttpClient(
            connectSeconds = NetworkModule.EXTERNAL_CONNECT_TIMEOUT_SECONDS,
            readSeconds = NetworkModule.EXTERNAL_READ_TIMEOUT_SECONDS,
            writeSeconds = NetworkModule.EXTERNAL_WRITE_TIMEOUT_SECONDS,
            tag = "OpenSubtitlesNetwork",
        )
        return OpenSubtitlesRepository(
            client = client,
            keyProvider = keyProvider,
            cacheDir = File(context.cacheDir, "subtitles"),
            json = OpenSubtitlesRepository.DEFAULT_JSON,
            userAgent = "NekoTV/${BuildConfig.VERSION_NAME}",
            limiter = limiter,
        )
    }
}
