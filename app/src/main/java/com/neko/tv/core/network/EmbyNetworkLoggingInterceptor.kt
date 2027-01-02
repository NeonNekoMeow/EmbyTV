package com.neko.tv.core.network

import com.neko.tv.core.logging.DiagnosticLog
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Sanitized request logger.
 *
 * Records only the HTTP method, redacted URL, response status and duration. Headers and bodies
 * are never logged, so passwords, tokens and Emby Authorization values cannot leak through
 * logcat or an exported diagnostic log. Entries go to the bounded in-memory diagnostic ring
 * buffer in all builds (for the explicit "导出日志" action); logcat mirroring is debug-only.
 */
@Singleton
class EmbyNetworkLoggingInterceptor @Inject constructor() : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        // High-volume poster fetches via Coil are not logged to avoid flooding the diagnostic ring.
        if (request.tag(CoilImageRequestTag::class.java) != null) {
            return chain.proceed(request)
        }
        val method = request.method
        // Requests without Emby identity headers are third-party fetches (CDN artwork etc.);
        // log only their host, never paths or query strings.
        val carriesEmbyIdentity = request.header("Authorization") != null ||
            request.header("X-Emby-Token") != null
        val safeUrl = if (carriesEmbyIdentity) {
            LogRedactor.redactUrl(request.url)
        } else {
            LogRedactor.externalUrl(request.url)
        }
        DiagnosticLog.d(TAG, "--> $method $safeUrl")

        val startedAt = System.nanoTime()
        return try {
            val response = chain.proceed(request)
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            DiagnosticLog.d(TAG, "<-- ${response.code} $method $safeUrl (${elapsedMs}ms)")
            response
        } catch (exception: IOException) {
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            if (isCanceledRequest(chain, exception)) {
                DiagnosticLog.i(
                    TAG,
                    "<-- canceled $method $safeUrl (${elapsedMs}ms) ${exception.javaClass.simpleName}",
                )
            } else {
                DiagnosticLog.w(
                    TAG,
                    "<-- IO_FAILURE $method $safeUrl (${elapsedMs}ms) ${exception.javaClass.simpleName}",
                )
            }
            throw exception
        }
    }

    private companion object {
        const val TAG = "EmbyNetwork"
    }
}

internal fun isCanceledRequest(chain: Interceptor.Chain, exception: IOException): Boolean =
    chain.call().isCanceled() || exception.message == "Canceled"
