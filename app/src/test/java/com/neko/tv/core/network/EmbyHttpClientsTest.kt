package com.neko.tv.core.network

import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.datastore.SessionSnapshotProvider
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyHttpClientsTest {

    private val sessionProvider = object : SessionSnapshotProvider {
        override fun currentSnapshot(): SessionSnapshot = SessionSnapshot(deviceId = "device-test")
        override suspend fun getOrCreateDeviceId(): String = "device-test"
    }

    private fun buildClients(): EmbyHttpClients = NetworkModule.buildEmbyHttpClients(
        timeouts = NetworkTimeouts(),
        baseUrlInterceptor = EmbyBaseUrlInterceptor(sessionProvider),
        authInterceptor = EmbyAuthInterceptor(sessionProvider),
        loggingInterceptor = EmbyNetworkLoggingInterceptor(),
        unauthorizedInterceptor = EmbyUnauthorizedInterceptor(SessionExpiryEvents()),
    )

    @Test
    fun readClient_enablesTransportRecovery_mutationClient_disablesIt() {
        val clients = buildClients()

        assertTrue(clients.readClient.retryOnConnectionFailure)
        assertFalse(clients.mutationClient.retryOnConnectionFailure)
        assertSame(clients.readClient.connectionPool, clients.mutationClient.connectionPool)
    }

    @Test
    fun getRequests_routeToReadClient_postDeleteRouteToMutationClient() {
        val clients = buildClients()
        val get = Request.Builder().url("http://emby.invalid/System/Info").get().build()
        val post = Request.Builder().url("http://emby.invalid/Sessions/Logout").post("".toRequestBody()).build()
        val delete = Request.Builder().url("http://emby.invalid/Users/u/PlayedItems/1").delete().build()

        assertSame(clients.readClient, clients.clientFor(get))
        assertSame(clients.mutationClient, clients.clientFor(post))
        assertSame(clients.mutationClient, clients.clientFor(delete))
    }
}
