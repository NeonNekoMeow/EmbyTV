package com.neko.tv.core.network

import com.neko.tv.core.logging.DiagnosticLog
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Minimal sanitized logging for third-party clients (TMDB, MDBList, OpenSubtitles). Records only
 * the tag, HTTP method, host, status/exception class and elapsed time - never the full URL, query
 * string, API key headers, bodies or exception messages.
 */
class SanitizedExternalLoggingInterceptor(
    private val tag: String,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val method = request.method
        val host = request.url.host
        DiagnosticLog.d(tag, "--> $method $host")
        val startedAt = System.nanoTime()
        return try {
            val response = chain.proceed(request)
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            DiagnosticLog.d(tag, "<-- ${response.code} $method $host (${elapsedMs}ms)")
            response
        } catch (exception: IOException) {
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            if (isCanceledRequest(chain, exception)) {
                DiagnosticLog.i(tag, "<-- canceled $method $host (${elapsedMs}ms) ${exception.javaClass.simpleName}")
            } else {
                DiagnosticLog.w(tag, "<-- IO_FAILURE $method $host (${elapsedMs}ms) ${exception.javaClass.simpleName}")
            }
            throw exception
        }
    }
}
