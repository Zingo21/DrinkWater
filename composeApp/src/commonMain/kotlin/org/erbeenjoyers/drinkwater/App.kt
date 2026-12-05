package org.erbeenjoyers.drinkwater

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.SnackbarDuration
import androidx.compose.material.SnackbarResult
import androidx.compose.material.Surface
import androidx.compose.material.rememberScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.collectLatest
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import org.erbeenjoyers.drinkwater.client.DrinkWaterApi
import org.erbeenjoyers.drinkwater.ui.AuthScreen
import org.erbeenjoyers.drinkwater.ui.MainScreen
import org.erbeenjoyers.drinkwater.ui.ServerChoice

/**
 * @param settings secure storage for the login session, see [SessionStore].
 * @param server which DrinkWater server to talk to, see [ServerConfig.forBuild].
 * @param push where this device's push token comes from, or null where push isn't set up.
 * @param reminders shows the user's own drink reminders, or null where they aren't supported.
 * @param onRemindersEnabled called when the user turns reminders on, e.g. to ask for permission to notify.
 * @param notificationPrompt asks the user to allow notifications where the platform needs that from inside the app.
 * @param platform which app this is, sent along with feedback.
 * @param appVersion this app's version, shown next to the server's (see [versionText]); null in the web app, which is
 *   the server's own.
 * @param invite an invite code the app was opened with (see [inviteLink]), accepted once someone is logged in.
 * @param onInviteTaken called once [invite] has been handed over, so that it is handed over only once.
 * @param shareLink hands a link to the platform's share sheet, or null where there is none (then the link is copied).
 * @param saveFile lets the user save a file the app made, such as the exported history, or null where it can't.
 * @param onDarkTheme told whether the app is dark whenever that changes, for system bars drawn over the app's
 *   background, whose icons must contrast with it.
 * @param safeArea screen edges to keep clear on top of what Compose reports itself: the web app's, which Compose
 *   doesn't know about in a browser (an iPhone's home indicator, see main.kt).
 */
@Composable
fun App(
    settings: Settings,
    server: ServerConfig,
    push: PushRegistration? = null,
    reminders: ReminderScheduler? = null,
    onRemindersEnabled: () -> Unit = {},
    notificationPrompt: NotificationPrompt? = null,
    platform: DevicePlatform? = null,
    appVersion: String? = null,
    invite: String? = null,
    onInviteTaken: () -> Unit = {},
    shareLink: ((String) -> Unit)? = null,
    saveFile: ((fileName: String, mimeType: String, content: String) -> Unit)? = null,
    onDarkTheme: (dark: Boolean) -> Unit = {},
    safeArea: WindowInsets = WindowInsets(0),
) {
    val themes = remember(settings) { ThemeStore(settings) }
    var theme by remember { mutableStateOf(themes.load()) }
    val customAmounts = remember(settings) { CustomAmountStore(settings) }
    var customAmountMl by remember { mutableStateOf(customAmounts.load()) }
    DrinkWaterTheme(theme) {
        val dark = !MaterialTheme.colors.isLight
        LaunchedEffect(dark) { onDarkTheme(dark) }
        val serverUrls = remember(settings) { ServerUrlStore(settings) }
        var serverUrl by remember { mutableStateOf(server.chosenUrl(serverUrls)) }
        // Keyed on the server so that picking another one starts over with a fresh client.
        val viewModel = viewModel(key = serverUrl) {
            AppViewModel(
                DrinkWaterApi(serverUrl, language = appLanguage()).apply { deviceId = DeviceIdStore(settings).id() },
                SessionStore(settings),
                ReminderStore(settings),
                PendingDrinkStore(settings),
                push,
                reminders,
                platform,
                appVersion,
            )
        }
        LaunchedEffect(viewModel, invite) {
            if (invite != null) {
                viewModel.openInvite(invite)
                onInviteTaken()
            }
        }
        val scaffoldState = rememberScaffoldState()
        val version = versionText(appVersion, viewModel.serverVersion)

        LaunchedEffect(viewModel) {
            viewModel.messages.collectLatest { message ->
                // Longer with a button, so there is time to press it.
                val duration = if (message.action != null || message.long) SnackbarDuration.Long else SnackbarDuration.Short
                val result = scaffoldState.snackbarHostState.showSnackbar(message.text, message.actionLabel, duration)
                if (result == SnackbarResult.ActionPerformed) message.action?.invoke()
            }
        }

        // A Surface rather than a background: it also gives the login screen's text the theme's colour, which in the
        // dark theme is light instead of Material's default black.
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colors.background) {
            val insets = WindowInsets.safeDrawing.union(safeArea)
            // The bottom edge is left to the screens, so the bottom navigation's background can reach under it.
            val bottom = insets.only(WindowInsetsSides.Bottom)
            Box(Modifier.fillMaxSize().windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
                val user = viewModel.user
                if (user == null) {
                    Box(Modifier.windowInsetsPadding(bottom)) {
                        AuthScreen(
                            state = viewModel.auth,
                            onLogin = viewModel::login,
                            onRegister = viewModel::register,
                            onInputChanged = viewModel::clearAuthError,
                            server = if (server.editable) {
                                ServerChoice(
                                    current = serverUrl,
                                    default = server.url,
                                    httpsOnly = server.httpsOnly,
                                    onChange = { url ->
                                        if (url == server.url) serverUrls.clear() else serverUrls.save(url)
                                        serverUrl = url
                                    },
                                )
                            } else {
                                null
                            },
                            version = version,
                        )
                    }
                } else {
                    MainScreen(
                        user,
                        viewModel,
                        scaffoldState,
                        onRemindersEnabled,
                        notificationPrompt,
                        version,
                        bottomInsets = bottom,
                        inviteLink = { code -> inviteLink(serverUrl, code) },
                        shareLink = shareLink,
                        saveFile = saveFile,
                        theme = theme,
                        onThemeChange = { choice ->
                            themes.save(choice)
                            theme = choice
                        },
                        customAmountMl = customAmountMl,
                        onCustomAmountChange = { amount ->
                            customAmounts.save(amount)
                            customAmountMl = amount
                        },
                    )
                }
            }
        }
    }
}
