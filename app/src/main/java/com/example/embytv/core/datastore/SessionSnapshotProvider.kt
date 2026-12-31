package com.example.embytv.core.datastore

/**
 * Read-side contract consumed by the network layer. [SessionStore] is the production
 * implementation; unit tests can provide a lightweight fake to verify interceptors.
 */
interface SessionSnapshotProvider {
    /** Current session / device id snapshot. Must be safe to call from any thread. */
    fun currentSnapshot(): SessionSnapshot

    /**
     * Non-blocking view of the in-memory snapshot; returns null when the backing store has not
     * been loaded yet. Crash reporting must never block on disk I/O while the process is dying.
     */
    fun peekSnapshot(): SessionSnapshot? = currentSnapshot()

    /** Returns the persisted random device id, generating it once if necessary. */
    suspend fun getOrCreateDeviceId(): String
}
