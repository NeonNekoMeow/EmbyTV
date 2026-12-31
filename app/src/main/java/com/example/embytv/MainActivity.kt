package com.example.embytv

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.example.embytv.core.auth.AuthState
import com.example.embytv.core.auth.SessionManager
import com.example.embytv.core.auth.SessionRestoreState
import com.example.embytv.core.common.MonotonicClock
import com.example.embytv.core.designsystem.theme.EmbyTvTheme
import com.example.embytv.core.designsystem.theme.LocalTvMotionEnabled
import com.example.embytv.core.settings.AppLocale
import com.example.embytv.core.settings.IdleSaverController
import com.example.embytv.core.settings.SettingsStore
import com.example.embytv.core.settings.UiThemeSetting
import com.example.embytv.feature.login.LoginRoute
import com.example.embytv.navigation.EmbyTvNavHost
import com.example.embytv.navigation.SessionRestoreCheckingScreen
import com.example.embytv.navigation.SessionRestoreErrorScreen
import dagger.hilt.android.AndroidEntryPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.delay

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var sessionManager: SessionManager

    @Inject
    lateinit var settingsStore: SettingsStore

    private val screenSaverVisible = mutableStateOf(false)
    private var consumeSaverKeyUp = false
    private lateinit var idleSaverController: IdleSaverController

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        idleSaverController = IdleSaverController(
            clock = MonotonicClock { System.nanoTime() / 1_000_000L },
            scope = lifecycleScope,
            onIdleChange = { idle -> screenSaverVisible.value = idle },
        )
        runCatching {
            idleSaverController.configure(settingsStore.settings.value.screenSaverMinutes)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val settings by settingsStore.settings.collectAsStateWithLifecycle()

            // Persisted language differs from the process-wide holder -> apply and recreate once.
            LaunchedEffect(settings.appLanguage) {
                if (settings.appLanguage != AppLocale.currentLanguage) {
                    AppLocale.apply(application, settings.appLanguage)
                    recreate()
                }
            }
            LaunchedEffect(settings.screenSaverMinutes) {
                idleSaverController.configure(settings.screenSaverMinutes)
            }

            val darkTheme = when (settings.theme) {
                UiThemeSetting.DARK -> true
                UiThemeSetting.LIGHT -> false
                UiThemeSetting.SYSTEM -> resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK !=
                    android.content.res.Configuration.UI_MODE_NIGHT_NO
            }
            CompositionLocalProvider(LocalTvMotionEnabled provides settings.motionEnabled) {
                EmbyTvTheme(darkTheme = darkTheme) {
                    Box(modifier = Modifier.fillMaxSize()) {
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
                        if (screenSaverVisible.value) {
                            ScreenSaverOverlay()
                        }
                    }
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP && consumeSaverKeyUp) {
            consumeSaverKeyUp = false
            return true
        }
        if (::idleSaverController.isInitialized) {
            val wasVisible = screenSaverVisible.value
            idleSaverController.notifyInteraction()
            // While the saver is showing, any key only wakes the UI; consume the whole press.
            if (wasVisible) {
                consumeSaverKeyUp = event.action == KeyEvent.ACTION_DOWN
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        if (::idleSaverController.isInitialized) idleSaverController.onStart()
    }

    override fun onStop() {
        if (::idleSaverController.isInitialized) idleSaverController.onStop()
        super.onStop()
    }
}

/** Pure-black local-only screen saver: centered HH:mm clock refreshed each minute. */
@Composable
private fun ScreenSaverOverlay() {
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            val remainingInMinute = 60_000L - (System.currentTimeMillis() % 60_000L)
            delay(remainingInMinute)
            nowMillis = System.currentTimeMillis()
        }
    }
    val clockText = remember(nowMillis) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis))
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = clockText,
            color = androidx.compose.ui.graphics.Color.White,
            fontSize = 96.sp,
            fontWeight = FontWeight.Light,
        )
    }
}
