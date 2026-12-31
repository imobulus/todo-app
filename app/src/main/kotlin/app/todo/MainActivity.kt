package app.todo

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import java.time.LocalDateTime

sealed interface Screen {
    val back: Screen get() = Current

    data object Current : Screen
    data object All : Screen
    data object History : Screen {
        override val back = All
    }
    data class Settings(override val back: Screen) : Screen
    data class EditThread(val thread: TaskThread, val task: Task?, override val back: Screen) : Screen
    data class EditBlock(val block: Block, override val back: Screen) : Screen
}

private const val SETTINGS_ON_ALL = "settingsOnAll"

class MainActivity : ComponentActivity() {
    private var screen by mutableStateOf<Screen>(Screen.Current)
    private var loadedAt by mutableStateOf(LocalDateTime.now())
    private var notificationsOn by mutableStateOf(true)
    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh(this) }

    override fun attachBaseContext(base: Context) {
        loadSettings(base)
        super.attachBaseContext(base)
        ownConfiguration()?.let(::applyOverrideConfiguration)
    }

    /** Changing the language or theme there restarts the activity. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        (screen as? Screen.Settings)?.let { outState.putBoolean(SETTINGS_ON_ALL, it.back == Screen.All) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState?.containsKey(SETTINGS_ON_ALL) == true)
            screen = Screen.Settings(if (savedInstanceState.getBoolean(SETTINGS_ON_ALL)) Screen.All else Screen.Current)
        if (Build.VERSION.SDK_INT >= 33 && savedInstanceState == null) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                // Lives above the screens so that the menu button can morph while they switch.
                val onAll = screen == Screen.All || screen.back == Screen.All
                val cross by animateFloatAsState(if (onAll) 1f else 0f, tween(300))
                when (val s = screen) {
                    Screen.Current -> CurrentScreen({ cross }, loadedAt, notificationsOn, ::openNotificationSettings, ::reload) { screen = it }
                    Screen.All -> AllScreen({ cross }, ::reload) { screen = it }
                    Screen.History -> HistoryScreen { screen = s.back }
                    is Screen.Settings -> SettingsScreen { screen = s.back }
                    is Screen.EditThread -> EditThreadScreen(s.thread, s.task) { screen = s.back }
                    is Screen.EditBlock -> EditBlockScreen(s.block) { screen = s.back }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        loadedAt = LocalDateTime.now()
    }

    override fun onResume() {
        super.onResume()
        notificationsOn = NotificationManagerCompat.from(this).areNotificationsEnabled()
        refresh(this)
    }

    /** The notification was tapped: show the task list whatever was open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        screen = Screen.Current
        reload()
    }

    private fun reload() {
        loadedAt = LocalDateTime.now()
        refresh(this)
    }

    private fun openNotificationSettings() =
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
}
