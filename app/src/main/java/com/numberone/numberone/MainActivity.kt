package com.numberone.numberone

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.numberone.numberone.core.localization.AppLanguage
import com.numberone.numberone.core.localization.AppStrings
import com.numberone.numberone.core.theme.NumberOneTheme
import com.numberone.numberone.core.util.PendingDial
import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider
import com.numberone.numberone.di.AppContainer
import io.github.jan.supabase.auth.handleDeeplinks
import com.numberone.numberone.notifications.AppAlertMonitor
import com.numberone.numberone.notifications.SmsNotifications
import com.numberone.numberone.presentation.navigation.AppNavGraph
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** App appearance chosen in Settings. [key] is the value stored in preferences. */
enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromKey(key: String?): ThemeMode = values().firstOrNull { it.key == key } ?: SYSTEM
    }
}

/**
 * Process-wide observable theme choice. Settings writes it on tap, so the whole app recomposes
 * instantly without waiting for the preferences write/read round-trip; the stored value is
 * still persisted and seeds this state on the next launch.
 */
object ThemeModeState {
    /** Null until the user picks a mode in this session or the stored value is loaded. */
    var current by mutableStateOf<ThemeMode?>(null)
}

/**
 * Runtime permissions and special system settings (notifications, microphone, contacts, battery,
 * full-screen calls, call redirection) are requested from the one-tap setup wizard on the home
 * screen, not on every launch.
 */
class MainActivity : FragmentActivity() {

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        SupabaseClientProvider.client.handleDeeplinks(intent)
        handleDialIntent(intent)
    }

    private fun handleDialIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "tel") PendingDial.offer(uri.schemeSpecificPart.orEmpty())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Only on a fresh launch: a recreated activity would otherwise re-dial the same number.
        if (savedInstanceState == null) SupabaseClientProvider.client.handleDeeplinks(intent)
        handleDialIntent(intent)
        SmsNotifications.ensureChannel(this)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    AppAlertMonitor.checkAndNotify(this@MainActivity)
                    delay(60_000L)
                }
            }
        }

        setContent {
            val language by AppContainer.appPreferences.appLanguage.collectAsState(initial = AppLanguage.ARABIC)

            // Stored theme (null until read). Sync it into the shared state whenever it changes.
            val storedTheme by AppContainer.appPreferences.appTheme.collectAsState(initial = null)
            LaunchedEffect(storedTheme) {
                storedTheme?.let { ThemeModeState.current = ThemeMode.fromKey(it) }
            }
            val themeMode = ThemeModeState.current ?: ThemeMode.fromKey(storedTheme)
            val systemDark = isSystemInDarkTheme()
            val dark = when (themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> systemDark
            }

            // Keep status/navigation bar icons readable when the theme flips.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark }
                )
                onDispose { }
            }

            SideEffect { AppStrings.language = language }
            LaunchedEffect(Unit) { AppAlertMonitor.checkAndNotify(this@MainActivity) }
            val introSeen by AppContainer.appPreferences.introSeen.collectAsState(initial = null)
            val introScope = androidx.compose.runtime.rememberCoroutineScope()
            NumberOneTheme(darkTheme = dark, isArabic = language.isArabic) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    // Null until the stored flag is read: show nothing rather than flash the wrong screen.
                    when (introSeen) {
                        null -> Unit
                        true -> AppNavGraph()
                        false -> LaunchedEffect(Unit) { AppContainer.appPreferences.markIntroSeen() }
                    }
                    com.numberone.numberone.core.util.InAppUpdateDialog()
                }
            }
        }
    }

    private companion object {
        val LIGHT_SCRIM = Color.argb(0xE6, 0xFF, 0xFF, 0xFF)
        val DARK_SCRIM = Color.argb(0x80, 0x1B, 0x1B, 0x1B)
    }
}
