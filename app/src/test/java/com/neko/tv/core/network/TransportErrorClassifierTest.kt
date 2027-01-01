package com.neko.tv.core.network

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransportErrorClassifierTest {

    @Test
    fun certificateFailures_areClassifiedAsTlsCertificate() {
        val handshakeWithCertCause = SSLHandshakeException("Trust anchor for certification path not found").apply {
            initCause(CertificateException("untrusted"))
        }
        val certPathFailure = SSLHandshakeException("PKIX path building failed").apply {
            initCause(CertPathValidatorException("path does not chain"))
        }
        val peerUnverified = SSLPeerUnverifiedException("Hostname not verified")

        assertTrue(TransportErrorClassifier.isTlsCertificateFailure(handshakeWithCertCause))
        assertTrue(TransportErrorClassifier.isTlsCertificateFailure(certPathFailure))
        assertTrue(TransportErrorClassifier.isTlsCertificateFailure(peerUnverified))

        assertEquals(
            TransportErrorCategory.TLS_CERTIFICATE,
            TransportErrorClassifier.classify(handshakeWithCertCause),
        )
        assertEquals(
            TransportErrorCategory.TLS_CERTIFICATE,
            TransportErrorClassifier.classify(peerUnverified),
        )
    }

    @Test
    fun genericSslHandshakeWithoutCertificateCause_staysUnreachable() {
        val protocolFailure = SSLHandshakeException("Protocol mismatch")

        assertFalse(TransportErrorClassifier.isTlsCertificateFailure(protocolFailure))
        assertEquals(TransportErrorCategory.UNREACHABLE, TransportErrorClassifier.classify(protocolFailure))
    }

    @Test
    fun timeout_connectFailureAndUnknownHost_mapToExpectedCategories() {
        assertEquals(
            TransportErrorCategory.TIMEOUT,
            TransportErrorClassifier.classify(SocketTimeoutException("read timed out")),
        )
        assertEquals(
            TransportErrorCategory.TIMEOUT,
            TransportErrorClassifier.classify(InterruptedIOException("timeout")),
        )
        assertEquals(
            TransportErrorCategory.UNREACHABLE,
            TransportErrorClassifier.classify(InterruptedIOException("canceled")),
        )
        assertEquals(
            TransportErrorCategory.UNREACHABLE,
            TransportErrorClassifier.classify(ConnectException("refused")),
        )
        assertEquals(
            TransportErrorCategory.UNREACHABLE,
            TransportErrorClassifier.classify(UnknownHostException("offline")),
        )
        assertEquals(
            TransportErrorCategory.UNREACHABLE,
            TransportErrorClassifier.classify(IOException("stale connection")),
        )
    }
}
