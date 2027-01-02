package com.neko.tv.feature.player

import com.neko.tv.R
import com.neko.tv.core.player.PlayerErrorKind
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerErrorTextTest {

    @Test
    fun tlsCertificateError_mapsToCertificateMessage_notGenericPlaybackMessage() {
        assertEquals(R.string.home_error_tls_certificate, PlayerErrorKind.TLS_CERTIFICATE.textRes())
    }

    @Test
    fun engineReasonKinds_keepTheirSpecificMessages() {
        assertEquals(R.string.player_error_network, PlayerErrorKind.NETWORK.textRes())
        assertEquals(R.string.player_error_mpv_http, PlayerErrorKind.MPV_HTTP.textRes())
        assertEquals(R.string.player_error_mpv_decode, PlayerErrorKind.MPV_DECODE.textRes())
        assertEquals(R.string.player_error_playback, PlayerErrorKind.PLAYBACK_FAILED.textRes())
    }
}
