package com.neko.tv.core.player

import com.neko.tv.core.network.EmbyAuthorization
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.LogRedactor
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Formats Emby authentication headers for mpv's `http-header-fields` string-list option.
 *
 * mpv string lists are comma separated and use backslash escaping; CR/LF are stripped from header
 * values so one header cannot inject another. Header values (tokens/Authorization) are never
 * logged by the engine.
 */
object MpvHeaderFormatter {

    data class Spec(
        val entries: List<String>,
        val encoded: String,
    )

    fun format(token: String?, deviceId: String): Spec {
        val safeToken = sanitizeHeaderValue(token.orEmpty())
        val safeDeviceId = sanitizeHeaderValue(deviceId)
        val authorization = sanitizeHeaderValue(
            EmbyAuthorization.header(safeDeviceId, safeToken.ifBlank { null }),
        )
        val entries = buildList {
            if (safeToken.isNotBlank()) add("${EmbyDefaults.TOKEN_HEADER}: $safeToken")
            add("${EmbyDefaults.AUTHORIZATION_HEADER}: $authorization")
        }
        return Spec(entries = entries, encoded = encodeStringList(entries))
    }

    fun encodeStringList(items: List<String>): String =
        items.joinToString(",") { escapeStringListItem(sanitizeHeaderValue(it)) }

    fun escapeStringListItem(item: String): String = buildString(item.length + 8) {
        item.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                ',' -> append("\\,")
                '\r', '\n' -> append(' ')
                else -> append(ch)
            }
        }
    }

    private fun sanitizeHeaderValue(value: String): String =
        value.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').trim()
}

/** Prevents mpv's global `http-header-fields` from leaking Emby credentials to other origins. */
object MpvAuthPolicy {
    fun streamMatchesServer(streamUrl: String, serverUrl: String?): Boolean {
        val stream = streamUrl.trim().toHttpUrlOrNull() ?: return false
        val server = serverUrl?.trim()?.trimEnd('/')?.toHttpUrlOrNull() ?: return false
        return stream.scheme == server.scheme &&
            stream.host.equals(server.host, ignoreCase = true) &&
            stream.port == server.port
    }

    fun isHttpUrl(url: String): Boolean {
        val parsed = url.trim().toHttpUrlOrNull() ?: return false
        return parsed.scheme == "http" || parsed.scheme == "https"
    }

    /**
     * A remote URL may be handed to mpv only when either no credential headers are active or it
     * shares the Emby server origin. Local files never carry HTTP headers.
     */
    fun canForwardUrlToMpv(url: String, serverUrl: String?, credentialsActive: Boolean): Boolean {
        if (!isHttpUrl(url)) return true
        if (!credentialsActive) return true
        return streamMatchesServer(url, serverUrl)
    }

    /** Cross-origin redirects followed on behalf of mpv must be stripped of credentials per hop. */
    fun shouldAttachCredentials(url: String, serverUrl: String?): Boolean =
        streamMatchesServer(url, serverUrl)
}

/** Compares option values with mpv's read-back serialization (string-list escaping/format). */
object MpvOptionReadback {
    fun matches(expected: String, readBack: String?): Boolean {
        val expectedCanonical = canonical(expected)
        if (expectedCanonical.isEmpty()) {
            val trimmed = readBack?.trim().orEmpty()
            return trimmed.isEmpty() || trimmed == "\"\"" || trimmed == "[]" ||
                canonical(readBack).isEmpty()
        }
        return readBack != null && canonical(readBack) == expectedCanonical
    }

    internal fun canonical(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val items = parseStringList(raw)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return items.joinToString(",")
            .replace(COMMA_SPACING, ",")
            .trim()
    }

    private fun parseStringList(raw: String): List<String> {
        val items = mutableListOf<String>()
        val current = StringBuilder()
        var escaped = false
        for (ch in raw) {
            when {
                escaped -> {
                    current.append(ch)
                    escaped = false
                }
                ch == '\\' -> escaped = true
                ch == ',' -> {
                    items += current.toString()
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        if (escaped) current.append('\\')
        items += current.toString()
        return items
    }

    private val COMMA_SPACING = Regex("\\s*,\\s*")
}

/**
 * Resolves HTTP redirects for mpv streams hop by hop before mpv opens them. mpv only supports
 * global request headers, so credentials must never reach a different origin through a redirect.
 */
fun interface MpvRedirectResolver {
    /** Returns the final http(s) URL, or null when a redirect target cannot be verified safely. */
    fun resolve(url: String, serverUrl: String, token: String?, deviceId: String): String?
}

object NoOpMpvRedirectResolver : MpvRedirectResolver {
    override fun resolve(url: String, serverUrl: String, token: String?, deviceId: String): String? = url
}

class OkHttpMpvRedirectResolver(
    private val client: OkHttpClient = defaultRedirectClient(),
) : MpvRedirectResolver {

    override fun resolve(url: String, serverUrl: String, token: String?, deviceId: String): String? {
        var current = url.trim().toHttpUrlOrNull() ?: return null
        var hops = 0
        while (true) {
            val requestBuilder = Request.Builder()
                .url(current)
                .header("Range", RANGE_FIRST_BYTE)
                .get()
            if (MpvAuthPolicy.shouldAttachCredentials(current.toString(), serverUrl)) {
                MpvHeaderFormatter.format(token, deviceId).entries.forEach { entry ->
                    val separator = entry.indexOf(':')
                    if (separator > 0) {
                        requestBuilder.header(
                            entry.substring(0, separator).trim(),
                            entry.substring(separator + 1).trim(),
                        )
                    }
                }
            }
            val response = try {
                client.newCall(requestBuilder.build()).execute()
            } catch (_: IOException) {
                return null
            }
            val step = response.use { result ->
                if (result.code !in REDIRECT_CODES) return@use Step.Final
                val location = result.header("Location")?.trim().orEmpty()
                if (location.isEmpty()) return@use Step.Final
                val target = runCatching { result.request.url.resolve(location) }.getOrNull()
                    ?: return@use Step.Unsafe
                if (target.scheme != "http" && target.scheme != "https") {
                    Step.Unsafe
                } else {
                    Step.Next(target)
                }
            }
            when (step) {
                Step.Final -> return current.toString()
                Step.Unsafe -> return null
                is Step.Next -> {
                    hops += 1
                    if (hops > MAX_REDIRECT_HOPS) return null
                    current = step.url
                }
            }
        }
    }

    private sealed interface Step {
        data object Final : Step
        data object Unsafe : Step
        data class Next(val url: okhttp3.HttpUrl) : Step
    }

    companion object {
        private const val MAX_REDIRECT_HOPS = 5
        private const val RANGE_FIRST_BYTE = "bytes=0-0"
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        private fun defaultRedirectClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }
}

/** One pre-init mpv option with an optional ordered fallback list and criticality flag. */
data class MpvInitOption(
    val name: String,
    val value: String,
    val fallbacks: List<String> = emptyList(),
    val critical: Boolean = false,
)

/** Pure builder for mpv init-time options; mpv video output is permanently fixed to gpu-next. */
object MpvInitOptions {
    const val TARGET_VO: String = "gpu-next"
    const val TARGET_GPU_CONTEXT: String = "android"

    fun build(config: EnginePlaybackConfig): List<MpvInitOption> = buildList {
        // vo is fixed to gpu-next (libplacebo): no gpu fallback and no runtime vo switching.
        add(MpvInitOption("vo", TARGET_VO, critical = true))
        add(MpvInitOption("gpu-context", TARGET_GPU_CONTEXT, critical = true))
        add(MpvInitOption("ao", "audiotrack"))
        val hwdec = EngineConfigMappers.mpvHwdec(config.hwDec)
        add(
            MpvInitOption(
                name = "hwdec",
                value = hwdec,
                fallbacks = when (hwdec) {
                    "auto-safe" -> listOf("no")
                    "no" -> emptyList()
                    else -> listOf("auto-safe", "no")
                },
            ),
        )
        add(MpvInitOption("keep-open", "yes"))
        add(MpvInitOption("idle", "yes"))
        add(MpvInitOption("force-window", "no"))
        add(MpvInitOption("input-default-bindings", "no"))
        add(MpvInitOption("osc", "no"))
        add(
            MpvInitOption(
                "msg-level",
                "all=warn,stream=info,ffmpeg=info,ytdl_hook=info,demux_lavf=info,tls=info,http=info",
            ),
        )
        add(MpvInitOption("terminal", "no"))
        val gpuApi = config.mpvGpuApi.mpvValue
        add(
            MpvInitOption(
                name = "gpu-api",
                value = gpuApi,
                fallbacks = if (gpuApi == "auto") emptyList() else listOf("auto"),
            ),
        )
        val scale = config.mpvScaleAlgorithm.mpvValue
        add(
            MpvInitOption(
                name = "scale",
                value = scale,
                fallbacks = if (scale == "bilinear") emptyList() else listOf("bilinear"),
            ),
        )
        val tonemap = config.mpvTonemap.mpvValue
        add(
            MpvInitOption(
                name = "tone-mapping",
                value = tonemap,
                fallbacks = if (tonemap == "auto") emptyList() else listOf("auto"),
            ),
        )
        add(MpvInitOption("sub-ass-override", config.assOverride.mpvValue))
        add(
            MpvInitOption(
                "interpolation",
                if (config.mpvMotionInterpolation) "yes" else "no",
            ),
        )
        add(MpvInitOption("cache-secs", EngineConfigMappers.mpvCacheSecs(config.bufferStrategy)))
        if (config.maxCacheMb > 0) {
            val bytes = (config.maxCacheMb.toLong() * 1024L * 1024L).toString()
            add(MpvInitOption("demuxer-max-bytes", bytes))
            add(MpvInitOption("demuxer-max-back-bytes", (bytes.toLong() / 2L).toString()))
        }
    }
}

/** Pure buffering decision for mpv; never relies on core-idle alone and never spins when ended. */
object MpvBufferingPolicy {
    fun isBuffering(
        loaded: Boolean,
        pausedForCache: Boolean,
        coreIdle: Boolean,
        paused: Boolean,
        ended: Boolean,
        hasError: Boolean,
    ): Boolean {
        if (hasError || ended) return false
        if (!loaded) return true
        return pausedForCache || (coreIdle && !paused)
    }
}

/** Pure mapping from mpv log text to a coarse, redacted error reason (no URLs/tokens kept). */
object MpvLogClassifier {
    private val STREAM_DIAGNOSTIC_PREFIXES = setOf(
        "stream",
        "ffmpeg",
        "ytdl_hook",
        "demux_lavf",
        "tls",
        "http",
    )

    /** Modules whose info-level logs explain why a network stream did not load. */
    fun isStreamDiagnosticPrefix(prefix: String): Boolean {
        val module = prefix.trim().substringBefore('/').lowercase()
        return module in STREAM_DIAGNOSTIC_PREFIXES
    }

    fun classify(text: String): PlayerEngineErrorReason? {
        val lower = text.lowercase()
        return when {
            lower.contains("audio output") || lower.contains("failed to initialize ao") ||
                lower.contains("audiotrack") || lower.contains("ao/") && lower.contains("error") ||
                lower.contains("audio device") -> PlayerEngineErrorReason.AUDIO_OUTPUT
            lower.contains("failed to initialize the video output") ||
                lower.contains("libplacebo") || lower.contains("gpu-next") ||
                lower.contains("gpu-context") || lower.contains("could not create gpu") ||
                lower.contains("vo/") && lower.contains("error") -> PlayerEngineErrorReason.VO_INIT
            lower.contains("http error") || lower.contains("401") || lower.contains("403") ||
                lower.contains("unauthorized") || lower.contains("forbidden") ||
                lower.contains("tls") || lower.contains("ssl") ||
                lower.contains("connection refused") || lower.contains("connection timed out") ->
                PlayerEngineErrorReason.HTTP_ERROR
            else -> null
        }
    }

    /** Redacts URLs/credentials and bounds length before a mpv log line reaches DiagnosticLog. */
    fun sanitize(text: String): String {
        val noUrls = text.replace(Regex("(?i)https?://\\S+"), "<url>")
        val redacted = LogRedactor.sanitizeText(noUrls)
            .replace("\r\n", " ")
            .replace('\n', ' ')
            .replace('\r', ' ')
        return redacted.take(MAX_SANITIZED_LENGTH)
    }

    private const val MAX_SANITIZED_LENGTH = 180
}

/** Injectable scheduler used for mpv load/vo timeouts (deterministic in JVM tests). */
fun interface MpvScheduler {
    fun schedule(delayMs: Long, task: () -> Unit): MpvScheduledTask
}

fun interface MpvScheduledTask {
    fun cancel()
}

class ExecutorMpvScheduler : MpvScheduler, AutoCloseable {
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "mpv-timeout").apply { isDaemon = true }
    }

    override fun schedule(delayMs: Long, task: () -> Unit): MpvScheduledTask {
        val future = scheduler.schedule(task, delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
        return MpvScheduledTask { future.cancel(false) }
    }

    override fun close() {
        scheduler.shutdownNow()
    }
}

internal fun defaultMpvExecutor(): java.util.concurrent.Executor =
    Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mpv-engine").apply { isDaemon = true }
    }
