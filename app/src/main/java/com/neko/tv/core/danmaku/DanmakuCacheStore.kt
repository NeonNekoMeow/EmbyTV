package com.neko.tv.core.danmaku

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.security.MessageDigest
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface DanmakuCacheStore {
    suspend fun get(
        itemId: String,
        candidateId: String,
        serverUrl: String = "",
        source: String? = null,
    ): List<DanmakuComment>?

    suspend fun put(
        itemId: String,
        candidateId: String,
        comments: List<DanmakuComment>,
        serverUrl: String = "",
        source: String? = null,
    )

    suspend fun clear()
}

internal fun danmakuCacheKey(
    itemId: String,
    candidateId: String,
    serverUrl: String,
    source: String?,
): String = listOf(
    serverUrl.trim().trimEnd('/'),
    source.orEmpty(),
    itemId,
    candidateId,
).joinToString("|")

class InMemoryDanmakuCacheStore : DanmakuCacheStore {
    private val entries = LinkedHashMap<String, List<DanmakuComment>>()

    override suspend fun get(
        itemId: String,
        candidateId: String,
        serverUrl: String,
        source: String?,
    ): List<DanmakuComment>? = entries[danmakuCacheKey(itemId, candidateId, serverUrl, source)]

    override suspend fun put(
        itemId: String,
        candidateId: String,
        comments: List<DanmakuComment>,
        serverUrl: String,
        source: String?,
    ) {
        entries[danmakuCacheKey(itemId, candidateId, serverUrl, source)] = comments
    }

    override suspend fun clear() {
        entries.clear()
    }
}

/**
 * Bounded file cache under `filesDir/danmaku_cache`. Stores only parsed comments (never tokens or
 * request URLs), writes atomically and evicts the oldest files beyond the entry/size limits.
 * The key hashes serverUrl + candidate source + itemId + candidateId and files use a `_v1.json`
 * suffix so older incompatible cache files are silently ignored and rebuilt.
 */
@Singleton
class FileDanmakuCacheStore(
    private val directory: File,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) : DanmakuCacheStore {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()

    override suspend fun get(
        itemId: String,
        candidateId: String,
        serverUrl: String,
        source: String?,
    ): List<DanmakuComment>? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val file = fileFor(itemId, candidateId, serverUrl, source)
                if (!file.exists()) return@synchronized null
                val decoded = runCatching {
                    val dto = json.decodeFromString<List<CachedComment>>(file.readText(Charsets.UTF_8))
                    dto.map { it.toModel() }
                }.getOrNull()
                if (decoded == null) {
                    file.delete()
                    return@synchronized null
                }
                file.setLastModified(System.currentTimeMillis())
                decoded
            }
        }

    override suspend fun put(
        itemId: String,
        candidateId: String,
        comments: List<DanmakuComment>,
        serverUrl: String,
        source: String?,
    ) {
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                runCatching {
                    directory.mkdirs()
                    val file = fileFor(itemId, candidateId, serverUrl, source)
                    val temp = File(directory, file.name + ".part")
                    val payload = json.encodeToString(comments.map { CachedComment.from(it) })
                    temp.writeText(payload, Charsets.UTF_8)
                    if (file.exists()) file.delete()
                    if (!temp.renameTo(file)) {
                        temp.copyTo(file, overwrite = true)
                        temp.delete()
                    }
                    file.setLastModified(System.currentTimeMillis())
                    prune()
                }
            }
        }
    }

    override suspend fun clear() {
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                directory.listFiles()?.forEach { it.delete() }
            }
        }
    }

    private fun prune() {
        val files = directory.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?.sortedBy { it.lastModified() }
            ?.toMutableList()
            ?: return
        while (files.size > maxEntries) {
            files.removeAt(0).delete()
        }
        var total = files.sumOf { it.length() }
        while (total > maxBytes && files.isNotEmpty()) {
            val oldest = files.removeAt(0)
            total -= oldest.length()
            oldest.delete()
        }
    }

    private fun fileFor(
        itemId: String,
        candidateId: String,
        serverUrl: String,
        source: String?,
    ): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(danmakuCacheKey(itemId, candidateId, serverUrl, source).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(directory, "${digest}_v1.json")
    }

    @Serializable
    private data class CachedComment(
        val id: Long,
        val timeMs: Long,
        val text: String,
        val mode: String = DanmakuCommentMode.ROLLING.name,
        val color: Int = 0xFFFFFF,
        val fontSize: Int = DanmakuParser.DEFAULT_FONT_SIZE,
        val userId: Long? = null,
    ) {
        fun toModel(): DanmakuComment = DanmakuComment(
            id = id,
            timeMs = timeMs,
            text = text,
            mode = runCatching { DanmakuCommentMode.valueOf(mode) }
                .getOrDefault(DanmakuCommentMode.ROLLING),
            color = color,
            fontSize = fontSize,
            userId = userId,
        )

        companion object {
            fun from(comment: DanmakuComment): CachedComment = CachedComment(
                id = comment.id,
                timeMs = comment.timeMs,
                text = comment.text,
                mode = comment.mode.name,
                color = comment.color,
                fontSize = comment.fontSize,
                userId = comment.userId,
            )
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 100
        const val DEFAULT_MAX_BYTES: Long = 50L * 1024L * 1024L
    }
}

@Module
@InstallIn(SingletonComponent::class)
object DanmakuCacheModule {
    @Provides
    @Singleton
    fun provideDanmakuCacheStore(
        @ApplicationContext context: Context,
    ): DanmakuCacheStore = FileDanmakuCacheStore(File(context.filesDir, "danmaku_cache"))
}
