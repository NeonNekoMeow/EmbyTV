package com.example.embytv

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import com.example.embytv.core.auth.AuthState
import com.example.embytv.core.auth.SessionManager
import com.example.embytv.core.auth.SessionRestoreState
import com.example.embytv.core.designsystem.theme.EmbyTvTheme
import com.example.embytv.core.designsystem.theme.LocalTvMotionEnabled
import com.example.embytv.core.settings.AppSettings
import com.example.embytv.core.settings.SettingsStore
import com.example.embytv.core.settings.UiThemeSetting
import com.example.embytv.feature.login.LoginRoute
import com.example.embytv.navigation.EmbyTvNavHost
import com.example.embytv.navigation.SessionRestoreCheckingScreen
import com.example.embytv.navigation.SessionRestoreErrorScreen
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var sessionManager: SessionManager

    @Inject
    lateinit var settingsStore: SettingsStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val settings by settingsStore.settings.collectAsStateWithLifecycle()
            val darkTheme = when (settings.theme) {
                UiThemeSetting.DARK -> true
                UiThemeSetting.LIGHT -> false
                UiThemeSetting.SYSTEM -> resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK !=
                    android.content.res.Configuration.UI_MODE_NIGHT_NO
            }
            CompositionLocalProvider(LocalTvMotionEnabled provides settings.motionEnabled) {
                EmbyTvTheme(darkTheme = darkTheme) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        colors = SurfaceDefaults.colors(
                            containerColor = MaterialTheme.colorScheme.background,
                            contentColor = MaterialTheme.colorScheme.onBackground,
                        ),
                    ) {
                        val restoreState by sessionManager.restoreState.collectAsStateWithLifecycle()
                        val authState by sessionManager.authState.collectAsStateWithLifecycle()
                        val loginEpoch by sessionManager.loginEpoch.collectAsStateWithLifecycle()

                        when (val restore = restoreState) {
                            SessionRestoreState.Checking -> SessionRestoreCheckingScreen()
                            is SessionRestoreState.Failed -> SessionRestoreErrorScreen(
                                error = restore.error,
                                onRetry = sessionManager::retrySessionVerification,
                            )
                            SessionRestoreState.Idle -> {
                                when (authState) {
                                    is AuthState.Authenticated -> EmbyTvNavHost()
                                    AuthState.Unauthenticated,
                                    AuthState.Authenticating,
                                    -> LoginRoute(loginEpoch = loginEpoch)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
