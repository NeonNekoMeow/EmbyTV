package com.neko.tv.core.datastore

import com.neko.tv.core.auth.DataStoreSavedServerStore
import com.neko.tv.core.auth.LaunchTimeouts
import com.neko.tv.core.auth.LogoutTimeouts
import com.neko.tv.core.auth.SavedServerStore
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Binds the network-facing snapshot and session persistence contracts to the singleton store. */
@Module
@InstallIn(SingletonComponent::class)
abstract class SessionModule {

    @Binds
    @Singleton
    abstract fun bindSessionSnapshotProvider(impl: SessionStore): SessionSnapshotProvider

    @Binds
    @Singleton
    abstract fun bindSessionPersistence(impl: SessionStore): SessionPersistence

    @Binds
    @Singleton
    abstract fun bindSavedServerStore(impl: DataStoreSavedServerStore): SavedServerStore

    companion object {
        /** Launch verification limits: 8s connect phase, 12s whole launch (no real config yet). */
        @Provides
        @Singleton
        fun provideLaunchTimeouts(): LaunchTimeouts = LaunchTimeouts()

        /** Best-effort logout POST limit; local session cleanup proceeds regardless. */
        @Provides
        @Singleton
        fun provideLogoutTimeouts(): LogoutTimeouts = LogoutTimeouts()
    }
}
