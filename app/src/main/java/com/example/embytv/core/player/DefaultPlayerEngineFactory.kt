package com.example.embytv.core.player

import android.content.Context
import com.example.embytv.core.datastore.SessionSnapshotProvider
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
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

    override fun create(type: PlayerEngineType): PlayerEngine = when (type) {
        PlayerEngineType.MEDIA3 -> Media3PlayerEngine(context, okHttpClient)
        PlayerEngineType.MPV -> MpvPlayerEngine(context, MpvLibBridge, sessionProvider)
    }

    override fun create(type: PlayerEngineType, config: EnginePlaybackConfig): PlayerEngine =
        when (type) {
            PlayerEngineType.MEDIA3 -> Media3PlayerEngine(context, okHttpClient, config)
            PlayerEngineType.MPV -> MpvPlayerEngine(context, MpvLibBridge, sessionProvider, config)
        }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlayerEngineModule {
    @Binds
    @Singleton
    abstract fun bindPlayerEngineFactory(impl: DefaultPlayerEngineFactory): PlayerEngineFactory
}
