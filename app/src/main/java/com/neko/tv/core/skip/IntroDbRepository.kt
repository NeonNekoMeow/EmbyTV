package com.neko.tv.core.skip

import android.content.Context
import com.neko.tv.BuildConfig
import com.neko.tv.core.common.WallClock
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.network.NetworkModule
import com.neko.tv.core.network.cache.AtomicJsonFile
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * TheIntroDB API v4 read-only client. Uses its own OkHttp stack (never the Emby interceptors),
 * the shared external concurrency limiter, a bounded disk cache and no automatic retries.
 * Logs only outcome/count/latency; never URLs, ids, titles or response bodies.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IntroDbHttpClient

@Singleton
class IntroDbRepository(
    private val client: OkHttpClient,
    private val limiter: ExternalRequestLimiter,
    private val cache: IntroDbCacheStore,
    private val baseUrl: HttpUrl = DEFAULT_BASE_URL,
    private val userAgent: String = "NekoTV/${BuildConfig.VERSION_NAME}",
    private val json: Json = DEFAULT_JSON,
) : SkipSegmentSource {

    override suspend fun lookup(request: SkipLookupRequest): SkipLookupResult {
        val key = request.cacheKey()
        cache.get(key)?.let { cached ->
            return if (cached.noData) SkipLookupResult.NoData else SkipLookupResult.Success(cached.segments)
        }
        val result = fetch(request)
        when (result) {
            is SkipLookupResult.Success -> cache.put(key, result.segments)
            SkipLookupResult.NoData -> cache.putNoData(key)
            SkipLookupResult.Failure -> Unit
        }
        return result
    }

    private suspend fun fetch(request: SkipLookupRequest): SkipLookupResult {
        val startedAt = System.nanoTime()
        return try {
            val url = buildUrl(request)
            val result = limiter.withPermit {
                val httpRequest = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", userAgent)
                    .get()
                    .build()
                awaitResponse(client, httpRequest)
            }
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
            DiagnosticLog.i(
                TAG,
                "IntroDB lookup ${result.label()} in ${elapsedMs}ms",
            )
            result
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: IOException) {
            DiagnosticLog.w(TAG, "IntroDB lookup failed: network")
            SkipLookupResult.Failure
        } catch (_: Throwable) {
            DiagnosticLog.w(TAG, "IntroDB lookup failed: invalid response")
            SkipLookupResult.Failure
        }
    }

    private suspend fun awaitResponse(
        client: OkHttpClient,
        request: Request,
    ): SkipLookupResult = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val token = continuation.tryResume(SkipLookupResult.Failure) ?: return
                continuation.completeResume(token)
            }

            override fun onResponse(call: Call, response: Response) {
                val outcome = try {
                    response.use { result ->
                        when {
                            result.code == 404 -> SkipLookupResult.NoData
                            result.isSuccessful -> parseBody(result.body?.string().orEmpty())
                            else -> SkipLookupResult.Failure
                        }
                    }
                } catch (_: Throwable) {
                    SkipLookupResult.Failure
                }
                val token = continuation.tryResume(outcome) ?: return
                continuation.completeResume(token)
            }
        })
    }

    private fun buildUrl(request: SkipLookupRequest): HttpUrl {
        val builder = baseUrl.newBuilder().addPathSegment("media")
        when (request.mediaId.type) {
            SkipMediaIdType.TVDB -> builder.addQueryParameter("tvdb_id", request.mediaId.value)
            SkipMediaIdType.TMDB -> builder.addQueryParameter("tmdb_id", request.mediaId.value)
            SkipMediaIdType.IMDB -> builder.addQueryParameter("imdb_id", request.mediaId.value)
        }
        if (request.isEpisode) {
            builder.addQueryParameter("season", request.seasonNumber.toString())
            builder.addQueryParameter("episode", request.episodeNumber.toString())
            request.episodeTitle?.takeIf { it.isNotBlank() }?.let {
                builder.addQueryParameter("episode_name", it)
            }
        }
        // 0 means "select the unknown-duration release" to IntroDB, so omit it when unknown.
        if (request.durationMs > 0L) {
            builder.addQueryParameter("duration_ms", request.durationMs.toString())
        }
        return builder.build()
    }

    private fun parseBody(body: String): SkipLookupResult {
        val dto = runCatching { json.decodeFromString(IntroDbMediaDto.serializer(), body) }.getOrNull()
            ?: return SkipLookupResult.Failure
        val segments = ArrayList<SkipSegment>()
        dto.intro.orEmpty().forEachIndexed { index, item ->
            val start = (item.startMs ?: 0L).coerceAtLeast(0L)
            val end = item.endMs ?: 0L
            if (item.startMs != null && item.startMs < 0L) return@forEachIndexed
            if (end > start) {
                segments += SkipSegment(
                    id = "intro:$index:$start:$end",
                    kind = SkipSegmentKind.INTRO,
                    startMs = start,
                    endMs = end,
                )
            }
        }
        dto.credits.orEmpty().forEachIndexed { index, item ->
            val start = item.startMs ?: return@forEachIndexed
            if (start <= 0L) return@forEachIndexed
            val rawEnd = item.endMs
            if (rawEnd != null && rawEnd <= 0L) return@forEachIndexed
            if (rawEnd != null && rawEnd <= start) return@forEachIndexed
            segments += SkipSegment(
                id = "credits:$index:$start:${rawEnd?.toString() ?: "eof"}",
                kind = SkipSegmentKind.CREDITS,
                startMs = start,
                endMs = rawEnd,
            )
        }
        return if (segments.isEmpty()) SkipLookupResult.NoData else SkipLookupResult.Success(segments)
    }

    private fun SkipLookupResult.label(): String = when (this) {
        is SkipLookupResult.Success -> "ok segments=${segments.size}"
        SkipLookupResult.NoData -> "no-data"
        SkipLookupResult.Failure -> "failure"
    }

    companion object {
        const val TAG = "IntroDb"
        const val DEFAULT_CACHE_TTL_MILLIS = IntroDbCacheStore.TTL_MILLIS
        val DEFAULT_BASE_URL: HttpUrl = "https://api.theintrodb.org/v4/".toHttpUrl()
        val DEFAULT_JSON: Json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    }
}

@Serializable
internal data class IntroDbMediaDto(
    val intro: List<IntroDbSegmentDto>? = null,
    val credits: List<IntroDbSegmentDto>? = null,
)

@Serializable
internal data class IntroDbSegmentDto(
    @SerialName("start_ms") val startMs: Long? = null,
    @SerialName("end_ms") val endMs: Long? = null,
)

@Module
@InstallIn(SingletonComponent::class)
abstract class SkipBindingsModule {
    @Binds
    @Singleton
    abstract fun bindSkipSegmentSource(impl: IntroDbRepository): SkipSegmentSource
}

@Module
@InstallIn(SingletonComponent::class)
object SkipNetworkModule {
    @Provides
    @Singleton
    @IntroDbHttpClient
    fun provideIntroDbClient(): OkHttpClient =
        NetworkModule.buildExternalHttpClient(
            connectSeconds = 5L,
            readSeconds = 10L,
            writeSeconds = 10L,
            tag = "IntroDbNetwork",
        ).newBuilder()
            .callTimeout(15L, TimeUnit.SECONDS)
            .build()

    @Provides
    @Singleton
    fun provideIntroDbCacheStore(
        @ApplicationContext context: Context,
        wallClock: WallClock,
    ): IntroDbCacheStore = IntroDbCacheStore(
        AtomicJsonFile(File(context.filesDir, IntroDbCacheStore.FILE_RELATIVE_PATH)),
        wallClock,
    )

    @Provides
    @Singleton
    fun provideIntroDbRepository(
        @IntroDbHttpClient client: OkHttpClient,
        limiter: ExternalRequestLimiter,
        cache: IntroDbCacheStore,
    ): IntroDbRepository = IntroDbRepository(client, limiter, cache)
}
