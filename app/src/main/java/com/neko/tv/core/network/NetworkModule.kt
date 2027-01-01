package com.neko.tv.core.network

import android.content.Context
import android.os.SystemClock
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.network.cache.TtlCache
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Single Hilt module wiring OkHttp, Retrofit, EmbyApi and Coil.
 *
 * Coil's [ImageLoader] derives its client from the singleton [OkHttpClient], so image requests
 * share the connection pool and interceptors (Emby auth is host-scoped) while a dedicated
 * Dispatcher caps image concurrency at [MAX_CONCURRENT_IMAGE_REQUESTS].
 * Caches are bounded: memory cache uses ~15% of available app memory, disk cache is 128 MiB.
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    private const val IMAGE_MEMORY_CACHE_FRACTION = 0.15

    /** 128 MiB, above the 100 MB minimum required for artwork. */
    internal const val IMAGE_DISK_CACHE_BYTES: Long = 128L * 1024L * 1024L

    /** Maximum concurrent Coil image requests, enforced by the image client's Dispatcher. */
    internal const val MAX_CONCURRENT_IMAGE_REQUESTS: Int = 4

    private const val EMBY_CONNECTION_POOL_MAX_IDLE: Int = 8
    private const val EMBY_CONNECTION_POOL_KEEP_ALIVE_MINUTES: Long = 5L
    internal const val EXTERNAL_CONNECT_TIMEOUT_SECONDS: Long = 5L
    internal const val EXTERNAL_READ_TIMEOUT_SECONDS: Long = 10L
    internal const val EXTERNAL_WRITE_TIMEOUT_SECONDS: Long = 10L

    /** Dedicated third-party client: short timeouts and sanitized host/status logging only. */
    internal fun buildExternalHttpClient(
        connectSeconds: Long,
        readSeconds: Long,
        writeSeconds: Long,
        tag: String,
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(connectSeconds, TimeUnit.SECONDS)
        .readTimeout(readSeconds, TimeUnit.SECONDS)
        .writeTimeout(writeSeconds, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .addInterceptor(SanitizedExternalLoggingInterceptor(tag))
        .build()

    @Provides
    @Singleton
    fun provideNetworkTimeouts(): NetworkTimeouts = NetworkTimeouts()

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        // Emby's DeviceProfile requires explicit default values (e.g. hls/ts/h264, Method=External).
        encodeDefaults = true
    }

    @Provides
    @Singleton
    fun provideEmbyCache(): TtlCache<String, Any> = TtlCache()

    /** Separate bounded cache so TMDB/MDBList entries never evict Emby home/detail entries. */
    @Provides
    @Singleton
    @ExternalCache
    fun provideExternalCache(): TtlCache<String, Any> = TtlCache()

    @Provides
    @Singleton
    fun provideMonotonicClock(): MonotonicClock = MonotonicClock { SystemClock.elapsedRealtime() }

    /**
     * Five primary Emby/Auth interceptors are shared by both clients; only the transport retry
     * flag and HTTP method routing differ. GETs keep route fallback (IPv6 -> IPv4) and stale
     * pooled-connection recovery, while POST/DELETE can never be resent implicitly.
     */
    internal fun buildEmbyHttpClients(
        timeouts: NetworkTimeouts,
        baseUrlInterceptor: EmbyBaseUrlInterceptor,
        authInterceptor: EmbyAuthInterceptor,
        loggingInterceptor: EmbyNetworkLoggingInterceptor,
        unauthorizedInterceptor: EmbyUnauthorizedInterceptor,
    ): EmbyHttpClients {
        val connectionPool = ConnectionPool(
            EMBY_CONNECTION_POOL_MAX_IDLE,
            EMBY_CONNECTION_POOL_KEEP_ALIVE_MINUTES,
            TimeUnit.MINUTES,
        )
        fun build(retryOnConnectionFailure: Boolean): OkHttpClient = OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .connectTimeout(timeouts.connectSeconds, TimeUnit.SECONDS)
            .readTimeout(timeouts.readSeconds, TimeUnit.SECONDS)
            .writeTimeout(timeouts.writeSeconds, TimeUnit.SECONDS)
            .retryOnConnectionFailure(retryOnConnectionFailure)
            .addInterceptor(baseUrlInterceptor)
            .addInterceptor(authInterceptor)
            .addInterceptor(unauthorizedInterceptor)
            .addInterceptor(loggingInterceptor)
            .build()
        return EmbyHttpClients(
            readClient = build(retryOnConnectionFailure = true),
            mutationClient = build(retryOnConnectionFailure = false),
        )
    }

    @Provides
    @Singleton
    fun provideEmbyHttpClients(
        timeouts: NetworkTimeouts,
        baseUrlInterceptor: EmbyBaseUrlInterceptor,
        authInterceptor: EmbyAuthInterceptor,
        loggingInterceptor: EmbyNetworkLoggingInterceptor,
        unauthorizedInterceptor: EmbyUnauthorizedInterceptor,
    ): EmbyHttpClients = buildEmbyHttpClients(
        timeouts = timeouts,
        baseUrlInterceptor = baseUrlInterceptor,
        authInterceptor = authInterceptor,
        loggingInterceptor = loggingInterceptor,
        unauthorizedInterceptor = unauthorizedInterceptor,
    )

    @Provides
    @Singleton
    fun provideOkHttpClient(clients: EmbyHttpClients): OkHttpClient = clients.readClient

    /**
     * Coil image client: shares the singleton connection pool and interceptors (so Emby image
     * hosts still get auth headers, scoped by [EmbyAuthInterceptor]) while a dedicated Dispatcher
     * caps concurrent image requests without blocking OkHttp worker threads.
     */
    internal fun buildImageHttpClient(sharedClient: OkHttpClient): OkHttpClient =
        sharedClient.newBuilder()
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = MAX_CONCURRENT_IMAGE_REQUESTS
                    maxRequestsPerHost = MAX_CONCURRENT_IMAGE_REQUESTS
                },
            )
            .build()

    @Provides
    @Singleton
    fun provideRetrofit(
        clients: EmbyHttpClients,
        json: Json,
    ): Retrofit = Retrofit.Builder()
        // Placeholder only. EmbyBaseUrlInterceptor resolves relative calls against the active
        // session's serverUrl, so changing servers never requires rebuilding this singleton.
        .baseUrl(EmbyDefaults.PLACEHOLDER_BASE_URL)
        // GETs use the route-recovering read client; POST/DELETE use the strict client that never
        // resends a mutating request implicitly.
        .callFactory { request -> clients.newCallFor(request) }
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

    @Provides
    @Singleton
    fun provideEmbyApi(retrofit: Retrofit): EmbyApi = retrofit.create(EmbyApi::class.java)

    /**
     * Dedicated TMDB client: a separate OkHttp/Retrofit stack without the Emby base-URL/auth
     * interceptors so Emby tokens are never attached to or logged for TMDB requests.
     */
    @Provides
    @Singleton
    fun provideTmdbApi(
        json: Json,
        timeouts: NetworkTimeouts,
    ): com.neko.tv.core.tmdb.TmdbApi {
        val client = buildExternalHttpClient(
            connectSeconds = EXTERNAL_CONNECT_TIMEOUT_SECONDS,
            readSeconds = EXTERNAL_READ_TIMEOUT_SECONDS,
            writeSeconds = EXTERNAL_WRITE_TIMEOUT_SECONDS,
            tag = "TmdbNetwork",
        )
        return Retrofit.Builder()
            .baseUrl("https://api.themoviedb.org/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(com.neko.tv.core.tmdb.TmdbApi::class.java)
    }

    /**
     * Dedicated MDBList client (ratings only): separate OkHttp/Retrofit stack without Emby
     * interceptors or logging, so Emby tokens and the MDBList key are never logged.
     */
    @Provides
    @Singleton
    fun provideMdblistApi(
        json: Json,
        timeouts: NetworkTimeouts,
    ): com.neko.tv.core.mdblist.MdblistApi {
        val client = buildExternalHttpClient(
            connectSeconds = EXTERNAL_CONNECT_TIMEOUT_SECONDS,
            readSeconds = EXTERNAL_READ_TIMEOUT_SECONDS,
            writeSeconds = EXTERNAL_WRITE_TIMEOUT_SECONDS,
            tag = "MdblistNetwork",
        )
        return Retrofit.Builder()
            .baseUrl("https://api.mdblist.com/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(com.neko.tv.core.mdblist.MdblistApi::class.java)
    }

    @Provides
    @Singleton
    fun provideImageLoader(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
    ): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = buildImageHttpClient(okHttpClient)))
        }
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(context, IMAGE_MEMORY_CACHE_FRACTION)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(context.cacheDir.resolve("emby_image_cache").toOkioPath())
                .maxSizeBytes(IMAGE_DISK_CACHE_BYTES)
                .build()
        }
        .crossfade(true)
        .build()
}
