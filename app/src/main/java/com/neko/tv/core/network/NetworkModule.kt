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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Single Hilt module wiring OkHttp, Retrofit, EmbyApi and Coil.
 *
 * Coil's [ImageLoader] is built from the exact same singleton [OkHttpClient] used by the API,
 * so image requests automatically receive Emby auth headers and share the connection pool.
 * Caches are bounded: memory cache uses ~15% of available app memory, disk cache is 128 MiB.
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    private const val IMAGE_MEMORY_CACHE_FRACTION = 0.15

    /** 128 MiB, above the 100 MB minimum required for artwork. */
    internal const val IMAGE_DISK_CACHE_BYTES: Long = 128L * 1024L * 1024L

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

    @Provides
    @Singleton
    fun provideMonotonicClock(): MonotonicClock = MonotonicClock { SystemClock.elapsedRealtime() }

    @Provides
    @Singleton
    fun provideOkHttpClient(
        timeouts: NetworkTimeouts,
        baseUrlInterceptor: EmbyBaseUrlInterceptor,
        authInterceptor: EmbyAuthInterceptor,
        loggingInterceptor: EmbyNetworkLoggingInterceptor,
        limiter: NetworkRequestLimiter,
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(timeouts.connectSeconds, TimeUnit.SECONDS)
        .readTimeout(timeouts.readSeconds, TimeUnit.SECONDS)
        .writeTimeout(timeouts.writeSeconds, TimeUnit.SECONDS)
        // Transport-level retries are disabled so a login/logout POST can never be resent
        // implicitly. Stage 2 failures are surfaced to the user for explicit manual retry.
        .retryOnConnectionFailure(false)
        .addInterceptor(baseUrlInterceptor)
        .addInterceptor(authInterceptor)
        .addInterceptor(loggingInterceptor)
        // Coil image calls reuse this client; gate /Images/ requests with the global Semaphore(4).
        .addInterceptor(EmbyImageConcurrencyInterceptor(limiter))
        .build()

    @Provides
    @Singleton
    fun provideRetrofit(
        okHttpClient: OkHttpClient,
        json: Json,
    ): Retrofit = Retrofit.Builder()
        // Placeholder only. EmbyBaseUrlInterceptor resolves relative calls against the active
        // session's serverUrl, so changing servers never requires rebuilding this singleton.
        .baseUrl(EmbyDefaults.PLACEHOLDER_BASE_URL)
        .client(okHttpClient)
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
        val client = OkHttpClient.Builder()
            .connectTimeout(timeouts.connectSeconds, TimeUnit.SECONDS)
            .readTimeout(timeouts.readSeconds, TimeUnit.SECONDS)
            .writeTimeout(timeouts.writeSeconds, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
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
        val client = OkHttpClient.Builder()
            .connectTimeout(timeouts.connectSeconds, TimeUnit.SECONDS)
            .readTimeout(timeouts.readSeconds, TimeUnit.SECONDS)
            .writeTimeout(timeouts.writeSeconds, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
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
            add(OkHttpNetworkFetcherFactory(callFactory = okHttpClient))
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
