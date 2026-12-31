package com.neko.tv.core.datastore

import com.neko.tv.core.auth.DataStoreSavedServerStore
import com.neko.tv.core.auth.SavedServerStore
import dagger.Binds
import dagger.Module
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
}
