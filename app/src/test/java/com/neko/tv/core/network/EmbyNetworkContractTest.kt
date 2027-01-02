package com.neko.tv.core.network

import com.neko.tv.core.network.cache.EmbyCacheTtls
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyNetworkContractTest {

    private val deviceId = "3f0c1c1e-8e57-4a8e-9d71-0c6a3f9b2a10"

    @Test
    fun authorizationHeader_loggedOut_matchesRequiredEmbyFormat() {
        val header = EmbyAuthorization.header(deviceId = deviceId, accessToken = null)

        assertEquals(
            "MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\", DeviceId=\"$deviceId\", Version=\"0.1.0\"",
            header,
        )
        assertFalse(header.contains("Token="))
    }

    @Test
    fun authorizationHeader_loggedIn_appendsToken() {
        val header = EmbyAuthorization.header(deviceId = deviceId, accessToken = "access-token-123")

        assertEquals(
            "MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\", DeviceId=\"$deviceId\", Version=\"0.1.0\", Token=\"access-token-123\"",
            header,
        )
    }

    @Test
    fun authorizationHeader_blankToken_isTreatedAsLoggedOut() {
        val header = EmbyAuthorization.header(deviceId = deviceId, accessToken = "   ")

        assertEquals(
            "MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\", DeviceId=\"$deviceId\", Version=\"0.1.0\"",
            header,
        )
    }

    @Test
    fun urlResolver_rewritesPlaceholderHost_preservingBasePathAndQuery() {
        val requestUrl = "http://emby.invalid/System/Info?Fields=ParentId".toHttpUrl()

        val resolved = EmbyUrlResolver.resolve(
            requestUrl = requestUrl,
            serverUrl = "https://media.example.com/emby/",
        )

        assertEquals(
            "https://media.example.com/emby/System/Info?Fields=ParentId",
            resolved.toString(),
        )
    }

    @Test
    fun urlResolver_rootServerUrl_andNonDefaultPort_areHandled() {
        val requestUrl = "http://emby.invalid/Users/Me".toHttpUrl()

        val resolved = EmbyUrlResolver.resolve(
            requestUrl = requestUrl,
            serverUrl = "http://192.168.1.20:8096/",
        )

        assertEquals("http://192.168.1.20:8096/Users/Me", resolved.toString())
    }

    @Test
    fun urlResolver_returnsNull_whenNoValidServerIsSaved() {
        val requestUrl = "http://emby.invalid/System/Info".toHttpUrl()

        assertNull(EmbyUrlResolver.resolve(requestUrl, serverUrl = null))
        assertNull(EmbyUrlResolver.resolve(requestUrl, serverUrl = "   "))
        assertNull(EmbyUrlResolver.resolve(requestUrl, serverUrl = "not-a-server"))
    }

    @Test
    fun logRedactor_masksTokensAndNeverLeavesSecretsInUrls() {
        val url = "https://emby.example.com/Items/1/Images/Primary?tag=poster&api_key=super-secret&maxWidth=350&token=tok123&password=hunter2".toHttpUrl()

        val safeUrl = LogRedactor.redactUrl(url)

        assertFalse(safeUrl.contains("super-secret"))
        assertFalse(safeUrl.contains("tok123"))
        assertFalse(safeUrl.contains("hunter2"))
        assertTrue(safeUrl.contains("tag=poster"))
        assertTrue(safeUrl.contains("maxWidth=350"))
        assertTrue(safeUrl.contains("api_key=REDACTED"))
        assertTrue(safeUrl.contains("token=REDACTED"))
        assertTrue(safeUrl.contains("password=REDACTED"))
    }

    @Test
    fun logRedactor_coversRefreshTokensClientSecretsAndApiKeyHeaders() {
        val url = "https://api.example.com/oauth?accessToken=val-aa&refresh_token=val-bb&client_secret=val-cc&device_code=val-dd&api-key=val-ee&X-Api-Key=val-ff".toHttpUrl()
        val safeUrl = LogRedactor.redactUrl(url)
        listOf("val-aa", "val-bb", "val-cc", "val-dd", "val-ee", "val-ff").forEach { secret ->
            assertFalse("URL leaked $secret", safeUrl.contains(secret))
        }

        val text = buildString {
            appendLine("Authorization: Bearer bearer-secret")
            appendLine("Api-Key: api-key-secret")
            appendLine("X-API-Token: api-token-secret")
            appendLine("refresh_token=refresh-secret&client_secret=client-secret&device_code=device-secret")
            appendLine("""{"refresh_token":"json-refresh","client_secret":"json-client","device_code":"json-device"}""")
        }
        val sanitized = LogRedactor.sanitizeText(text)
        listOf(
            "bearer-secret",
            "api-key-secret",
            "api-token-secret",
            "refresh-secret",
            "client-secret",
            "device-secret",
            "json-refresh",
            "json-client",
            "json-device",
        ).forEach { secret ->
            assertFalse("sanitized text leaked $secret", sanitized.contains(secret))
        }
    }

    @Test
    fun logRedactor_maskSecret_onlyRevealsShortMaskedPrefix() {
        val masked = LogRedactor.maskSecret("abcdefghijklmnop")

        assertEquals("abcd****", masked)
        assertFalse(masked.contains("efghijklmnop"))
        assertEquals("****", LogRedactor.maskSecret("short123"))
        assertEquals("<empty>", LogRedactor.maskSecret(null))
    }

    @Test
    fun mediaStreamPath_detectionIsCaseInsensitive() {
        assertTrue(isEmbyMediaStreamPath("/Videos/1/stream"))
        assertTrue(isEmbyMediaStreamPath("/videos/1/stream"))
        assertTrue(isEmbyMediaStreamPath("/emby/videos/1/master.m3u8"))
        assertTrue(isEmbyMediaStreamPath("/Videos/1/hls1/main/0.ts"))
        assertFalse(isEmbyMediaStreamPath("/videos/1/PlaybackInfo"))
        assertFalse(isEmbyMediaStreamPath("/Users/user-1/Items/item-1"))
    }

    @Test
    fun unauthorizedInterceptor_excludesLoginAndPublicEndpointsOnly() {
        val interceptor = EmbyUnauthorizedInterceptor(SessionExpiryEvents())
        fun request(path: String) = okhttp3.Request.Builder()
            .url("http://emby.invalid$path")
            .header(EmbyDefaults.TOKEN_HEADER, "token")
            .build()

        assertTrue(interceptor.isExcludedEndpoint(request("/Users/AuthenticateByName")))
        assertTrue(interceptor.isExcludedEndpoint(request("/emby/Users/Public")))
        assertTrue(interceptor.isExcludedEndpoint(request("/emby/System/Info/Public")))
        assertTrue(interceptor.isExcludedEndpoint(request("/Sessions/Logout")))
        assertFalse(interceptor.isExcludedEndpoint(request("/Users/user-1/Items/item-1")))
        assertFalse(interceptor.isExcludedEndpoint(request("/Sessions/Playing/Progress")))
    }

    @Test
    fun networkTimeouts_defaultToConnect10s_andRead20s() {
        val defaults = NetworkTimeouts()

        assertEquals(10L, defaults.connectSeconds)
        assertEquals(20L, defaults.readSeconds)
        assertEquals(20L, defaults.writeSeconds)
    }

    @Test
    fun globalTtlConstants_matchServerLoadProtectionRules() {
        assertEquals(60L, EmbyCacheTtls.HOME_ROWS_SECONDS)
        assertEquals(120L, EmbyCacheTtls.LIBRARY_VIEWS_SECONDS)
        assertEquals(60L, EmbyCacheTtls.DETAIL_SECONDS)
        assertEquals(30L, EmbyCacheTtls.FIRST_PAGE_SECONDS)
        assertEquals(120L, EmbyCacheTtls.SYSTEM_INFO_SECONDS)

        assertEquals(60_000L, EmbyCacheTtls.HOME_ROWS_MILLIS)
        assertEquals(120_000L, EmbyCacheTtls.LIBRARY_VIEWS_MILLIS)
        assertEquals(60_000L, EmbyCacheTtls.DETAIL_MILLIS)
        assertEquals(30_000L, EmbyCacheTtls.FIRST_PAGE_MILLIS)
        assertEquals(120_000L, EmbyCacheTtls.SYSTEM_INFO_MILLIS)
    }
}
