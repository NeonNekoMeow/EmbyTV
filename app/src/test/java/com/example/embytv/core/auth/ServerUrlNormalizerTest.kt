package com.example.embytv.core.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ServerUrlNormalizerTest {

    @Test
    fun missingScheme_defaultsToHttp() {
        assertEquals("http://192.168.1.10", ServerUrlNormalizer.normalize("192.168.1.10"))
        assertEquals(
            "http://192.168.1.10:8096",
            ServerUrlNormalizer.normalize("192.168.1.10:8096"),
        )
    }

    @Test
    fun trailingSlashes_areRemovedWhilePreservingBasePath() {
        assertEquals(
            "http://192.168.1.10:8096",
            ServerUrlNormalizer.normalize("  http://192.168.1.10:8096///  "),
        )
        assertEquals(
            "https://emby.example.com",
            ServerUrlNormalizer.normalize("https://emby.example.com/"),
        )
        assertEquals(
            "https://emby.example.com/emby",
            ServerUrlNormalizer.normalize("https://emby.example.com/emby/"),
        )
    }

    @Test
    fun httpsDomain_isPreservedAndSchemeHostAreNormalized() {
        assertEquals(
            "https://emby.example.com",
            ServerUrlNormalizer.normalize(" HTTPS://EMBY.EXAMPLE.COM:443/ "),
        )
        assertEquals(
            "https://media.example.com:8920/emby",
            ServerUrlNormalizer.normalize("https://media.example.com:8920/emby/"),
        )
    }

    @Test
    fun portShortcut_addsOrReplaces8096WithoutDuplicating() {
        assertEquals("192.168.1.20:8096", ServerUrlNormalizer.withDefaultPort("192.168.1.20"))
        assertEquals(
            "http://192.168.1.20:8096",
            ServerUrlNormalizer.withDefaultPort("http://192.168.1.20/"),
        )
        assertEquals(
            "192.168.1.20:8096",
            ServerUrlNormalizer.withDefaultPort("192.168.1.20:8096"),
        )
        assertEquals(
            "192.168.1.20:8096",
            ServerUrlNormalizer.withDefaultPort("192.168.1.20:8920"),
        )
        assertEquals("", ServerUrlNormalizer.withDefaultPort("   "))
    }

    @Test
    fun endpoint_preservesBasePath() {
        assertEquals(
            "http://192.168.1.10:8096/System/Info/Public",
            ServerUrlNormalizer.endpoint("192.168.1.10:8096/", "System/Info/Public"),
        )
        assertEquals(
            "https://media.example.com/emby/Users/AuthenticateByName",
            ServerUrlNormalizer.endpoint(
                "https://media.example.com/emby/",
                "Users/AuthenticateByName",
            ),
        )
    }

    @Test
    fun invalidAddresses_areRejected() {
        listOf(
            "",
            "   ",
            "ftp://emby.example.com",
            "http://",
            "http://user:pass@emby.example.com",
            "http://emby.example.com/?token=secret",
            "http://emby.example.com/#fragment",
            "http://emby.example.com:notaport",
            "not a valid url",
        ).forEach { raw ->
            assertThrows(IllegalArgumentException::class.java) {
                ServerUrlNormalizer.normalize(raw)
            }
            assertNull(ServerUrlNormalizer.normalizeOrNull(raw))
        }
    }
}
