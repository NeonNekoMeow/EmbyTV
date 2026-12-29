package com.example.embytv.core.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerAddressPortParserTest {

    @Test
    fun splitPort_movesTrailingPortFromAddress() {
        val result = ServerAddressPortParser.splitPortFromAddress("http://192.168.1.10:8096")
        assertEquals("http://192.168.1.10", result.address)
        assertEquals("8096", result.port)
    }

    @Test
    fun splitPort_plainHostWithoutPort_returnsNullPort() {
        val result = ServerAddressPortParser.splitPortFromAddress("192.168.1.10")
        assertEquals("192.168.1.10", result.address)
        assertNullPort(result.port)
    }

    private fun assertNullPort(port: String?) {
        if (port != null) throw AssertionError("expected null port but was $port")
    }

    @Test
    fun splitPort_ipv6BracketForm() {
        val result = ServerAddressPortParser.splitPortFromAddress("http://[::1]:8097")
        assertEquals("http://[::1]", result.address)
        assertEquals("8097", result.port)
    }

    @Test
    fun splitPort_basePathPreserved() {
        val result = ServerAddressPortParser.splitPortFromAddress("nas.example.com/emby")
        assertEquals("nas.example.com/emby", result.address)
        assertEquals(null, result.port)
    }

    @Test
    fun sanitizePort_digitsOnly_maxFive() {
        assertEquals("8096", ServerAddressPortParser.sanitizePortInput("80a96x"))
        assertEquals("65535", ServerAddressPortParser.sanitizePortInput("655359"))
        assertEquals("", ServerAddressPortParser.sanitizePortInput("abc"))
    }

    @Test
    fun compose_prefersTypedPort_overAddressPort() {
        val result = ServerAddressPortParser.compose(
            address = "http://192.168.1.10",
            port = "8920",
        )
        assertEquals(
            "http://192.168.1.10:8920",
            (result as ServerAddressPortParser.ComposeResult.Valid).normalizedUrl,
        )
    }

    @Test
    fun compose_emptyPortField_usesAddressPort() {
        val result = ServerAddressPortParser.compose(
            address = "http://192.168.1.10:8920",
            port = "",
        )
        assertEquals(
            "http://192.168.1.10:8920",
            (result as ServerAddressPortParser.ComposeResult.Valid).normalizedUrl,
        )
    }

    @Test
    fun compose_emptyPortField_noAddressPort_usesDefault8096() {
        val result = ServerAddressPortParser.compose(
            address = "192.168.1.10",
            port = "",
        )
        assertEquals(
            "http://192.168.1.10:8096",
            (result as ServerAddressPortParser.ComposeResult.Valid).normalizedUrl,
        )
    }

    @Test
    fun compose_httpsSchemePreserved() {
        val result = ServerAddressPortParser.compose(
            address = "https://emby.example.com",
            port = "",
        )
        assertEquals(
            "https://emby.example.com:8096",
            (result as ServerAddressPortParser.ComposeResult.Valid).normalizedUrl,
        )
    }

    @Test
    fun compose_invalidPort_returnsInvalidPort() {
        assertTrue(ServerAddressPortParser.compose("192.168.1.10", "0") is ServerAddressPortParser.ComposeResult.InvalidPort)
        assertTrue(ServerAddressPortParser.compose("192.168.1.10", "65536") is ServerAddressPortParser.ComposeResult.InvalidPort)
    }

    @Test
    fun compose_missingAddress_returnsMissingAddress() {
        assertTrue(ServerAddressPortParser.compose("", "8096") is ServerAddressPortParser.ComposeResult.MissingAddress)
    }

    @Test
    fun compose_basePathKept() {
        val result = ServerAddressPortParser.compose(
            address = "nas.example.com/emby",
            port = "8920",
        )
        assertEquals(
            "http://nas.example.com:8920",
            (result as ServerAddressPortParser.ComposeResult.Valid).normalizedUrl,
        )
    }
}
