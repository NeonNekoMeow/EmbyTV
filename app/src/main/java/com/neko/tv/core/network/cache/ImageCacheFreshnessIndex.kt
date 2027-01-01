package com.neko.tv.core.network.cache

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Persistent map of `sha256(imageUrl) -> fetchedAtEpochMs` enforcing a 24h image freshness
 * window across process restarts. Only URL hashes and timestamps are stored; image bytes stay
 * in Coil's disk cache. Writes are coalesced and atomically replace the JSON file.
 */
class ImageCacheFreshnessIndex internal constructor(
    private val file: AtomicJsonFile,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val persistDelayMs: Long = PERSIST_DEBOUNCE_MILLIS,
    private val autoPersist: Boolean = true,
) {
    internal constructor(
        file: File,
        autoPersist: Boolean = false,
    ) : this(
        file = AtomicJsonFile(file),
        ioDispatcher = Dispatchers.IO,
        persistDelayMs = PERSIST_DEBOUNCE_MILLIS,
        autoPersist = autoPersist,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }
    private val memoryLock = Any()
    private val fileMutex = Mutex()
    private val entries = LinkedHashMap<String, Long>(16, 0.75f, true)
    private var loaded = false
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val persistScheduled = AtomicBoolean(false)

    suspend fun get(url: String): Long? {
        ensureLoaded()
        val key = keyFor(url)
        return synchronized(memoryLock) { entries[key] }
    }

    suspend fun markFetched(url: String, fetchedAtEpochMs: Long) {
        ensureLoaded()
        val key = keyFor(url)
        synchronized(memoryLock) {
            entries[key] = fetchedAtEpochMs
            trimLocked()
        }
        if (autoPersist) schedulePersist()
    }

    suspend fun clear() {
        ensureLoaded()
        fileMutex.withLock {
            val emptyPayload = synchronized(memoryLock) {
                entries.clear()
                encodeLocked()
            }
            withContext(ioDispatcher) {
                if (!file.delete()) {
                    file.writeText(emptyPayload)
                }
            }
        }
    }

    internal suspend fun flush() {
        ensureLoaded()
        fileMutex.withLock {
            val payload = synchronized(memoryLock) { encodeLocked() }
            withContext(ioDispatcher) { file.writeText(payload) }
        }
    }

    private suspend fun ensureLoaded() {
        if (isLoaded()) return
        fileMutex.withLock {
            if (isLoaded()) return
            val text = withContext(ioDispatcher) { file.readTextOrNull() }
            if (!text.isNullOrBlank()) {
                val parsed = runCatching {
                    json.decodeFromString(ImageFreshnessFile.serializer(), text)
                }.getOrNull()
                if (parsed != null && parsed.version == VERSION) {
                    synchronized(memoryLock) {
                        parsed.entries.forEach { entry ->
                            if (entry.hash.isBlank()) return@forEach
                            entries[entry.hash] = entry.fetchedAtEpochMs
                        }
                        trimLocked()
                    }
                }
            }
            synchronized(memoryLock) { loaded = true }
        }
    }

    private fun isLoaded(): Boolean = synchronized(memoryLock) { loaded }

    private fun encodeLocked(): String {
        val record = ImageFreshnessFile(
            version = VERSION,
            entries = entries.map { (hash, fetchedAt) ->
                ImageFreshnessEntry(hash = hash, fetchedAtEpochMs = fetchedAt)
            },
        )
        return json.encodeToString(ImageFreshnessFile.serializer(), record)
    }

    private fun trimLocked() {
        while (entries.size > MAX_ENTRIES) {
            val iterator = entries.entries.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }

    private fun schedulePersist() {
        if (!persistScheduled.compareAndSet(false, true)) return
        persistScope.launch {
            delay(persistDelayMs)
            persistScheduled.set(false)
            try {
                flush()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // Best effort: the in-memory index stays authoritative for this process.
            }
        }
    }

    companion object {
        const val FILE_RELATIVE_PATH = "external_cache/image_freshness_v1.json"
        const val VERSION = 1
        const val MAX_ENTRIES = 5000
        const val PERSIST_DEBOUNCE_MILLIS = 500L

        fun create(file: File): ImageCacheFreshnessIndex = ImageCacheFreshnessIndex(
            file = AtomicJsonFile(file),
            ioDispatcher = Dispatchers.IO,
            persistDelayMs = PERSIST_DEBOUNCE_MILLIS,
            autoPersist = true,
        )

        internal fun keyFor(url: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(url.toByteArray(Charsets.UTF_8))
            val builder = StringBuilder(digest.size * 2)
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                builder.append(HEX[value ushr 4])
                builder.append(HEX[value and 0x0F])
            }
            return builder.toString()
        }

        private const val HEX = "0123456789abcdef"
    }
}

/** Pure 24h freshness policy for image cache entries. */
object ImageCacheFreshnessPolicy {
    const val TTL_MILLIS: Long = 24L * 60L * 60L * 1000L

    fun isFresh(nowMillis: Long, fetchedAtMillis: Long?): Boolean {
        if (fetchedAtMillis == null) return false
        if (nowMillis < fetchedAtMillis) return false
        return nowMillis - fetchedAtMillis < TTL_MILLIS
    }

    fun shouldForceRefresh(nowMillis: Long, fetchedAtMillis: Long?): Boolean =
        fetchedAtMillis != null && !isFresh(nowMillis, fetchedAtMillis)
}

@Serializable
internal data class ImageFreshnessFile(
    val version: Int = ImageCacheFreshnessIndex.VERSION,
    val entries: List<ImageFreshnessEntry> = emptyList(),
)

@Serializable
internal data class ImageFreshnessEntry(
    val hash: String = "",
    val fetchedAtEpochMs: Long = 0L,
)
