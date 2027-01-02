package com.neko.tv.core.player

import com.neko.tv.core.settings.AudioLanguagePreference

/** Last manually chosen track languages for one user/server pair (normalized language tags only). */
data class TrackLanguageMemory(
    val audioLanguage: String? = null,
    val subtitleLanguage: String? = null,
)

/** Pure initial audio/subtitle track selection shared by PlaybackController and JVM tests. */
object TrackSelectionPolicy {

    private val CHINESE_HANS = listOf("zh-hans", "zh-cn", "zh-sg")
    private val CHINESE_HANT = listOf("zh-hant", "zh-tw", "zh-hk")
    private val ENGLISH = listOf("en")
    private val JAPANESE = listOf("ja")

    /** Normalizes Emby language tags to stable lowercase tags; null when unknown/undetermined. */
    fun normalizeLanguage(raw: String?): String? {
        val value = raw?.trim()?.lowercase()?.replace('_', '-') ?: return null
        if (value.isEmpty() || value == "und" || value == "unknown") return null
        return when {
            value == "chi" || value == "zho" || value == "cmn" || value == "chs" ||
                value == "chinese" || value == "mandarin" -> "zh-hans"
            value == "cht" -> "zh-hant"
            value == "eng" || value == "english" -> "en"
            value == "jpn" || value == "jp" || value == "japanese" -> "ja"
            value.startsWith("zh") -> when {
                value.contains("hant") || value.contains("tw") || value.contains("hk") -> "zh-hant"
                value.contains("hans") || value.contains("cn") || value.contains("sg") -> "zh-hans"
                else -> "zh"
            }
            else -> value
        }
    }

    fun preferredAudioPrefixes(preference: AudioLanguagePreference): List<String> = when (preference) {
        AudioLanguagePreference.AUTO -> emptyList()
        AudioLanguagePreference.PREFER_CHINESE -> CHINESE_HANS + "zh" + CHINESE_HANT
        AudioLanguagePreference.PREFER_ZH_HANT -> CHINESE_HANT + "zh"
        AudioLanguagePreference.PREFER_ENGLISH -> ENGLISH
        AudioLanguagePreference.PREFER_JAPANESE -> JAPANESE
    }

    fun languageMatches(streamLanguage: String?, prefix: String): Boolean {
        val language = normalizeLanguage(streamLanguage) ?: return false
        val target = normalizeLanguage(prefix) ?: return false
        return language == target || language.startsWith("$target-") || target.startsWith("$language-")
    }

    /**
     * Picks the initial audio track: per-item stored index is handled by the caller; this policy
     * resolves preferred language -> remembered language -> server default. Commentary tracks are
     * only chosen when no regular track matches.
     */
    fun pickAudioStream(
        streams: List<PlaybackStream>,
        defaultStream: PlaybackStream?,
        preference: AudioLanguagePreference,
        rememberedLanguage: String?,
        preferEmbedded: Boolean,
    ): PlaybackStream? {
        val preferredPrefixes = preferredAudioPrefixes(preference)
        val memory = normalizeLanguage(rememberedLanguage)
        val candidates = listOfNotNull(
            preferredPrefixes.takeIf { it.isNotEmpty() }?.let { prefixes -> pickAudioByPrefixes(streams, prefixes, preferEmbedded) },
            memory?.let { pickAudioByPrefixes(streams, listOf(it), preferEmbedded) },
        )
        return candidates.firstOrNull() ?: defaultStream ?: streams.firstOrNull()
    }

    private fun pickAudioByPrefixes(
        streams: List<PlaybackStream>,
        prefixes: List<String>,
        preferEmbedded: Boolean,
    ): PlaybackStream? {
        for (prefix in prefixes) {
            val regular = streams.asSequence()
                .filter { !isCommentary(it) }
                .filter { languageMatches(it.language, prefix) }
                .sortedWith(audioOrder(preferEmbedded))
                .firstOrNull()
            if (regular != null) return regular
        }
        // Commentary matches only when nothing regular matches the preferred language.
        for (prefix in prefixes) {
            val fallback = streams.asSequence()
                .filter { isCommentary(it) && languageMatches(it.language, prefix) }
                .sortedWith(audioOrder(preferEmbedded))
                .firstOrNull()
            if (fallback != null) return fallback
        }
        return null
    }

    private fun audioOrder(preferEmbedded: Boolean): Comparator<PlaybackStream> =
        compareBy<PlaybackStream> { if (it.isDefault) 0 else 1 }
            .thenBy { stream ->
                if (preferEmbedded) {
                    if (stream.isExternal) 1 else 0
                } else {
                    if (stream.isExternal) 0 else 1
                }
            }
            .thenBy { it.embyIndex }

    private fun isCommentary(stream: PlaybackStream): Boolean {
        val title = stream.displayTitle.lowercase()
        return title.contains("commentary") || title.contains("评论") || title.contains("解说")
    }

    /**
     * Picks an initial subtitle track by language when no explicit subtitle preference/none
     * selected: preferred language -> backup language -> remembered language. Forced tracks are
     * included only when [includeForced] is enabled.
     */
    fun pickSubtitleStreamByLanguage(
        streams: List<PlaybackStream>,
        prefixes: List<String>,
        includeForced: Boolean,
        preferEmbedded: Boolean,
    ): PlaybackStream? {
        for (prefix in prefixes) {
            val match = streams.asSequence()
                .filter { includeForced || !it.isForced }
                .filter { it.language != null && languageMatches(it.language, prefix) }
                .sortedWith(subtitleOrder(preferEmbedded))
                .firstOrNull()
            if (match != null) return match
        }
        return null
    }

    private fun subtitleOrder(preferEmbedded: Boolean): Comparator<PlaybackStream> =
        compareBy<PlaybackStream> { stream ->
            if (preferEmbedded) {
                if (stream.isExternal) 1 else 0
            } else {
                if (stream.isExternal) 0 else 1
            }
        }.thenBy { it.embyIndex }
}
