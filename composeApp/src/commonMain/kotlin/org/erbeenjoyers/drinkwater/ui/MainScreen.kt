package org.erbeenjoyers.drinkwater.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.Badge
import androidx.compose.material.BadgedBox
import androidx.compose.material.BottomNavigation
import androidx.compose.material.BottomNavigationItem
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Scaffold
import androidx.compose.material.ScaffoldState
import androidx.compose.material.SnackbarHost
import androidx.compose.material.SnackbarHostState
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import drinkwater.composeapp.generated.resources.*
import kotlinx.coroutines.CancellationException
import org.erbeenjoyers.drinkwater.AccountDialog
import org.erbeenjoyers.drinkwater.AppViewModel
import org.erbeenjoyers.drinkwater.NotificationPrompt
import org.erbeenjoyers.drinkwater.ThemeChoice
import org.erbeenjoyers.drinkwater.api.UserDto
import org.erbeenjoyers.drinkwater.muted
import org.erbeenjoyers.drinkwater.shallow
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class Tab(val label: StringResource, val icon: ImageVector) {
    Drink(Res.string.tab_drink, DropIcon),
    Stats(Res.string.tab_stats, BarsIcon),
    Friends(Res.string.tab_friends, Icons.Filled.Person),
    Feed(Res.string.tab_feed, Icons.Filled.Notifications),
}

/**
 * Everything a logged-in [user] sees: the tabs and the bars around them.
 *
 * @param onRemindersEnabled called when the user turns their drink reminders on.
 * @param bottomInsets the screen's bottom edge, which the bottom navigation keeps its tabs above.
 */
@Composable
fun MainScreen(
    user: UserDto,
    viewModel: AppViewModel,
    scaffoldState: ScaffoldState,
    onRemindersEnabled: () -> Unit,
    notificationPrompt: NotificationPrompt? = null,
    version: String? = null,
    bottomInsets: WindowInsets = WindowInsets(0),
    inviteLink: (code: String) -> String = { it },
    shareLink: ((String) -> Unit)? = null,
    saveFile: ((fileName: String, mimeType: String, content: String) -> Unit)? = null,
    theme: ThemeChoice = ThemeChoice.System,
    onThemeChange: (ThemeChoice) -> Unit = {},
    customAmountMl: Int? = null,
    onCustomAmountChange: (Int) -> Unit = {},
) {
    var choosingTheme by remember { mutableStateOf(false) }
    if (choosingTheme) {
        AppearanceDialog(theme, onChoose = onThemeChange, onDismiss = { choosingTheme = false })
    }
    var tab by rememberSaveable { mutableStateOf(Tab.Drink) }
    var editingReminders by remember { mutableStateOf(false) }
    var promptState by remember { mutableStateOf(NotificationPrompt.State.HIDDEN) }
    LaunchedEffect(notificationPrompt) {
        // An effect that fails takes Compose down with it, a white page on the web; a banner isn't worth that.
        promptState = try {
            notificationPrompt?.state() ?: NotificationPrompt.State.HIDDEN
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            println("DrinkWater: could not decide on the notification banner\n${e.stackTraceToString()}")
            NotificationPrompt.State.HIDDEN
        }
    }

    // Live notifications only while the app is on screen.
    LifecycleStartEffect(viewModel) {
        viewModel.startListening()
        onStopOrDispose { viewModel.stopListening() }
    }

    Scaffold(
        scaffoldState = scaffoldState,
        backgroundColor = MaterialTheme.colors.background,
        // Shown by MessageHost instead, at the top.
        snackbarHost = {},
        topBar = {
            // The page's own colour rather than a coloured bar: the water on each screen is what should stand out.
            // With some room above it: the heading is big, and right under the status bar it looks squeezed against it.
            TopAppBar(
                modifier = Modifier.padding(top = 8.dp),
                title = { Text(stringResource(Res.string.greeting, user.username), style = MaterialTheme.typography.h4) },
                backgroundColor = MaterialTheme.colors.background,
                contentColor = MaterialTheme.colors.onBackground,
                elevation = 0.dp,
                actions = {
                    if (viewModel.canRemind) {
                        IconButton(onClick = { editingReminders = true }) {
                            Icon(Icons.Filled.Settings, contentDescription = stringResource(Res.string.reminders), tint = MaterialTheme.colors.muted)
                        }
                    }
                    Box {
                        var menuOpen by remember { mutableStateOf(false) }
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.AccountCircle, contentDescription = stringResource(Res.string.account), tint = MaterialTheme.colors.muted)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(onClick = {
                                menuOpen = false
                                viewModel.openAccountDialog(AccountDialog.ChangePassword)
                            }) { Text(stringResource(Res.string.change_password)) }
                            DropdownMenuItem(onClick = {
                                menuOpen = false
                                viewModel.openAccountDialog(AccountDialog.LogOutOthers)
                            }) { Text(stringResource(Res.string.log_out_other_devices)) }
                            DropdownMenuItem(onClick = {
                                menuOpen = false
                                viewModel.openAccountDialog(AccountDialog.DeleteAccount)
                            }) { Text(stringResource(Res.string.delete_account), color = MaterialTheme.colors.error) }
                            DropdownMenuItem(onClick = {
                                menuOpen = false
                                choosingTheme = true
                            }) { Text(stringResource(Res.string.appearance)) }
                            if (saveFile != null) {
                                DropdownMenuItem(enabled = !viewModel.exporting, onClick = {
                                    menuOpen = false
                                    viewModel.exportHistory { fileName, csv -> saveFile(fileName, "text/csv", csv) }
                                }) { Text(stringResource(Res.string.export_history)) }
                            }
                            DropdownMenuItem(onClick = {
                                menuOpen = false
                                viewModel.openAccountDialog(AccountDialog.Feedback)
                            }) { Text(stringResource(Res.string.send_feedback)) }
                            DropdownMenuItem(onClick = {
                                menuOpen = false
                                viewModel.logout()
                            }) { Text(stringResource(Res.string.log_out)) }
                            if (version != null) {
                                Divider()
                                // Only information, for knowing which version runs, e.g. when reporting a problem.
                                DropdownMenuItem(onClick = {}, enabled = false) {
                                    Text(version, style = MaterialTheme.typography.caption)
                                }
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            // Its background reaches the bottom of the screen, under a home indicator or gesture bar, its tabs above it.
            Column(Modifier.background(MaterialTheme.colors.surface)) {
                Divider(color = MaterialTheme.colors.shallow)
                BottomNavigation(Modifier.windowInsetsPadding(bottomInsets), backgroundColor = MaterialTheme.colors.surface, elevation = 0.dp) {
                    Tab.entries.forEach { item ->
                        val requests = if (item == Tab.Friends) viewModel.friends.incoming.size else 0
                        BottomNavigationItem(
                            selected = tab == item,
                            onClick = { tab = item },
                            selectedContentColor = MaterialTheme.colors.primary,
                            unselectedContentColor = MaterialTheme.colors.muted,
                            label = { Text(stringResource(item.label)) },
                            icon = {
                                BadgedBox(badge = { if (requests > 0) Badge { Text(requests.toString()) } }) {
                                    Icon(item.icon, contentDescription = null)
                                }
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.fillMaxSize()) {
                NotificationBanner(
                    state = promptState,
                    onTurnOn = {
                        promptState = NotificationPrompt.State.HIDDEN
                        notificationPrompt?.ask { granted -> if (granted) viewModel.enablePush() else viewModel.notificationsBlocked() }
                    },
                    onDismiss = {
                        promptState = NotificationPrompt.State.HIDDEN
                        notificationPrompt?.dismiss()
                    },
                )
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when (tab) {
                        Tab.Drink -> DrinkScreen(
                            state = viewModel.home,
                            stats = viewModel.stats.stats,
                            onLogDrink = viewModel::logDrink,
                            onRetry = viewModel::loadDrinks,
                            customAmountMl = customAmountMl,
                            onCustomAmountChange = onCustomAmountChange,
                        )

                        Tab.Stats -> StatsScreen(
                            state = viewModel.stats,
                            onSetGoal = viewModel::setDailyGoal,
                            onDeleteDrink = viewModel::deleteDrink,
                            onRetry = viewModel::refreshStats,
                            onRangeChange = viewModel::showHistory,
                        )

                        Tab.Friends -> FriendsScreen(
                            state = viewModel.friends,
                            userId = user.id,
                            onAddFriend = viewModel::addFriend,
                            onAccept = viewModel::acceptRequest,
                            onDeleteRequest = viewModel::deleteRequest,
                            onRemoveFriend = viewModel::removeFriend,
                            onNudge = viewModel::nudge,
                            onRetry = viewModel::refreshFriends,
                            invite = viewModel.invite,
                            inviteLink = inviteLink,
                            onLoadInvite = viewModel::loadInvite,
                            onResetInvite = viewModel::resetInvite,
                            shareLink = shareLink,
                        )

                        Tab.Feed -> FeedScreen(viewModel.feed, onCheers = viewModel::cheers)
                    }
                }
            }
            // Over the screen, under the greeting: at the bottom it covered the drink screen's button.
            MessageHost(scaffoldState.snackbarHostState, Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }

    when (viewModel.account.dialog) {
        AccountDialog.ChangePassword -> ChangePasswordDialog(
            state = viewModel.account,
            onChange = viewModel::changePassword,
            onDismiss = viewModel::closeAccountDialog,
        )
        AccountDialog.LogOutOthers -> LogOutOthersDialog(
            state = viewModel.account,
            onLogOut = viewModel::logOutOtherDevices,
            onDismiss = viewModel::closeAccountDialog,
        )
        AccountDialog.DeleteAccount -> DeleteAccountDialog(
            state = viewModel.account,
            onDelete = viewModel::deleteAccount,
            onDismiss = viewModel::closeAccountDialog,
        )
        AccountDialog.Feedback -> FeedbackDialog(
            state = viewModel.account,
            onSend = viewModel::sendFeedback,
            onDismiss = viewModel::closeAccountDialog,
        )
        null -> Unit
    }

    if (editingReminders) {
        RemindersDialog(
            current = viewModel.reminderSettings,
            // Only where the server can push this device anything.
            notifications = viewModel.notificationChoices.takeIf { viewModel.canPush },
            onSave = { settings, choices ->
                viewModel.changeReminderSettings(settings, choices)
                if (settings.enabled) {
                    onRemindersEnabled()
                    // Browsers: the reminders are pushes, so they need the permission the banner asks for. Asking
                    // again once it is granted just answers yes, and this is still the click browsers require.
                    notificationPrompt?.ask { granted ->
                        if (granted) viewModel.enablePush() else viewModel.notificationsDenied()
                    }
                    promptState = NotificationPrompt.State.HIDDEN
                }
                editingReminders = false
            },
            onDismiss = { editingReminders = false },
        )
    }
}

/**
 * The app's messages ("Logged: 250 ml water", with Undo), at the top of the screen under the greeting, where they cover
 * none of its buttons, on the screen's own sheet colour like the rest of the app. Tapping one puts it away.
 */
@Composable
private fun MessageHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier) { data ->
        val colors = MaterialTheme.colors
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colors.surface,
            contentColor = colors.onSurface,
            border = BorderStroke(1.dp, colors.shallow),
            elevation = 6.dp,
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().clickable { data.dismiss() },
        ) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(DropIcon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(12.dp))
                Text(
                    data.message,
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                )
                val action = data.actionLabel
                if (action != null) {
                    TextButton(onClick = { data.performAction() }) {
                        Text(action, color = colors.primary, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
    }
}
