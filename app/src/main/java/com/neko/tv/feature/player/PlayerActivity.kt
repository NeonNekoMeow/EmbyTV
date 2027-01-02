package com.neko.tv.feature.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import com.neko.tv.core.designsystem.theme.EmbyTvTheme
import com.neko.tv.core.logging.DiagnosticLog
import dagger.hilt.android.AndroidEntryPoint

/**
 * Independent full-screen playback Activity.
 *
 * Emby playback receives itemId and optional mediaSourceId via extras; serverUrl/token are
 * resolved from the persisted session by SessionStore and injected by the network interceptors.
 * A trailer receives a resolved trailerUrl and display title instead, playing through the same
 * screen without any Emby PlaybackInfo/progress reporting.
 */
@AndroidEntryPoint
class PlayerActivity : ComponentActivity() {

    private val viewModel: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            EmbyTvTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    colors = SurfaceDefaults.colors(
                        containerColor = MaterialTheme.colorScheme.background,
                        contentColor = MaterialTheme.colorScheme.onBackground,
                    ),
                ) {
                    PlayerScreen(viewModel = viewModel, onBack = { finish() })
                }
            }
        }
        val trailerUrl = intent.getStringExtra(EXTRA_TRAILER_URL).orEmpty()
        if (trailerUrl.isNotBlank()) {
            DiagnosticLog.i("PlayerActivity", "onCreate trailer")
            viewModel.startTrailer(
                streamUrl = trailerUrl,
                title = intent.getStringExtra(EXTRA_TRAILER_TITLE).orEmpty(),
            )
            return
        }
        val itemId = intent.getStringExtra(EXTRA_ITEM_ID).orEmpty()
        if (itemId.isBlank()) {
            DiagnosticLog.w("PlayerActivity", "Missing itemId extra; finishing")
            finish()
            return
        }
        DiagnosticLog.i("PlayerActivity", "onCreate item=${itemId.take(64)}")
        viewModel.start(itemId, intent.getStringExtra(EXTRA_MEDIA_SOURCE_ID))
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        viewModel.noteUserInteraction()
        val state = viewModel.uiState.value
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            // BACK with a hidden HUD exits playback (BackHandler only sees the key when no
            // panel/prompt/info overlay claims it).
            return super.onKeyDown(keyCode, event)
        }
        if (!state.controlsVisible && !state.hasBlockingOverlay && state.error == null) {
            // Any remote key wakes the control layer. Direction keys / OK only wake and focus the
            // progress bar (they must not also seek or toggle playback); media play/pause keeps
            // its direct toggle semantics.
            val wakeKey = keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
                keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
            viewModel.wakeControls()
            if (wakeKey) return true
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            viewModel.togglePlayPause()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onStart() {
        super.onStart()
        viewModel.onStart()
    }

    override fun onStop() {
        DiagnosticLog.d("PlayerActivity", "onStop")
        viewModel.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        DiagnosticLog.d("PlayerActivity", "onDestroy")
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!isChangingConfigurations) {
            viewModel.stopAndRelease()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ITEM_ID: String = "itemId"
        const val EXTRA_MEDIA_SOURCE_ID: String = "mediaSourceId"
        const val EXTRA_TRAILER_URL: String = "trailerUrl"
        const val EXTRA_TRAILER_TITLE: String = "trailerTitle"

        fun newIntent(
            context: Context,
            itemId: String,
            mediaSourceId: String? = null,
        ): Intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(EXTRA_ITEM_ID, itemId)
            if (!mediaSourceId.isNullOrBlank()) {
                putExtra(EXTRA_MEDIA_SOURCE_ID, mediaSourceId)
            }
        }

        fun newTrailerIntent(
            context: Context,
            streamUrl: String,
            title: String,
        ): Intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(EXTRA_TRAILER_URL, streamUrl)
            if (title.isNotBlank()) {
                putExtra(EXTRA_TRAILER_TITLE, title)
            }
        }
    }
}
