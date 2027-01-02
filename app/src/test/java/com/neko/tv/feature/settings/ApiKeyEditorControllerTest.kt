package com.neko.tv.feature.settings

import com.neko.tv.core.mdblist.MdblistApiKeyProvider
import com.neko.tv.core.mdblist.MdblistDataSource
import com.neko.tv.core.subtitles.SubtitleApiKeyProvider
import com.neko.tv.core.tmdb.TmdbApiKeyProvider
import com.neko.tv.core.tmdb.TmdbDataSource
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiKeyEditorControllerTest {

    private class FakeKeyProvider(var stored: String = "") :
        TmdbApiKeyProvider, MdblistApiKeyProvider, SubtitleApiKeyProvider {
        var gate: CompletableDeferred<Unit>? = null
        var reads = 0

        override suspend fun apiKey(): String {
            reads += 1
            gate?.await()
            return stored
        }

        override suspend fun setApiKey(value: String) {
            stored = value
        }
    }

    private class FailingSaveKeyProvider :
        TmdbApiKeyProvider, MdblistApiKeyProvider, SubtitleApiKeyProvider {
        override suspend fun apiKey(): String = ""

        override suspend fun setApiKey(value: String) {
            throw IOException("disk full")
        }
    }

    private class FakeTmdbSource : TmdbDataSource {
        var invalidations = 0

        override suspend fun invalidateCache() {
            invalidations += 1
        }
    }

    private class FakeMdblistSource : MdblistDataSource {
        var invalidations = 0

        override suspend fun invalidateCache() {
            invalidations += 1
        }
    }

    private fun controller(
        scope: CoroutineScope,
        host: SettingsControllerHost,
        tmdbKeys: FakeKeyProvider = FakeKeyProvider(),
        mdblistKeys: FakeKeyProvider = FakeKeyProvider(),
        subtitleKeys: FakeKeyProvider = FakeKeyProvider(),
        tmdbSource: FakeTmdbSource = FakeTmdbSource(),
        mdblistSource: FakeMdblistSource = FakeMdblistSource(),
    ): ApiKeyEditorController = ApiKeyEditorController(
        scope = scope,
        tmdbKeyProvider = tmdbKeys,
        mdblistKeyProvider = mdblistKeys,
        subtitleKeyProvider = subtitleKeys,
        tmdbDataSource = tmdbSource,
        mdblistDataSource = mdblistSource,
        textProvider = SettingsTextProvider.DEFAULT,
        state = host.state,
        updateState = host.updateState,
        newToast = host.newToast,
    )

    @Test
    fun refreshStatus_andOpen_prefillMaskedStoredValuesWithoutCacheInvalidation() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val tmdbKeys = FakeKeyProvider("")
        val mdblistKeys = FakeKeyProvider("1nrzlqty6yq2w3aygqezmj9xs")
        val subtitleKeys = FakeKeyProvider("   ")
        val tmdbSource = FakeTmdbSource()
        val mdblistSource = FakeMdblistSource()
        val controller = controller(
            scope, host, tmdbKeys, mdblistKeys, subtitleKeys, tmdbSource, mdblistSource,
        )
        try {
            controller.refreshStatus()
            assertFalse(host.current.tmdbKeyConfigured)
            assertTrue(host.current.mdblistKeyConfigured)
            assertFalse(host.current.subtitleKeyConfigured)

            controller.openEditor(ApiKeyKind.TMDB)
            assertEquals(SettingsDialog.ApiKeyEditor(ApiKeyKind.TMDB), host.current.dialog)
            val emptyEditor = host.current.apiKeyEditor!!
            assertEquals("", emptyEditor.value)
            assertFalse(emptyEditor.visible)
            assertFalse(emptyEditor.hasStoredKey)
            assertNull(emptyEditor.error)

            // A second open while a dialog is already active is ignored.
            controller.openEditor(ApiKeyKind.MDBLIST)
            assertEquals(SettingsDialog.ApiKeyEditor(ApiKeyKind.TMDB), host.current.dialog)
            controller.dismiss()
            assertNull(host.current.dialog)
            assertNull(host.current.apiKeyEditor)

            controller.openEditor(ApiKeyKind.MDBLIST)
            val storedEditor = host.current.apiKeyEditor!!
            assertEquals("1nrzlqty6yq2w3aygqezmj9xs", storedEditor.value)
            assertFalse(storedEditor.visible)
            assertTrue(storedEditor.hasStoredKey)

            controller.dismiss()
            controller.openEditor(ApiKeyKind.OPENSUBTITLES)
            assertEquals(SettingsDialog.ApiKeyEditor(ApiKeyKind.OPENSUBTITLES), host.current.dialog)
            assertFalse(host.current.apiKeyEditor!!.hasStoredKey)

            // Opening/cancelling the editor never touches TMDB/MDBList caches or any network.
            assertEquals(0, tmdbSource.invalidations)
            assertEquals(0, mdblistSource.invalidations)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun validation_isStrictInOrder_andKeepsDialogOpenWithoutSaving() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val tmdbKeys = FakeKeyProvider()
        val tmdbSource = FakeTmdbSource()
        val controller = controller(scope, host, tmdbKeys, tmdbSource = tmdbSource)
        try {
            controller.openEditor(ApiKeyKind.TMDB)

            controller.save()
            assertEquals(ApiKeyValidationError.EMPTY, host.current.apiKeyEditor!!.error)
            assertTrue(tmdbKeys.stored.isEmpty())
            assertEquals(SettingsDialog.ApiKeyEditor(ApiKeyKind.TMDB), host.current.dialog)

            // Typing clears the old error and caps the draft at expected length + 8 slots.
            controller.updateDraft("x".repeat(100))
            val typed = host.current.apiKeyEditor!!
            assertEquals(40, typed.value.length)
            assertNull(typed.error)
            controller.save()
            assertEquals(ApiKeyValidationError.INVALID_CHARS, host.current.apiKeyEditor!!.error)

            controller.updateDraft("a".repeat(12))
            assertNull(host.current.apiKeyEditor!!.error)
            controller.save()
            assertEquals(ApiKeyValidationError.LENGTH, host.current.apiKeyEditor!!.error)

            assertTrue(tmdbKeys.stored.isEmpty())
            assertEquals(0, tmdbSource.invalidations)
            assertEquals(SettingsDialog.ApiKeyEditor(ApiKeyKind.TMDB), host.current.dialog)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun save_andClear_trimPersistInvalidateMatchingCacheOnly_andToastWithoutKey() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val tmdbKeys = FakeKeyProvider()
        val mdblistKeys = FakeKeyProvider()
        val subtitleKeys = FakeKeyProvider()
        val tmdbSource = FakeTmdbSource()
        val mdblistSource = FakeMdblistSource()
        val controller = controller(
            scope, host, tmdbKeys, mdblistKeys, subtitleKeys, tmdbSource, mdblistSource,
        )
        try {
            val validTmdb = "0123456789abcdef0123456789abcdef"
            controller.openEditor(ApiKeyKind.TMDB)
            controller.updateDraft("  $validTmdb  ")
            controller.toggleVisibility()
            assertTrue(host.current.apiKeyEditor!!.visible)
            controller.save()

            assertEquals(validTmdb, tmdbKeys.stored)
            assertEquals(1, tmdbSource.invalidations)
            assertEquals(0, mdblistSource.invalidations)
            assertNull(host.current.dialog)
            assertNull(host.current.apiKeyEditor)
            assertTrue(host.current.tmdbKeyConfigured)
            val savedToast = host.current.toast!!
            assertEquals("Saved", savedToast.text)
            assertFalse(savedToast.text.contains(validTmdb))

            val validMdblist = "1nrzlqty6yq2w3aygqezmj9xs"
            controller.openEditor(ApiKeyKind.MDBLIST)
            controller.updateDraft(validMdblist)
            controller.save()
            assertEquals(validMdblist, mdblistKeys.stored)
            assertEquals(1, tmdbSource.invalidations)
            assertEquals(1, mdblistSource.invalidations)
            assertTrue(host.current.mdblistKeyConfigured)

            val alphaSubtitleKey = "Ab3d-Ef9_Gh12-Jk"
            controller.openEditor(ApiKeyKind.OPENSUBTITLES)
            controller.updateDraft("  $alphaSubtitleKey  ")
            controller.save()
            assertEquals(alphaSubtitleKey, subtitleKeys.stored)
            assertEquals(1, tmdbSource.invalidations)
            assertEquals(1, mdblistSource.invalidations)
            assertTrue(host.current.subtitleKeyConfigured)

            val toastBeforeClear = host.current.toast!!
            controller.openEditor(ApiKeyKind.MDBLIST)
            assertTrue(host.current.apiKeyEditor!!.hasStoredKey)
            controller.clearStored()
            assertEquals("", mdblistKeys.stored)
            assertEquals(validTmdb, tmdbKeys.stored)
            assertEquals(1, tmdbSource.invalidations)
            assertEquals(2, mdblistSource.invalidations)
            assertNull(host.current.dialog)
            assertNull(host.current.apiKeyEditor)
            assertTrue(host.current.tmdbKeyConfigured)
            assertFalse(host.current.mdblistKeyConfigured)
            val clearToast = host.current.toast!!
            assertTrue(clearToast.text.contains("MDBList"))
            assertTrue(clearToast.id > toastBeforeClear.id)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun save_persistenceFailure_closesDialogWithoutToastOrInvalidation() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val tmdbSource = FakeTmdbSource()
        val failing = FailingSaveKeyProvider()
        val controller = ApiKeyEditorController(
            scope = scope,
            tmdbKeyProvider = failing,
            mdblistKeyProvider = failing,
            subtitleKeyProvider = failing,
            tmdbDataSource = tmdbSource,
            mdblistDataSource = FakeMdblistSource(),
            textProvider = SettingsTextProvider.DEFAULT,
            state = host.state,
            updateState = host.updateState,
            newToast = host.newToast,
        )
        try {
            controller.openEditor(ApiKeyKind.TMDB)
            controller.updateDraft("0123456789abcdef0123456789abcdef")
            controller.save()
            assertNull(host.current.dialog)
            assertNull(host.current.apiKeyEditor)
            assertNull(host.current.toast)
            assertEquals(0, tmdbSource.invalidations)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun openEditor_inFlightGuardBlocksConcurrentOpen() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val gate = CompletableDeferred<Unit>()
        val tmdbKeys = FakeKeyProvider("tmdb-stored").apply { this.gate = gate }
        val mdblistKeys = FakeKeyProvider("mdb-stored")
        val controller = controller(scope, host, tmdbKeys, mdblistKeys)
        try {
            controller.openEditor(ApiKeyKind.TMDB)
            assertEquals(1, tmdbKeys.reads)
            assertNull(host.current.dialog)

            controller.openEditor(ApiKeyKind.MDBLIST)
            assertEquals(0, mdblistKeys.reads)
            assertNull(host.current.dialog)

            gate.complete(Unit)
            assertEquals(SettingsDialog.ApiKeyEditor(ApiKeyKind.TMDB), host.current.dialog)
            assertEquals("tmdb-stored", host.current.apiKeyEditor!!.value)

            // The guard is released after completion so a later open works.
            controller.dismiss()
            controller.openEditor(ApiKeyKind.MDBLIST)
            assertEquals(1, mdblistKeys.reads)
            assertEquals(SettingsDialog.ApiKeyEditor(ApiKeyKind.MDBLIST), host.current.dialog)
        } finally {
            scope.cancel()
        }
    }
}
