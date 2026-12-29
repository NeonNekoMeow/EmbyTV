package com.example.embytv.core.datastore

/**
 * Persistence contract for the authenticated session. Production code uses [SessionStore]
 * (DataStore-backed); JVM tests can supply a deterministic in-memory implementation.
 */
interface SessionPersistence : SessionSnapshotProvider {

    /** Loads the persisted snapshot once and returns the restored session, if complete. */
    suspend fun loadSession(): AuthSession?

    /** Persists a complete authenticated session and publishes it before returning. */
    suspend fun saveSession(session: AuthSession)

    /**
     * Publishes a session into the in-memory snapshot only (interceptors see it immediately)
     * without writing the token to DataStore; used when auto login is disabled so a restart
     * never restores the session.
     */
    suspend fun saveSessionInMemory(session: AuthSession)

    /** Removes session fields but keeps the stable random device id. */
    suspend fun clearSession()
}
