package com.neko.tv.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiKeyDialogModelsTest {

    @Test
    fun expectedLengthsAndInputLimits_matchPrototype() {
        assertEquals(32, expectedApiKeyLength(ApiKeyKind.TMDB))
        assertEquals(25, expectedApiKeyLength(ApiKeyKind.MDBLIST))
        assertEquals(16, expectedApiKeyLength(ApiKeyKind.OPENSUBTITLES))
        assertEquals(39, expectedApiKeyLength(ApiKeyKind.YOUTUBE))
        assertEquals(40, apiKeyInputLimit(ApiKeyKind.TMDB))
        assertEquals(33, apiKeyInputLimit(ApiKeyKind.MDBLIST))
        assertEquals(24, apiKeyInputLimit(ApiKeyKind.OPENSUBTITLES))
        assertEquals(47, apiKeyInputLimit(ApiKeyKind.YOUTUBE))
    }

    @Test
    fun countAndOver_useTrimmedLength() {
        val tmdb = "a".repeat(32)
        assertEquals(0, apiKeyDraftCount("   "))
        assertEquals(32, apiKeyDraftCount("  $tmdb  "))
        assertFalse(isApiKeyCountOver(ApiKeyKind.TMDB, "  $tmdb  "))
        assertTrue(isApiKeyCountOver(ApiKeyKind.TMDB, tmdb + "a"))
        assertTrue(isApiKeyCountOver(ApiKeyKind.OPENSUBTITLES, "a".repeat(17)))
        assertFalse(isApiKeyCountOver(ApiKeyKind.OPENSUBTITLES, "a".repeat(16)))
    }

    @Test
    fun validation_reportsEmptyThenInvalidCharactersThenLength() {
        val tmdb = "a".repeat(32)
        assertEquals(ApiKeyValidationError.EMPTY, validateApiKeyDraft(ApiKeyKind.TMDB, ""))
        assertEquals(ApiKeyValidationError.EMPTY, validateApiKeyDraft(ApiKeyKind.TMDB, "   "))
        // Invalid characters are checked before length (prototype order).
        assertEquals(ApiKeyValidationError.INVALID_CHARS, validateApiKeyDraft(ApiKeyKind.TMDB, "xyz"))
        assertEquals(ApiKeyValidationError.INVALID_CHARS, validateApiKeyDraft(ApiKeyKind.TMDB, "abcd efgh"))
        assertEquals(ApiKeyValidationError.INVALID_CHARS, validateApiKeyDraft(ApiKeyKind.TMDB, "中文abcd"))
        assertEquals(ApiKeyValidationError.INVALID_CHARS, validateApiKeyDraft(ApiKeyKind.TMDB, tmdb + "g"))
        assertEquals(ApiKeyValidationError.LENGTH, validateApiKeyDraft(ApiKeyKind.TMDB, "a".repeat(12)))
        assertEquals(ApiKeyValidationError.LENGTH, validateApiKeyDraft(ApiKeyKind.TMDB, "a".repeat(33)))
        assertNull(validateApiKeyDraft(ApiKeyKind.TMDB, tmdb))
        // Surrounding whitespace is trimmed, uppercase hex is accepted, case is preserved.
        assertNull(validateApiKeyDraft(ApiKeyKind.TMDB, "  $tmdb  "))
        val mdblist = "1nrzlqty6yq2w3aygqezmj9xs"
        assertEquals(25, mdblist.length)
        assertNull(validateApiKeyDraft(ApiKeyKind.MDBLIST, mdblist))
        assertEquals(ApiKeyValidationError.LENGTH, validateApiKeyDraft(ApiKeyKind.MDBLIST, tmdb))
        val subtitles = "0123456789abcdef"
        assertNull(validateApiKeyDraft(ApiKeyKind.OPENSUBTITLES, subtitles))
        assertEquals(ApiKeyValidationError.LENGTH, validateApiKeyDraft(ApiKeyKind.OPENSUBTITLES, tmdb))
        assertEquals(ApiKeyValidationError.LENGTH, validateApiKeyDraft(ApiKeyKind.MDBLIST, subtitles))
        val youtube = "AIzaSyA1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q"
        assertEquals(39, youtube.length)
        assertNull(validateApiKeyDraft(ApiKeyKind.YOUTUBE, youtube))
        assertEquals(ApiKeyValidationError.LENGTH, validateApiKeyDraft(ApiKeyKind.YOUTUBE, tmdb))
        assertEquals(ApiKeyValidationError.INVALID_CHARS, validateApiKeyDraft(ApiKeyKind.YOUTUBE, "abcd!efgh"))
    }

    @Test
    fun nonTmdbKeys_acceptAlphanumericTokens_whileTmdbStaysHex() {
        val mdblistAlpha = "1nrzlqty6yq2w3aygqezmj9xs"
        assertEquals(25, mdblistAlpha.length)
        assertNull(validateApiKeyDraft(ApiKeyKind.MDBLIST, mdblistAlpha))
        val subtitlesAlpha = "Ab3d-Ef9_Gh12-Jk"
        assertEquals(16, subtitlesAlpha.length)
        assertNull(validateApiKeyDraft(ApiKeyKind.OPENSUBTITLES, subtitlesAlpha))
        // Whitespace / non-ASCII / punctuation stay invalid for non-TMDB keys.
        assertEquals(
            ApiKeyValidationError.INVALID_CHARS,
            validateApiKeyDraft(ApiKeyKind.MDBLIST, "abcd efgh"),
        )
        assertEquals(
            ApiKeyValidationError.INVALID_CHARS,
            validateApiKeyDraft(ApiKeyKind.OPENSUBTITLES, "abcd!efgh1234567"),
        )
        // TMDB still enforces the strict hex charset.
        assertEquals(
            ApiKeyValidationError.INVALID_CHARS,
            validateApiKeyDraft(ApiKeyKind.TMDB, mdblistAlpha),
        )
        assertFalse(apiKeyUsesHexCharset(ApiKeyKind.MDBLIST))
        assertFalse(apiKeyUsesHexCharset(ApiKeyKind.OPENSUBTITLES))
        assertFalse(apiKeyUsesHexCharset(ApiKeyKind.YOUTUBE))
        assertTrue(apiKeyUsesHexCharset(ApiKeyKind.TMDB))
    }

    @Test
    fun normalizeApiKeyInput_trimsSurroundingWhitespaceBeforeCap() {
        val tmdb = "a".repeat(32)
        assertEquals(tmdb, normalizeApiKeyInput(ApiKeyKind.TMDB, "  $tmdb  "))
        // Leading/trailing whitespace no longer eats the 8 extra slots and truncates the key.
        val spaced = "  " + "b".repeat(32) + "\n"
        assertEquals("b".repeat(32), normalizeApiKeyInput(ApiKeyKind.TMDB, spaced))
        // Interior whitespace is preserved for validation to reject.
        assertEquals("abcd efgh", normalizeApiKeyInput(ApiKeyKind.TMDB, "  abcd efgh  "))
        // Cap is applied after trimming: expected length + 8.
        assertEquals("a".repeat(40), normalizeApiKeyInput(ApiKeyKind.TMDB, "a".repeat(50)))
        assertEquals(24, normalizeApiKeyInput(ApiKeyKind.OPENSUBTITLES, "a".repeat(50)).length)
    }

    @Test
    fun dialogActions_appendClearOnlyWhenAKeyIsStored() {
        assertEquals(
            listOf(ApiKeyAction.CANCEL, ApiKeyAction.SAVE),
            apiKeyDialogActions(hasStoredKey = false),
        )
        assertEquals(
            listOf(ApiKeyAction.CANCEL, ApiKeyAction.SAVE, ApiKeyAction.CLEAR),
            apiKeyDialogActions(hasStoredKey = true),
        )
        assertEquals(ApiKeyAction.SAVE, apiKeyActionAt(hasStoredKey = false, col = 1))
        assertEquals(ApiKeyAction.CLEAR, apiKeyActionAt(hasStoredKey = true, col = 2))
        assertNull(apiKeyActionAt(hasStoredKey = false, col = 2))
        assertNull(apiKeyActionAt(hasStoredKey = true, col = 3))
    }

    @Test
    fun fieldHorizontalAction_movesToEyeOnlyAtTrailingEdge() {
        // Non-empty text, cursor at start: LEFT stays, RIGHT moves cursor.
        assertEquals(
            ApiKeyFieldHorizontal.STAY,
            apiKeyFieldHorizontalAction(ApiKeyFocusDirection.LEFT, 0, 0, textLength = 12),
        )
        assertEquals(
            ApiKeyFieldHorizontal.CURSOR,
            apiKeyFieldHorizontalAction(ApiKeyFocusDirection.RIGHT, 0, 0, textLength = 12),
        )
        // Cursor in the middle / end: cursor movement, RIGHT at end moves to eye.
        assertEquals(
            ApiKeyFieldHorizontal.CURSOR,
            apiKeyFieldHorizontalAction(ApiKeyFocusDirection.LEFT, 6, 6, textLength = 12),
        )
        assertEquals(
            ApiKeyFieldHorizontal.CURSOR,
            apiKeyFieldHorizontalAction(ApiKeyFocusDirection.RIGHT, 6, 6, textLength = 12),
        )
        assertEquals(
            ApiKeyFieldHorizontal.MOVE_TO_EYE,
            apiKeyFieldHorizontalAction(ApiKeyFocusDirection.RIGHT, 12, 12, textLength = 12),
        )
        // Empty text: RIGHT moves to the eye, LEFT stays in the field.
        assertEquals(
            ApiKeyFieldHorizontal.STAY,
            apiKeyFieldHorizontalAction(ApiKeyFocusDirection.LEFT, 0, 0, textLength = 0),
        )
        assertEquals(
            ApiKeyFieldHorizontal.MOVE_TO_EYE,
            apiKeyFieldHorizontalAction(ApiKeyFocusDirection.RIGHT, 0, 0, textLength = 0),
        )
        // A non-collapsed selection always stays inside the text field.
        assertEquals(
            ApiKeyFieldHorizontal.CURSOR,
            apiKeyFieldHorizontalAction(ApiKeyFocusDirection.LEFT, 2, 8, textLength = 12),
        )
        assertEquals(
            ApiKeyFieldHorizontal.CURSOR,
            apiKeyFieldHorizontalAction(ApiKeyFocusDirection.RIGHT, 2, 12, textLength = 12),
        )
        // UP/DOWN are not field-horizontal moves.
        assertEquals(
            ApiKeyFieldHorizontal.CURSOR,
            apiKeyFieldHorizontalAction(ApiKeyFocusDirection.UP, 0, 0, textLength = 12),
        )
    }

    @Test
    fun focusMovement_followsPrototypeGridRules() {
        // Row 0: input <-> eye; eye right never wraps.
        assertEquals(
            ApiKeyDialogFocus.EYE,
            moveApiKeyDialogFocus(
                ApiKeyDialogFocus.FIELD,
                ApiKeyFocusDirection.RIGHT,
                hasStoredKey = false,
                fieldHorizontalAction = ApiKeyFieldHorizontal.MOVE_TO_EYE,
            ),
        )
        assertEquals(
            ApiKeyDialogFocus.FIELD,
            moveApiKeyDialogFocus(
                ApiKeyDialogFocus.FIELD,
                ApiKeyFocusDirection.RIGHT,
                hasStoredKey = false,
                fieldHorizontalAction = ApiKeyFieldHorizontal.CURSOR,
            ),
        )
        assertEquals(
            ApiKeyDialogFocus.FIELD,
            moveApiKeyDialogFocus(ApiKeyDialogFocus.EYE, ApiKeyFocusDirection.LEFT, hasStoredKey = false),
        )
        assertEquals(
            ApiKeyDialogFocus.EYE,
            moveApiKeyDialogFocus(ApiKeyDialogFocus.EYE, ApiKeyFocusDirection.RIGHT, hasStoredKey = false),
        )
        // UP/DOWN keep the column when the target row has it.
        assertEquals(
            ApiKeyDialogFocus(1, 0),
            moveApiKeyDialogFocus(ApiKeyDialogFocus.FIELD, ApiKeyFocusDirection.DOWN, hasStoredKey = false),
        )
        assertEquals(
            ApiKeyDialogFocus(1, 1),
            moveApiKeyDialogFocus(ApiKeyDialogFocus.EYE, ApiKeyFocusDirection.DOWN, hasStoredKey = false),
        )
        assertEquals(
            ApiKeyDialogFocus(1, 1),
            moveApiKeyDialogFocus(ApiKeyDialogFocus.EYE, ApiKeyFocusDirection.DOWN, hasStoredKey = true),
        )
        assertEquals(
            ApiKeyDialogFocus.FIELD,
            moveApiKeyDialogFocus(ApiKeyDialogFocus(1, 0), ApiKeyFocusDirection.UP, hasStoredKey = true),
        )
        assertEquals(
            ApiKeyDialogFocus.EYE,
            moveApiKeyDialogFocus(ApiKeyDialogFocus(1, 2), ApiKeyFocusDirection.UP, hasStoredKey = true),
        )
        // Button row clamps left/right without wrapping; CLEAR exists only when stored.
        assertEquals(
            ApiKeyDialogFocus(1, 1),
            moveApiKeyDialogFocus(ApiKeyDialogFocus(1, 1), ApiKeyFocusDirection.RIGHT, hasStoredKey = false),
        )
        assertEquals(
            ApiKeyDialogFocus(1, 2),
            moveApiKeyDialogFocus(ApiKeyDialogFocus(1, 1), ApiKeyFocusDirection.RIGHT, hasStoredKey = true),
        )
        assertEquals(
            ApiKeyDialogFocus(1, 2),
            moveApiKeyDialogFocus(ApiKeyDialogFocus(1, 2), ApiKeyFocusDirection.RIGHT, hasStoredKey = true),
        )
        assertEquals(
            ApiKeyDialogFocus(1, 0),
            moveApiKeyDialogFocus(ApiKeyDialogFocus(1, 0), ApiKeyFocusDirection.LEFT, hasStoredKey = true),
        )
        // Clamps invalid coordinates instead of crashing.
        assertEquals(
            ApiKeyDialogFocus(1, 2),
            moveApiKeyDialogFocus(ApiKeyDialogFocus(1, 9), ApiKeyFocusDirection.DOWN, hasStoredKey = false)
                .let { moveApiKeyDialogFocus(it, ApiKeyFocusDirection.RIGHT, hasStoredKey = true) },
        )
    }
}
