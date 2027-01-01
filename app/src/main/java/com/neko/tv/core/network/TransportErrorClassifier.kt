package com.neko.tv.core.network

import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** Transport-level failure families independent of any screen-specific error enum. */
enum class TransportErrorCategory {
    TIMEOUT,
    TLS_CERTIFICATE,
    UNREACHABLE,
}

/**
 * Shared transport error classification used by auth, home, detail, library and settings.
 *
 * Kept free of Android types so plain JVM tests can cover certificate/timeout/connection cases.
 */
object TransportErrorClassifier {

    /**
     * True when [throwable] is an SSL peer/handshake failure caused by an untrusted, expired or
     * otherwise invalid server certificate. Generic SSL protocol/IO failures stay false so they
     * continue to surface as "unreachable".
     */
    fun isTlsCertificateFailure(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            if (current is SSLPeerUnverifiedException) return true
            if (current is CertificateException || current is CertPathValidatorException) return true
            if (current is SSLHandshakeException) {
                val message = current.message.orEmpty().lowercase()
                if (message.contains("trust anchor") ||
                    message.contains("certificate") ||
                    message.contains("certpath")
                ) {
                    return true
                }
            }
            current = current.cause?.takeIf { it !== current }
            depth += 1
        }
        return false
    }

    fun classify(throwable: Throwable): TransportErrorCategory = when {
        isTlsCertificateFailure(throwable) -> TransportErrorCategory.TLS_CERTIFICATE
        throwable is SocketTimeoutException -> TransportErrorCategory.TIMEOUT
        throwable is InterruptedIOException -> {
            if (throwable.message?.contains("timeout", ignoreCase = true) == true) {
                TransportErrorCategory.TIMEOUT
            } else {
                TransportErrorCategory.UNREACHABLE
            }
        }
        else -> TransportErrorCategory.UNREACHABLE
    }

    private const val MAX_CAUSE_DEPTH = 8
}
