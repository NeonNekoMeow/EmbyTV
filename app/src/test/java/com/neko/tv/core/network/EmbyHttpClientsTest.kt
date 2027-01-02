package com.neko.tv.core.network

import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.logging.DiagnosticLog
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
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

    @Test
    fun retrofitCalls_haveBoundedOverallTimeout() {
        val clients = buildClients()
        val call = clients.newCallFor(Request.Builder().url("http://emby.invalid/System/Info").get().build())

        assertTrue(call.timeout().timeoutNanos() > 0L)
    }

    @Test
    fun coilImageCallFactory_doesNotLogEveryPosterRequest() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("image"))
            val client = OkHttpClient.Builder()
                .addInterceptor(EmbyNetworkLoggingInterceptor())
                .build()
            val before = DiagnosticLog.snapshot().count { it.tag == "EmbyNetwork" }
            NetworkModule.buildImageCallFactory(client)
                .newCall(Request.Builder().url(server.url("/poster.jpg")).build())
                .execute()
                .use { response -> assertEquals(200, response.code) }
            val after = DiagnosticLog.snapshot().count { it.tag == "EmbyNetwork" }
            assertEquals(before, after)
        } finally {
            server.shutdown()
        }
    }
}
