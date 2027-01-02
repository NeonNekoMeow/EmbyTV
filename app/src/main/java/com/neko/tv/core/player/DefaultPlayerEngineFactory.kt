package com.neko.tv.core.player

import android.content.Context
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.network.NetworkModule
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.OkHttpClient

/** Creates exactly one engine of the requested type; engines are never reused across switches. */
@Singleton
class DefaultPlayerEngineFactory @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val sessionProvider: SessionSnapshotProvider,
) : PlayerEngineFactory {

    /**
     * Media3-only client derived from the read client: inherits interceptors, retry policy and the
     * shared connection pool but uses an independent Dispatcher (so stream requests do not share
     * API per-host slots) and a long read timeout for streams that do not match Emby's
     * `/Videos/` path heuristic (for example external strm URLs).
     */
    private val playbackClient: OkHttpClient by lazy {
        NetworkModule.buildPlaybackHttpClient(okHttpClient)
            .newBuilder()
            .readTimeout(PLAYBACK_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    override fun create(type: PlayerEngineType): PlayerEngine = when (type) {
        PlayerEngineType.MEDIA3 -> Media3PlayerEngine(context, playbackClient)
        PlayerEngineType.MPV -> MpvPlayerEngine(context, MpvLibBridge, sessionProvider)
    }

    override fun create(type: PlayerEngineType, config: EnginePlaybackConfig): PlayerEngine =
        when (type) {
            PlayerEngineType.MEDIA3 -> Media3PlayerEngine(context, playbackClient, config)
            PlayerEngineType.MPV -> MpvPlayerEngine(context, MpvLibBridge, sessionProvider, config)
        }

    companion object {
        const val PLAYBACK_READ_TIMEOUT_SECONDS: Long = 120L
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlayerEngineModule {
    @Binds
    @Singleton
    abstract fun bindPlayerEngineFactory(impl: DefaultPlayerEngineFactory): PlayerEngineFactory
}
