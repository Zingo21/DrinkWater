package org.erbeenjoyers.drinkwater

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import org.erbeenjoyers.drinkwater.ui.AuthScreen

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = createSecureSettings(applicationContext)
        val push = AndroidPush(applicationContext)
        val reminders = AndroidReminders(applicationContext)
        if (push.isConfigured || ReminderStore(settings).load().enabled) askForNotificationPermission()

        setContent {
            App(
                settings,
                ServerConfig.forBuild(BuildConfig.DEBUG, BuildConfig.DEV_SERVER_URL, BuildConfig.RELEASE_SERVER_URL),
                push,
                reminders,
                onRemindersEnabled = ::askForNotificationPermission,
                appVersion = BuildConfig.VERSION_NAME,
                shareLink = ::shareLink,
                onDarkTheme = ::useSystemBarsFor,
            )
        }
    }

    /**
     * The app draws behind the status and navigation bars, in its own background colour, so their icons must be
     * dark on the light theme and light on the dark one. That follows the theme picked in the app, not the phone's.
     */
    private fun useSystemBarsFor(dark: Boolean) {
        val style = if (dark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    /** Android's share sheet, for invite links: messaging apps, e-mail, copying. */
    private fun shareLink(link: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
        startActivity(Intent.createChooser(send, null))
    }

    /** From Android 13 notifications stay hidden until the user allows them. The system stops asking after two refusals. */
    private fun askForNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(permission)
        }
    }
}

@Preview(showBackground = true)
@Composable
fun AuthScreenPreview() {
    MaterialTheme {
        AuthScreen(AuthState(), onLogin = { _, _ -> }, onRegister = { _, _ -> }, onInputChanged = {})
    }
}
