package com.neko.tv.feature.settings

/** Expected API Key lengths enforced by the input dialog (emby-input-dialog.html). */
const val API_KEY_LENGTH_TMDB: Int = 32
const val API_KEY_LENGTH_MDBLIST: Int = 25
const val API_KEY_LENGTH_OPENSUBTITLES: Int = 16
const val API_KEY_LENGTH_YOUTUBE: Int = 39

/** Extra characters allowed past the expected length so the counter can turn red and report. */
const val API_KEY_EXTRA_INPUT_SLOTS: Int = 8

fun expectedApiKeyLength(kind: ApiKeyKind): Int = when (kind) {
    ApiKeyKind.TMDB -> API_KEY_LENGTH_TMDB
    ApiKeyKind.MDBLIST -> API_KEY_LENGTH_MDBLIST
    ApiKeyKind.OPENSUBTITLES -> API_KEY_LENGTH_OPENSUBTITLES
    ApiKeyKind.YOUTUBE -> API_KEY_LENGTH_YOUTUBE
}

/** Input cap: expected length + 8 (matches the prototype's demo of the "over" counter). */
fun apiKeyInputLimit(kind: ApiKeyKind): Int = expectedApiKeyLength(kind) + API_KEY_EXTRA_INPUT_SLOTS

/** Counter value: trimmed text length, like the prototype's `value.trim().length`. */
fun apiKeyDraftCount(raw: String): Int = raw.trim().length

fun isApiKeyCountOver(kind: ApiKeyKind, raw: String): Boolean =
    apiKeyDraftCount(raw) > expectedApiKeyLength(kind)

enum class ApiKeyValidationError {
    EMPTY,
    INVALID_CHARS,
    LENGTH,
}

private val API_KEY_HEX_PATTERN = Regex("^[0-9a-fA-F]+$")
private val API_KEY_ALNUM_PATTERN = Regex("^[A-Za-z0-9_-]+$")

/**
 * TMDB v3 keys are 32-char hex; MDBList issues 25-char opaque alphanumeric tokens,
 * OpenSubtitles 16-char tokens and Google API keys are 39-char alphanumeric/underscore/hyphen
 * tokens, so only TMDB gets the strict hex charset rule.
 */
fun apiKeyUsesHexCharset(kind: ApiKeyKind): Boolean = kind == ApiKeyKind.TMDB

private fun apiKeyPattern(kind: ApiKeyKind): Regex =
    if (apiKeyUsesHexCharset(kind)) API_KEY_HEX_PATTERN else API_KEY_ALNUM_PATTERN

/**
 * Normalizes raw field input before it enters the draft: trims surrounding whitespace first
 * (so pasted padding cannot consume the input cap and truncate the key) then caps the length.
 * Interior whitespace is preserved so validation can still reject it as invalid.
 */
fun normalizeApiKeyInput(kind: ApiKeyKind, raw: String): String =
    raw.trim().take(apiKeyInputLimit(kind))

/**
 * Validates the draft exactly once on Save / OK-in-field (never while typing):
 * empty -> invalid characters (TMDB hex; other keys letters/digits/_/-; middle spaces invalid)
 * -> exact length. Surrounding whitespace is trimmed before validation; case is preserved.
 */
fun validateApiKeyDraft(kind: ApiKeyKind, raw: String): ApiKeyValidationError? {
    val value = raw.trim()
    if (value.isEmpty()) return ApiKeyValidationError.EMPTY
    if (!apiKeyPattern(kind).matches(value)) return ApiKeyValidationError.INVALID_CHARS
    if (value.length != expectedApiKeyLength(kind)) return ApiKeyValidationError.LENGTH
    return null
}

enum class ApiKeyFocusDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

/** Dialog focus grid: row 0 = [input, eye], row 1 = [取消, 保存, (清除)]. */
data class ApiKeyDialogFocus(val row: Int, val col: Int) {
    companion object {
        val FIELD = ApiKeyDialogFocus(0, 0)
        val EYE = ApiKeyDialogFocus(0, 1)
    }
}

enum class ApiKeyAction {
    CANCEL,
    SAVE,
    CLEAR,
}

/** Buttons in row 1: [取消, 保存] plus a trailing 清除 only when a key is already stored. */
fun apiKeyDialogActions(hasStoredKey: Boolean): List<ApiKeyAction> =
    if (hasStoredKey) {
        listOf(ApiKeyAction.CANCEL, ApiKeyAction.SAVE, ApiKeyAction.CLEAR)
    } else {
        listOf(ApiKeyAction.CANCEL, ApiKeyAction.SAVE)
    }

fun apiKeyActionAt(hasStoredKey: Boolean, col: Int): ApiKeyAction? =
    apiKeyDialogActions(hasStoredKey).getOrNull(col)

/** What the root handler should do for LEFT/RIGHT while the text field is focused. */
enum class ApiKeyFieldHorizontal {
    /** Let BasicTextField move the cursor / collapse the selection. */
    CURSOR,

    /** Cursor at the end (or text empty) and RIGHT: move focus to the eye button. */
    MOVE_TO_EYE,

    /** Cursor at the start (or text empty) and LEFT: stay in the field. */
    STAY,
}

fun apiKeyFieldHorizontalAction(
    direction: ApiKeyFocusDirection,
    selectionStart: Int,
    selectionEnd: Int,
    textLength: Int,
): ApiKeyFieldHorizontal {
    if (direction != ApiKeyFocusDirection.LEFT && direction != ApiKeyFocusDirection.RIGHT) {
        return ApiKeyFieldHorizontal.CURSOR
    }
    val collapsed = selectionStart == selectionEnd
    val empty = textLength == 0
    return if (direction == ApiKeyFocusDirection.LEFT) {
        if (empty || (collapsed && selectionStart == 0)) {
            ApiKeyFieldHorizontal.STAY
        } else {
            ApiKeyFieldHorizontal.CURSOR
        }
    } else {
        if (empty || (collapsed && selectionStart == textLength && selectionEnd == textLength)) {
            ApiKeyFieldHorizontal.MOVE_TO_EYE
        } else {
            ApiKeyFieldHorizontal.CURSOR
        }
    }
}

/**
 * Clamped D-pad movement between the two dialog rows. UP/DOWN keep the column and clamp to the
 * target row's last column; the button row clamps left/right without wrapping; the eye moves
 * left to the field and never wraps right.
 */
fun moveApiKeyDialogFocus(
    current: ApiKeyDialogFocus,
    direction: ApiKeyFocusDirection,
    hasStoredKey: Boolean,
    fieldHorizontalAction: ApiKeyFieldHorizontal = ApiKeyFieldHorizontal.CURSOR,
): ApiKeyDialogFocus {
    val actionCount = apiKeyDialogActions(hasStoredKey).size
    val actionsLastIndex = (actionCount - 1).coerceAtLeast(0)
    val row = current.row.coerceIn(0, 1)
    val col = if (row == 0) current.col.coerceIn(0, 1) else current.col.coerceIn(0, actionsLastIndex)
    return when (direction) {
        ApiKeyFocusDirection.UP -> if (row == 0) {
            ApiKeyDialogFocus(0, col)
        } else {
            ApiKeyDialogFocus(0, col.coerceAtMost(1))
        }
        ApiKeyFocusDirection.DOWN -> if (row == 0) {
            ApiKeyDialogFocus(1, col.coerceAtMost(actionsLastIndex))
        } else {
            ApiKeyDialogFocus(1, col)
        }
        ApiKeyFocusDirection.LEFT -> when {
            row == 1 -> ApiKeyDialogFocus(1, (col - 1).coerceAtLeast(0))
            col == 1 -> ApiKeyDialogFocus.FIELD
            else -> ApiKeyDialogFocus.FIELD
        }
        ApiKeyFocusDirection.RIGHT -> when {
            row == 1 -> ApiKeyDialogFocus(1, (col + 1).coerceAtMost(actionsLastIndex))
            col == 0 && fieldHorizontalAction == ApiKeyFieldHorizontal.MOVE_TO_EYE ->
                ApiKeyDialogFocus.EYE
            col == 0 -> ApiKeyDialogFocus.FIELD
            else -> ApiKeyDialogFocus.EYE
        }
    }
}
