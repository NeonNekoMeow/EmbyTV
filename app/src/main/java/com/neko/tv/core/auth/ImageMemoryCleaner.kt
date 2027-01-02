package com.neko.tv.core.auth

import coil3.ImageLoader
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Clears only the in-memory Coil cache (never the disk cache or freshness index). */
fun interface ImageMemoryCleaner {
    fun clearMemory()

    companion object {
        val NoOp = ImageMemoryCleaner { }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object ImageMemoryCleanerModule {
    @Provides
    @Singleton
    fun provideImageMemoryCleaner(imageLoader: ImageLoader): ImageMemoryCleaner =
        ImageMemoryCleaner { imageLoader.memoryCache?.clear() }
}
