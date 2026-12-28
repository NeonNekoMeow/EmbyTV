package com.example.embytv.core.network

import android.util.Log
import com.example.embytv.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Debug-only request logger.
 *
 * Intentionally logs only the HTTP method, redacted URL, response status and duration.
 * Headers and bodies are never logged, so passwords, tokens and Emby Authorization values
 * cannot leak through logcat. Release builds perform no logging at all.
 */
@Singleton
class EmbyNetworkLoggingInterceptor @Inject constructor() : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        if (!BuildConfig.DEBUG) return chain.proceed(chain.request())

        val request = chain.request()
        val method = request.method
        val safeUrl = LogRedactor.redactUrl(request.url)
        Log.d(TAG, "--> $method $safeUrl")

        val startedAt = System.nanoTime()
        return try {
            val response = chain.proceed(request)
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            Log.d(TAG, "<-- ${response.code} $method $safeUrl (${elapsedMs}ms)")
            response
        } catch (exception: IOException) {
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            Log.w(TAG, "<-- IO_FAILURE $method $safeUrl (${elapsedMs}ms) ${exception.javaClass.simpleName}")
            throw exception
        }
    }

    private companion object {
        const val TAG = "EmbyNetwork"
    }
}
