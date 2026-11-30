package org.erbeenjoyers.drinkwater

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import org.erbeenjoyers.drinkwater.ui.AuthScreen

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    /** An invite link the app was opened with (App Links, see AndroidManifest.xml), until App has taken it. */
    private var invite by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = createSecureSettings(applicationContext)
        val push = AndroidPush(applicationContext)
        val reminders = AndroidReminders(applicationContext)
        if (push.isConfigured || ReminderStore(settings).load().enabled) askForNotificationPermission()
        // Not again when Android recreates the activity, e.g. after rotation: that intent was handled already.
        if (savedInstanceState == null) invite = inviteIn(intent)

        setContent {
            App(
                settings,
                ServerConfig.forBuild(BuildConfig.DEBUG, BuildConfig.DEV_SERVER_URL, BuildConfig.RELEASE_SERVER_URL),
                push,
                reminders,
                onRemindersEnabled = ::askForNotificationPermission,
                appVersion = BuildConfig.VERSION_NAME,
                shareLink = ::shareLink,
                invite = invite,
                onInviteTaken = { invite = null },
                onDarkTheme = ::useSystemBarsFor,
            )
        }
    }

    /** Whatever was logged in the app shows on the home screen widget when the user goes back there. */
    override fun onStop() {
        super.onStop()
        lifecycleScope.launch { DrinkWidget().updateAll(applicationContext) }
    }

    /** An invite link opened while the app is running; the manifest's singleTask brings it here. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        inviteIn(intent)?.let { invite = it }
    }

    private fun inviteIn(intent: Intent?): String? {
        val link = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return null
        return inviteCodeFromLink(link.path.orEmpty(), link.fragment)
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
