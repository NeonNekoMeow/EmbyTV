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
import com.neko.tv.core.settings.AppLocale
import dagger.hilt.android.AndroidEntryPoint

/**
 * Independent full-screen playback Activity.
 *
 * Receives only itemId and optional mediaSourceId via extras; serverUrl/token are resolved from
 * the persisted session by SessionStore and injected by the network interceptors.
 */
@AndroidEntryPoint
class PlayerActivity : ComponentActivity() {

    private val viewModel: PlayerViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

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
        val state = viewModel.uiState.value
        if (!state.controlsVisible && !state.hasBlockingOverlay) {
            // Any remote key wakes the control layer; the key then keeps its normal semantics
            // (play/pause toggles directly, OK only wakes, other keys dispatch normally).
            viewModel.wakeControls()
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER) return true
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
    }
}
