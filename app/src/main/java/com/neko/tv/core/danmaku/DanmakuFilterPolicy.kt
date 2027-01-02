package com.neko.tv.core.danmaku

/** Pure local danmaku filtering, time shifting and density helpers. */
object DanmakuFilterPolicy {

    private const val BASE_MAX_ON_SCREEN = 40

    fun maxOnScreenCount(densityPercent: Int): Int {
        val percent = densityPercent.coerceIn(25, 200)
        return ((BASE_MAX_ON_SCREEN * percent) / 100).coerceIn(8, 160)
    }

    fun compileRegexes(patterns: List<String>): List<Regex> =
        patterns.take(DanmakuPreferencesMapping.MAX_BLOCKED_REGEXES).mapNotNull { pattern ->
            runCatching { Regex(pattern) }.getOrNull()
        }

    fun matches(comment: DanmakuComment, config: DanmakuConfig, compiledRegexes: List<Regex>): Boolean {
        if (!config.modeFilter.allows(comment.mode)) return false
        if (config.blockedColors.any { blocked ->
                (blocked and 0x00FFFFFF) == (comment.color and 0x00FFFFFF)
            }
        ) {
            return false
        }
        val userId = comment.userId?.toString()
        if (userId != null && config.blockedUsers.any { it == userId }) return false
        val lowerText by lazy { comment.text.lowercase() }
        if (config.blockedKeywords.any { keyword ->
                keyword.isNotEmpty() && lowerText.contains(keyword.lowercase())
            }
        ) {
            return false
        }
        if (compiledRegexes.any { regex -> regex.containsMatchIn(comment.text) }) return false
        return true
    }

    fun shiftTime(comment: DanmakuComment, offsetMs: Int): DanmakuComment? {
        if (offsetMs == 0) return comment
        val shifted = comment.timeMs + offsetMs
        if (shifted < 0L) return null
        return comment.copy(timeMs = shifted)
    }

    fun filter(comments: List<DanmakuComment>, config: DanmakuConfig): List<DanmakuComment> {
        val regexes = compileRegexes(config.blockedRegexes)
        return comments.asSequence()
            .filter { matches(it, config, regexes) }
            .mapNotNull { shiftTime(it, config.timeOffsetMs) }
            .toList()
    }
}
