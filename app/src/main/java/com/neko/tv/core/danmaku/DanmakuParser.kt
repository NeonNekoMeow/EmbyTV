package com.neko.tv.core.danmaku

import java.io.StringReader
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import javax.xml.parsers.SAXParserFactory

/**
 * Parser for the generic danmaku HTTP contract.
 *
 * Search response (JSON): an array, or an object containing one of `candidates`, `results`, `items`
 * or `data` as an array. Each candidate carries an id plus optional title/season/episode/source.
 *
 * Comments response: JSON array or an object with one of `comments`, `danmaku`, `items`, `data`;
 * or XML with `<d p="time,mode,size,color,user,...">text</d>` entries (time in seconds) or
 * `<comment timeMs="..." ...>text</comment>`. JSON timeMs is milliseconds; `time`/`position` are
 * seconds. Malformed entries are skipped rather than failing the whole list.
 */
object DanmakuParser {

    const val MAX_COMMENTS: Int = 20_000
    const val MAX_TEXT_LENGTH: Int = 500
    const val MAX_CANDIDATES: Int = 100
    const val DEFAULT_COLOR: Int = 0xFFFFFF
    const val DEFAULT_FONT_SIZE: Int = 22
    private const val MAX_TIME_MS = 24L * 60L * 60L * 1000L

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val EPISODE_NUMBER_PATTERNS = listOf(
        Regex("""第\s*(\d+)\s*[集话期]"""),
        Regex("""(?i)Episode\s*(\d+)"""),
        Regex("""(?i)(?:^|[\s_\-])E(\d+)(?:$|[\s_\-])"""),
    )

    private fun extractEpisodeNumber(title: String): Int? =
        EPISODE_NUMBER_PATTERNS.firstNotNullOfOrNull { pattern ->
            pattern.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }

    fun parseSearch(body: String): List<DanmakuMatchCandidate> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrElse {
            throw IllegalArgumentException("invalid search json")
        }
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> searchArrayOf(root)
            else -> null
        } ?: throw IllegalArgumentException("missing candidates")
        return array.asSequence()
            .mapNotNull { it as? JsonObject }
            .mapIndexedNotNull { index, obj -> obj.toCandidate(index) }
            .distinctBy { it.id }
            .take(MAX_CANDIDATES)
            .toList()
    }

    private fun searchArrayOf(obj: JsonObject): JsonArray? {
        val keys = listOf("candidates", "results", "items", "data", "episodes")
        for (key in keys) {
            val element = obj[key] ?: continue
            when (element) {
                is JsonArray -> return element
                is JsonObject -> {
                    val nested = listOf("candidates", "results", "items", "episodes")
                        .firstNotNullOfOrNull { nestedKey -> element[nestedKey] as? JsonArray }
                    if (nested != null) return nested
                }
                else -> Unit
            }
        }
        return null
    }

    private fun JsonObject.toCandidate(index: Int): DanmakuMatchCandidate? {
        val id = stringOf("id", "episodeId", "episode_id", "cid", "commentId", "key")
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val title = stringOf(
            "title",
            "name",
            "animeTitle",
            "anime_title",
            "seriesName",
            "episodeTitle",
            "episode_title",
        ).orEmpty().trim()
        return DanmakuMatchCandidate(
            id = id,
            title = title.ifBlank { id },
            seasonNumber = intOf("season", "seasonNumber", "season_number", "seasonNo"),
            episodeNumber = intOf("episode", "episodeNumber", "episode_number", "episodeNo", "ep"),
            source = stringOf("source", "platform", "site", "provider")?.trim()?.takeIf { it.isNotEmpty() },
            episodeTitle = stringOf(
                "episodeTitle",
                "episode_title",
                "episodeName",
                "episode_name",
            )?.trim()?.takeIf { it.isNotEmpty() },
            commentCount = commentCountOf(),
            updatedAtMillis = updatedAtMillisOf(),
            matchScore = matchScoreOf(),
        )
    }

    private fun JsonObject.commentCountOf(): Int? =
        longOf(
            "commentCount",
            "comment_count",
            "danmakuCount",
            "danmaku_count",
            "count",
            "totalComments",
            "total_comments",
        )?.takeIf { it >= 0L }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()

    private fun JsonObject.updatedAtMillisOf(): Long? {
        val keys = listOf(
            "updatedAt",
            "updated_at",
            "updateTime",
            "update_time",
            "lastUpdated",
            "last_updated",
            "modified",
            "mtime",
            "updated",
        )
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            val parsed = if (primitive.isString) {
                parseTimeValue(primitive.content.trim())
            } else {
                primitive.doubleOrNull?.let(::epochToMillis)
                    ?: primitive.longOrNull?.let { epochToMillis(it.toDouble()) }
            }
            if (parsed != null) return parsed
        }
        return null
    }

    private fun parseTimeValue(raw: String): Long? {
        if (raw.isEmpty()) return null
        raw.toDoubleOrNull()?.let { return epochToMillis(it) }
        runCatching { return Instant.parse(raw).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
        runCatching {
            return LocalDateTime.parse(raw).toInstant(ZoneOffset.UTC).toEpochMilli()
        }
        return null
    }

    private fun epochToMillis(value: Double): Long? {
        if (!value.isFinite() || value <= 0.0) return null
        val millis = if (value < 100_000_000_000.0) {
            (value * 1000.0).toLong()
        } else {
            value.toLong()
        }
        return millis.takeIf { it > 0L }
    }

    private fun JsonObject.matchScoreOf(): Int? {
        val raw = doubleOf(
            "match",
            "matchScore",
            "match_score",
            "score",
            "accuracy",
            "relevance",
            "similarity",
        ) ?: return null
        if (!raw.isFinite() || raw < 0.0) return null
        val percent = if (raw <= 1.0) raw * 100.0 else raw
        return percent.roundToInt().coerceIn(0, 100)
    }

    fun parseComments(body: String): List<DanmakuComment> {
        if (body.all { it.isWhitespace() }) return emptyList()
        return if (isXmlBody(body)) parseXmlComments(body) else parseJsonComments(body)
    }

    /**
     * Shape-only diagnostics for a failed parse: the branch the body is routed to (`xml` / `json`)
     * and its first UTF-8 byte as hex. Never includes body text.
     */
    fun describeBody(body: String): String {
        val branch = if (isXmlBody(body)) "xml" else "json"
        val firstByte = body.firstOrNull()?.let { first ->
            first.toString().toByteArray(Charsets.UTF_8).firstOrNull()
        }
        val firstByteHex = firstByte?.let { "0x" + (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            ?: "none"
        return "branch=$branch firstByte=$firstByteHex"
    }

    private fun isXmlBody(body: String): Boolean {
        for (ch in body) {
            if (ch == '\uFEFF' || ch.isWhitespace()) continue
            return ch == '<'
        }
        return false
    }

    private fun parseJsonComments(body: String): List<DanmakuComment> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrElse {
            throw IllegalArgumentException("invalid comments json")
        }
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> commentArrayOf(root)
            else -> null
        } ?: throw IllegalArgumentException("missing comments")
        val result = ArrayList<DanmakuComment>(minOf(array.size, MAX_COMMENTS))
        val seenIds = HashSet<Long>()
        array.forEachIndexed { index, element ->
            if (result.size >= MAX_COMMENTS) return result
            val obj = element as? JsonObject ?: return@forEachIndexed
            val comment = obj.toComment(index + 1L) ?: return@forEachIndexed
            val unique = if (comment.id == Long.MIN_VALUE) comment else {
                if (!seenIds.add(comment.id)) return@forEachIndexed
                comment
            }
            result.add(unique)
        }
        return result.sortedBy { it.timeMs }
    }

    private fun commentArrayOf(obj: JsonObject): JsonArray? {
        val keys = listOf("comments", "danmaku", "danmakuList", "items", "data", "list")
        for (key in keys) {
            val element = obj[key] ?: continue
            when (element) {
                is JsonArray -> return element
                is JsonObject -> {
                    val nested = listOf("comments", "danmaku", "items", "list")
                        .firstNotNullOfOrNull { nestedKey -> element[nestedKey] as? JsonArray }
                    if (nested != null) return nested
                }
                else -> Unit
            }
        }
        return null
    }

    private fun JsonObject.toComment(fallbackId: Long): DanmakuComment? {
        // danmu_api JSON (DanDanPlay-compatible): {"p":"time,mode,color,[source]","m":"text","cid":1}
        val pValue = stringOf("p")
        val mValue = stringOf("m")
        if (pValue != null && mValue != null) {
            val text = sanitizeText(mValue)
            if (text.isEmpty()) return null
            return parsePComment(
                p = pValue,
                text = text,
                fallbackId = fallbackId,
                explicitId = longOf("cid", "id", "danmakuId", "commentId"),
            )
        }
        val text = stringOf("text", "content", "message", "msg", "body")
            ?.let(::sanitizeText)
            ?: return null
        if (text.isEmpty()) return null
        val timeMs = timeMsOf()
        val mode = modeOf(this["mode"] ?: this["type"])
        val color = colorOf(this["color"] ?: this["textColor"])
        val size = intOf("size", "fontSize", "textSize")?.coerceIn(12, 48) ?: DEFAULT_FONT_SIZE
        val userId = longOf("userId", "user", "uid")
        val id = longOf("id", "danmakuId", "commentId") ?: Long.MIN_VALUE
        return DanmakuComment(
            id = if (id == Long.MIN_VALUE) -fallbackId else id,
            timeMs = timeMs,
            text = text,
            mode = mode,
            color = color,
            fontSize = size,
            userId = userId,
        )
    }

    /**
     * Parses danmu_api / DanDanPlay `p` values: `time,mode,color,[source]` (4 fields) or the
     * Bilibili-style `time,mode,font,color,...` (8+ fields).
     */
    private fun parsePComment(
        p: String,
        text: String,
        fallbackId: Long,
        explicitId: Long?,
    ): DanmakuComment? {
        val parts = p.split(',')
        val seconds = parts.getOrNull(0)?.trim()?.toDoubleOrNull() ?: return null
        val mode = parseModeValue(parts.getOrNull(1)?.trim()?.toIntOrNull())
        val colorIndex = when {
            parts.size >= 8 -> 3
            parts.size == 4 -> 2
            parts.size >= 3 -> 2
            else -> -1
        }
        val color = if (colorIndex >= 0) {
            parseColorValue(parts.getOrNull(colorIndex)?.trim()?.toLongOrNull()) ?: DEFAULT_COLOR
        } else {
            DEFAULT_COLOR
        }
        val userId = if (parts.size >= 8) parts.getOrNull(4)?.trim()?.toLongOrNull() else null
        val id = explicitId ?: -fallbackId
        return DanmakuComment(
            id = id,
            timeMs = (seconds * 1000.0).toLong().coerceIn(0L, MAX_TIME_MS),
            text = text,
            mode = mode,
            color = color,
            fontSize = DEFAULT_FONT_SIZE,
            userId = userId,
        )
    }

    fun parseDanmuApiMatch(
        body: String,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
    ): List<DanmakuMatchCandidate> {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val matches = root["matches"] as? JsonArray ?: return emptyList()
        return matches.asSequence()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { obj ->
                val episodeId = obj.stringOf("episodeId", "episode_id")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val animeTitle = obj.stringOf("animeTitle", "anime_title").orEmpty().trim()
                val episodeTitle = obj.stringOf("episodeTitle", "episode_title").orEmpty().trim()
                val title = listOf(animeTitle, episodeTitle)
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .joinToString(" - ")
                    .ifBlank { episodeId }
                DanmakuMatchCandidate(
                    id = episodeId,
                    title = title,
                    seasonNumber = seasonNumber,
                    episodeNumber = episodeNumber,
                    source = obj.stringOf("source")?.trim()?.takeIf { it.isNotEmpty() },
                    fromDanmuApi = true,
                    episodeTitle = episodeTitle.takeIf { it.isNotEmpty() },
                    commentCount = obj.commentCountOf(),
                    updatedAtMillis = obj.updatedAtMillisOf(),
                    matchScore = obj.matchScoreOf(),
                )
            }
            .distinctBy { it.id }
            .take(MAX_CANDIDATES)
            .toList()
    }

    fun parseDanmuApiAnimes(body: String): List<DanmuApiAnime> {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val animes = root["animes"] as? JsonArray ?: return emptyList()
        return animes.asSequence()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { obj ->
                val id = obj.stringOf("animeId", "bangumiId", "anime_id")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val title = obj.stringOf("animeTitle", "title", "name").orEmpty().trim().ifBlank { id }
                DanmuApiAnime(
                    id = id,
                    title = title,
                    source = obj.stringOf("source")?.trim()?.takeIf { it.isNotEmpty() },
                )
            }
            .take(MAX_CANDIDATES)
            .toList()
    }

    fun parseDanmuApiEpisodes(body: String): List<DanmuApiEpisode> {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val bangumi = root["bangumi"] as? JsonObject ?: return emptyList()
        val episodes = bangumi["episodes"] as? JsonArray ?: return emptyList()
        return episodes.asSequence()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { obj ->
                val id = obj.stringOf("episodeId", "episode_id", "id")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val title = obj.stringOf("episodeTitle", "episode_title", "title").orEmpty().trim()
                val rawNumber = obj.stringOf("episodeNumber", "episode_number", "episode")
                val number = rawNumber?.trim()?.toIntOrNull() ?: extractEpisodeNumber(title)
                DanmuApiEpisode(
                    id = id,
                    title = title.ifBlank { id },
                    episodeNumber = number,
                )
            }
            .take(MAX_CANDIDATES)
            .toList()
    }

    private fun JsonObject.timeMsOf(): Long {
        longOf("timeMs", "time_ms", "positionMs", "position_ms")?.let {
            return it.coerceIn(0L, MAX_TIME_MS)
        }
        val seconds = doubleOf("time", "position", "start", "timeSeconds", "time_seconds") ?: 0.0
        return (seconds * 1000.0).toLong().coerceIn(0L, MAX_TIME_MS)
    }

    private fun parseXmlComments(body: String): List<DanmakuComment> {
        val result = ArrayList<DanmakuComment>()
        val seen = HashSet<Long>()
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
        }
        val reader = factory.newSAXParser().xmlReader
        runCatching { reader.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { reader.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        val handler = object : DefaultHandler() {
            private var buffer: StringBuilder? = null
            private var attrs: Attributes? = null
            private var tagName: String? = null
            private var counter = 0L

            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                val name = (localName?.takeIf { it.isNotEmpty() } ?: qName ?: "").lowercase()
                if (name == "d" || name == "comment" || name == "item" || name == "danmaku") {
                    buffer = StringBuilder()
                    attrs = attributes
                    tagName = name
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                buffer?.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                val name = (localName?.takeIf { it.isNotEmpty() } ?: qName ?: "").lowercase()
                if (name != tagName) return
                val text = sanitizeText(buffer?.toString().orEmpty())
                val attributes = attrs
                buffer = null
                attrs = null
                tagName = null
                if (text.isEmpty() || attributes == null || result.size >= MAX_COMMENTS) return
                counter += 1L
                val comment = if (name == "d") parseXmlD(attributes, text, counter)
                else parseXmlAttributes(attributes, text, counter)
                if (comment != null && seen.add(comment.id)) result.add(comment)
            }
        }
        reader.contentHandler = handler
        reader.errorHandler = DefaultHandler()
        reader.parse(InputSource(StringReader(body)))
        return result.take(MAX_COMMENTS).sortedBy { it.timeMs }
    }

    private fun parseXmlD(attrs: Attributes, text: String, fallbackId: Long): DanmakuComment? {
        val p = attrs.getValue("p").orEmpty()
        val parts = p.split(',')
        val seconds = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
        val mode = parseModeValue(parts.getOrNull(1)?.toIntOrNull())
        val fontSize = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(12, 48) ?: DEFAULT_FONT_SIZE
        val color = parseColorValue(parts.getOrNull(3)?.toLongOrNull()) ?: DEFAULT_COLOR
        val userId = parts.getOrNull(4)?.toLongOrNull()
        return DanmakuComment(
            id = fallbackId,
            timeMs = (seconds * 1000.0).toLong().coerceIn(0L, MAX_TIME_MS),
            text = text,
            mode = mode,
            color = color,
            fontSize = fontSize,
            userId = userId,
        )
    }

    private fun parseXmlAttributes(attrs: Attributes, text: String, fallbackId: Long): DanmakuComment? {
        val timeMs = attrs.getValue("timeMs")?.toLongOrNull()
            ?: attrs.getValue("time_ms")?.toLongOrNull()
            ?: attrs.getValue("time")?.toDoubleOrNull()?.let { (it * 1000.0).toLong() }
            ?: attrs.getValue("position")?.toDoubleOrNull()?.let { (it * 1000.0).toLong() }
            ?: return null
        val attributeText = attrs.getValue("text")?.let(::sanitizeText)
        val finalText = text.ifEmpty { attributeText.orEmpty() }
        if (finalText.isEmpty()) return null
        val rawMode = attrs.getValue("mode")
        val mode = if (rawMode != null) {
            rawMode.toIntOrNull()?.let(::parseModeValue) ?: parseModeString(rawMode)
        } else {
            parseModeString(attrs.getValue("type"))
        }
        val color = parseColorValue(attrs.getValue("color")?.toLongOrNull()) ?: DEFAULT_COLOR
        val fontSize = attrs.getValue("size")?.toIntOrNull()?.coerceIn(12, 48) ?: DEFAULT_FONT_SIZE
        return DanmakuComment(
            id = fallbackId,
            timeMs = timeMs.coerceIn(0L, MAX_TIME_MS),
            text = finalText,
            mode = mode,
            color = color,
            fontSize = fontSize,
            userId = attrs.getValue("user")?.toLongOrNull(),
        )
    }

    private fun modeOf(element: JsonElement?): DanmakuCommentMode {
        val primitive = element as? JsonPrimitive ?: return DanmakuCommentMode.ROLLING
        val value = primitive.content
        return value.toIntOrNull()?.let(::parseModeValue) ?: parseModeString(value)
    }

    private fun parseModeValue(value: Int?): DanmakuCommentMode = when (value) {
        4 -> DanmakuCommentMode.BOTTOM
        5 -> DanmakuCommentMode.TOP
        else -> DanmakuCommentMode.ROLLING
    }

    private fun parseModeString(value: String?): DanmakuCommentMode = when (value?.trim()?.lowercase()) {
        "top", "fixed_top", "5" -> DanmakuCommentMode.TOP
        "bottom", "fixed_bottom", "4" -> DanmakuCommentMode.BOTTOM
        else -> DanmakuCommentMode.ROLLING
    }

    private fun colorOf(element: JsonElement?): Int {
        val primitive = element as? JsonPrimitive ?: return DEFAULT_COLOR
        val raw = primitive.content.trim()
        val parsed = if (raw.startsWith("#")) {
            raw.removePrefix("#").takeIf { it.length == 6 || it.length == 8 }?.toLongOrNull(16)
        } else {
            raw.toLongOrNull()
        }
        return parseColorValue(parsed) ?: DEFAULT_COLOR
    }

    private fun parseColorValue(raw: Long?): Int? {
        if (raw == null) return null
        val rgb = (raw.toInt() and 0xFFFFFF)
        return if (rgb == 0 && raw == 0L) null else rgb
    }

    private fun sanitizeText(raw: String): String {
        val cleaned = buildString {
            raw.forEach { ch ->
                when {
                    ch == '\n' || ch == '\r' || ch == '\t' -> append(' ')
                    ch.isISOControl() -> Unit
                    else -> append(ch)
                }
            }
        }.trim()
        return cleaned.take(MAX_TEXT_LENGTH)
    }

    private fun JsonObject.stringOf(vararg keys: String): String? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            if (primitive.isString) {
                val value = primitive.content
                if (value.isNotBlank()) return value
            } else {
                val value = primitive.content
                if (value.isNotBlank()) return value
            }
        }
        return null
    }

    private fun JsonObject.intOf(vararg keys: String): Int? =
        longOf(*keys)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

    private fun JsonObject.longOf(vararg keys: String): Long? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            if (primitive.isString) {
                primitive.content.trim().toLongOrNull()?.let { return it }
            } else {
                primitive.longOrNull?.let { return it }
                primitive.doubleOrNull?.let { return it.toLong() }
                primitive.booleanOrNull?.let { return if (it) 1L else 0L }
            }
        }
        return null
    }

    private fun JsonObject.doubleOf(vararg keys: String): Double? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            if (primitive.isString) {
                primitive.content.trim().toDoubleOrNull()?.let { return it }
            } else {
                primitive.doubleOrNull?.let { return it }
                primitive.longOrNull?.let { return it.toDouble() }
            }
        }
        return null
    }
}
