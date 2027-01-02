package com.neko.tv.core.player

import androidx.media3.common.PlaybackException
import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assert.assertEquals
import org.junit.Test

class Media3PlaybackErrorReasonTest {

    @Test
    fun httpAndIoErrorCodes_mapToHttpError() {
        val codes = listOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
        )
        codes.forEach { code ->
            assertEquals(
                "errorCode=$code",
                PlayerEngineErrorReason.HTTP_ERROR,
                media3PlaybackErrorReason(code),
            )
        }
    }

    @Test
    fun decodeAndParsingErrorCodes_mapToDecode() {
        val codes = listOf(
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        )
        codes.forEach { code ->
            assertEquals(
                "errorCode=$code",
                PlayerEngineErrorReason.DECODE,
                media3PlaybackErrorReason(code),
            )
        }
    }

    @Test
    fun certificateFailureCause_mapsToTlsCertificate_evenForIoErrorCodes() {
        val handshake = SSLHandshakeException("PKIX path building failed: trust anchor not found")
        val nested = IOException("failed to connect", SSLPeerUnverifiedException("peer not verified"))
        assertEquals(
            PlayerEngineErrorReason.TLS_CERTIFICATE,
            media3PlaybackErrorReason(
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                nested,
            ),
        )
        assertEquals(
            PlayerEngineErrorReason.TLS_CERTIFICATE,
            media3PlaybackErrorReason(
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                handshake,
            ),
        )
        assertEquals(
            PlayerEngineErrorReason.TLS_CERTIFICATE,
            media3PlaybackErrorReason(
                PlaybackException.ERROR_CODE_UNSPECIFIED,
                SSLPeerUnverifiedException("hostname mismatch"),
            ),
        )
    }

    @Test
    fun timeoutAndUnknownCodes_mapToExpectedFallbackReasons() {
        assertEquals(
            PlayerEngineErrorReason.LOAD_TIMEOUT,
            media3PlaybackErrorReason(PlaybackException.ERROR_CODE_TIMEOUT),
        )
        val unknown = listOf(
            PlaybackException.ERROR_CODE_UNSPECIFIED,
            PlaybackException.ERROR_CODE_REMOTE_ERROR,
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
            PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK,
            9_999,
        )
        unknown.forEach { code ->
            assertEquals(
                "errorCode=$code",
                PlayerEngineErrorReason.GENERIC,
                media3PlaybackErrorReason(code),
            )
        }
    }
}
