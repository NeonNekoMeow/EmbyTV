package com.neko.tv.core.logging

import android.content.Context
import com.neko.tv.BuildConfig
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.logging.DiagnosticLogFormatter
import com.neko.tv.core.logging.appendLatestCrashLog
import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.network.NetworkModule
import com.neko.tv.core.network.TransportErrorCategory
import com.neko.tv.core.network.TransportErrorClassifier
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

data class LogReport(
    val fileName: String,
    val content: String,
    val bytes: ByteArray,
    val lineCount: Int,
)

object LogReportBuilder {
    fun build(
        context: Context,
        sessionProvider: SessionSnapshotProvider,
        exportedAt: Long,
    ): LogReport {
        val snapshot = sessionProvider.currentSnapshot()
        val diagnosticContent = DiagnosticLogFormatter.format(
            exportedAtMillis = exportedAt,
            appVersion = BuildConfig.VERSION_NAME,
            androidRelease = android.os.Build.VERSION.RELEASE.orEmpty(),
            androidSdk = android.os.Build.VERSION.SDK_INT,
            deviceModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim(),
            deviceId = snapshot.deviceId.orEmpty(),
            serverUrl = snapshot.session?.serverUrl.orEmpty(),
            entries = DiagnosticLog.snapshot(),
            droppedCount = DiagnosticLog.droppedCount(),
        )
        val content = appendLatestCrashLog(
            baseContent = diagnosticContent,
            store = AndroidCrashLogging.crashLogSink(context),
        )
        val bytes = content.toByteArray(Charsets.UTF_8)
        return LogReport(
            fileName = DiagnosticLogFormatter.fileName(exportedAt),
            content = content,
            bytes = bytes,
            lineCount = DiagnosticLogFormatter.countLines(content),
        )
    }
}

enum class LogUploadError {
    NOT_CONFIGURED,
    TOO_LARGE,
    TIMEOUT,
    NETWORK,
    TLS,
    HTTP,
    INVALID_RESPONSE,
    UNKNOWN,
}

class LogUploadException(val kind: LogUploadError) : IOException(kind.name)

data class LogUploadResult(
    val id: String,
    val expiresAt: String?,
    val lineCount: Int,
    val byteCount: Long,
)

fun interface LogUploader {
    suspend fun upload(): Result<LogUploadResult>
}

object NoOpLogUploader : LogUploader {
    override suspend fun upload(): Result<LogUploadResult> =
        Result.failure(LogUploadException(LogUploadError.NOT_CONFIGURED))
}

@Serializable
private data class LogUploadResponseDto(
    val id: String = "",
    val expiresAt: String? = null,
)

@Singleton
class HttpLogUploader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionProvider: SessionSnapshotProvider,
    private val limiter: ExternalRequestLimiter,
) : LogUploader {

    private val client: OkHttpClient = NetworkModule.buildLogUploadHttpClient()

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    override suspend fun upload(): Result<LogUploadResult> = withContext(Dispatchers.IO) {
        val url = BuildConfig.LOG_UPLOAD_URL.trim()
        if (url.isEmpty()) {
            return@withContext Result.failure(LogUploadException(LogUploadError.NOT_CONFIGURED))
        }
        try {
            val report = LogReportBuilder.build(context, sessionProvider, System.currentTimeMillis())
            val result = performLogUpload(
                client = client,
                uploadUrl = url,
                uploadToken = BuildConfig.LOG_UPLOAD_TOKEN,
                limiter = limiter,
                report = report,
                json = json,
            )
            result.onSuccess {
                DiagnosticLog.i(
                    TAG,
                    "Logs uploaded lines=${it.lineCount} bytes=${it.byteCount}",
                )
            }
            result
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            val kind = classifyUploadError(error)
            DiagnosticLog.w(TAG, "Log upload failed kind=${kind.name}")
            Result.failure(LogUploadException(kind))
        }
    }

    internal companion object {
        const val TAG = "LogUpload"
        const val MAX_LOG_BYTES = 2 * 1024 * 1024
        val TEXT_PLAIN = "text/plain; charset=utf-8".toMediaType()
    }
}

internal suspend fun performLogUpload(
    client: OkHttpClient,
    uploadUrl: String,
    uploadToken: String,
    limiter: ExternalRequestLimiter,
    report: LogReport,
    json: Json = Json { ignoreUnknownKeys = true; coerceInputValues = true },
): Result<LogUploadResult> {
    if (report.bytes.size > HttpLogUploader.MAX_LOG_BYTES) {
        return Result.failure(LogUploadException(LogUploadError.TOO_LARGE))
    }
    return try {
        val requestBuilder = Request.Builder()
            .url(uploadUrl)
            .post(report.bytes.toRequestBody(HttpLogUploader.TEXT_PLAIN))
            .header("X-File-Name", report.fileName)
            .header("Accept", "application/json")
        if (uploadToken.isNotBlank()) {
            requestBuilder.header("X-Upload-Token", uploadToken)
        }
        val attempt = limiter.withPermit {
            val call = client.newCall(requestBuilder.build())
            suspendCancellableCoroutine<HttpAttempt> { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (!continuation.isActive) return
                        continuation.resume(HttpAttempt.Failure(e))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val outcome = try {
                            response.use { result ->
                                if (!result.isSuccessful) {
                                    HttpAttempt.HttpError
                                } else {
                                    HttpAttempt.Body(result.body?.string().orEmpty())
                                }
                            }
                        } catch (error: Throwable) {
                            HttpAttempt.Failure(error)
                        }
                        if (!continuation.isActive) return
                        continuation.resume(outcome)
                    }
                })
            }
        }
        when (attempt) {
            HttpAttempt.HttpError ->
                Result.failure(LogUploadException(LogUploadError.HTTP))
            is HttpAttempt.Failure ->
                Result.failure(LogUploadException(classifyUploadError(attempt.error)))
            is HttpAttempt.Body -> {
                val parsed = runCatching {
                    json.decodeFromString(LogUploadResponseDto.serializer(), attempt.body)
                }.getOrNull()
                val id = parsed?.id?.trim().orEmpty()
                if (id.isEmpty()) {
                    Result.failure(LogUploadException(LogUploadError.INVALID_RESPONSE))
                } else {
                    Result.success(
                        LogUploadResult(
                            id = id,
                            expiresAt = parsed?.expiresAt,
                            lineCount = report.lineCount,
                            byteCount = report.bytes.size.toLong(),
                        ),
                    )
                }
            }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Throwable) {
        Result.failure(LogUploadException(classifyUploadError(error)))
    }
}

internal fun classifyUploadError(error: Throwable): LogUploadError = when {
    error is LogUploadException -> error.kind
    error is javax.net.ssl.SSLException -> LogUploadError.TLS
    TransportErrorClassifier.classify(error) == TransportErrorCategory.TIMEOUT ->
        LogUploadError.TIMEOUT
    error is IOException -> LogUploadError.NETWORK
    else -> LogUploadError.UNKNOWN
}

private sealed interface HttpAttempt {
    data object HttpError : HttpAttempt
    data class Body(val body: String) : HttpAttempt
    data class Failure(val error: Throwable) : HttpAttempt
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LogUploadModule {
    @Binds
    @Singleton
    abstract fun bindLogUploader(impl: HttpLogUploader): LogUploader
}
