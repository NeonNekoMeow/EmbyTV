package com.neko.tv.testutil

import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionPersistence
import com.neko.tv.core.datastore.SessionSnapshot

/** In-memory [SessionPersistence] shared by ViewModel/repository tests. */
class FakeSessionPersistence(
    initial: AuthSession? = null,
    var deviceId: String? = null,
) : SessionPersistence {
    @Volatile
    var session: AuthSession? = initial

    override fun currentSnapshot(): SessionSnapshot =
        SessionSnapshot(session = session, deviceId = deviceId)

    override suspend fun getOrCreateDeviceId(): String {
        deviceId?.let { return it }
        return "generated-device-uuid".also { deviceId = it }
    }

    override suspend fun loadSession(): AuthSession? = session

    override suspend fun saveSession(session: AuthSession) {
        this.session = session
        if (deviceId == null) deviceId = session.deviceId
    }

    override suspend fun saveSessionInMemory(session: AuthSession) {
        this.session = session
        if (deviceId == null) deviceId = session.deviceId
    }

    override suspend fun clearSession() {
        session = null
    }
}
