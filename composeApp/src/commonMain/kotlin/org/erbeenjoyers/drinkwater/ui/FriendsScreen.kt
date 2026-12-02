package org.erbeenjoyers.drinkwater.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextFieldDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import drinkwater.composeapp.generated.resources.*
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.erbeenjoyers.drinkwater.FriendsState
import org.erbeenjoyers.drinkwater.InviteState
import org.erbeenjoyers.drinkwater.LeaderboardRange
import org.erbeenjoyers.drinkwater.api.FriendRequestDto
import org.erbeenjoyers.drinkwater.api.LeaderboardEntryDto
import org.erbeenjoyers.drinkwater.api.UserDto
import org.erbeenjoyers.drinkwater.daysOfWeekSoFar
import org.erbeenjoyers.drinkwater.muted
import org.erbeenjoyers.drinkwater.ranked
import org.erbeenjoyers.drinkwater.shallow
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** @param userId the logged-in user, who is on the leaderboard among their friends. */
@Composable
fun FriendsScreen(
    state: FriendsState,
    userId: Int,
    onAddFriend: (username: String, onSent: () -> Unit) -> Unit,
    onAccept: (FriendRequestDto) -> Unit,
    onDeleteRequest: (FriendRequestDto) -> Unit,
    onRemoveFriend: (UserDto) -> Unit,
    onNudge: (UserDto) -> Unit,
    onRetry: () -> Unit,
    invite: InviteState = InviteState(),
    inviteLink: (code: String) -> String = { it },
    onLoadInvite: () -> Unit = {},
    onResetInvite: () -> Unit = {},
    shareLink: ((String) -> Unit)? = null,
) {
    if (!state.loaded) return LoadingScreen(state.loadError, onRetry)

    var friendToRemove by remember { mutableStateOf<UserDto?>(null) }
    var range by rememberSaveable { mutableStateOf(LeaderboardRange.Today) }
    var inviting by remember { mutableStateOf(false) }
    if (inviting) {
        InviteDialog(invite, inviteLink, onReset = onResetInvite, onDismiss = { inviting = false }, shareLink = shareLink)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp)) {
        item(key = "invite") {
            InviteCard(onInvite = {
                inviting = true
                onLoadInvite()
            })
        }
        item(key = "add") { AddFriendRow(enabled = !state.working, onAddFriend) }

        if (state.incoming.isNotEmpty()) {
            item(key = "incoming-header") { SectionTitle(stringResource(Res.string.requests_to_you)) }
            item(key = "incoming") {
                RowGroup {
                    state.incoming.forEachIndexed { index, request ->
                        if (index > 0) RowDivider()
                        PersonRow(request.from.username) {
                            TextButton(onClick = { onDeleteRequest(request) }, enabled = !state.working) { Text(stringResource(Res.string.decline)) }
                            Spacer(Modifier.width(4.dp))
                            Button(
                                onClick = { onAccept(request) },
                                enabled = !state.working,
                                elevation = flat(),
                                colors = waterButton(),
                            ) { Text(stringResource(Res.string.accept)) }
                        }
                    }
                }
            }
        }

        if (state.outgoing.isNotEmpty()) {
            item(key = "outgoing-header") { SectionTitle(stringResource(Res.string.sent_requests)) }
            item(key = "outgoing") {
                RowGroup {
                    state.outgoing.forEachIndexed { index, request ->
                        if (index > 0) RowDivider()
                        PersonRow(request.to.username) {
                            TextButton(onClick = { onDeleteRequest(request) }, enabled = !state.working) { Text(stringResource(Res.string.cancel)) }
                        }
                    }
                }
            }
        }

        item(key = "leaderboard-header") {
            SectionTitle(stringResource(Res.string.leaderboard))
            val labels = mapOf(
                LeaderboardRange.Today to stringResource(Res.string.today),
                LeaderboardRange.Week to stringResource(Res.string.this_week),
            )
            Segmented(LeaderboardRange.entries, selected = range, label = { labels.getValue(it) }, onSelect = { range = it })
            Spacer(Modifier.height(12.dp))
        }
        item(key = "leaderboard") {
            val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
            RowGroup {
                ranked(state.leaderboard, range).forEachIndexed { index, entry ->
                    val friend = entry.user
                    if (index > 0) RowDivider(start = 96.dp)
                    val week = daysOfWeekSoFar(today).takeIf { range == LeaderboardRange.Week }
                    LeaderboardRow(rank = index + 1, entry = entry, isYou = friend.id == userId, weekDays = week) {
                        if (friend.id != userId) {
                            TextButton(
                                onClick = { onNudge(friend) },
                                enabled = !state.working,
                                shape = CircleShape,
                                colors = ButtonDefaults.textButtonColors(backgroundColor = MaterialTheme.colors.shallow),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) { Text(stringResource(Res.string.nudge)) }
                            FriendMenu(friend.username, enabled = !state.working, onRemove = { friendToRemove = friend })
                        }
                    }
                }
            }
        }
        if (state.leaderboard.none { it.user.id != userId }) {
            item(key = "no-friends") {
                Text(
                    stringResource(Res.string.no_friends),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.muted,
                    modifier = Modifier.padding(top = 12.dp, start = 4.dp, end = 4.dp),
                )
            }
        }
    }

    friendToRemove?.let { friend ->
        AlertDialog(
            onDismissRequest = { friendToRemove = null },
            title = { Text(stringResource(Res.string.remove_friend_title, friend.username)) },
            text = { Text(stringResource(Res.string.remove_friend_text)) },
            confirmButton = {
                TextButton(onClick = {
                    friendToRemove = null
                    onRemoveFriend(friend)
                }) { Text(stringResource(Res.string.remove)) }
            },
            dismissButton = {
                TextButton(onClick = { friendToRemove = null }) { Text(stringResource(Res.string.keep)) }
            },
        )
    }
}

/** The quickest way to a new friend, so it comes first and stands out in shallow water. */
@Composable
private fun InviteCard(onInvite: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colors.shallow)
            .padding(20.dp),
    ) {
        Text(stringResource(Res.string.invite_friends), style = MaterialTheme.typography.h5)
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(Res.string.invite_card_text),
            style = MaterialTheme.typography.body2,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onInvite, elevation = flat(), colors = waterButton()) { Text(stringResource(Res.string.show_invite)) }
    }
}

@Composable
private fun AddFriendRow(enabled: Boolean, onAddFriend: (username: String, onSent: () -> Unit) -> Unit) {
    var username by rememberSaveable { mutableStateOf("") }
    val canSubmit = enabled && username.isNotBlank()
    val submit = {
        if (canSubmit) onAddFriend(username) { username = "" }
    }

    Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text(stringResource(Res.string.add_by_username)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Send,
            ),
            keyboardActions = KeyboardActions(onSend = { submit() }),
            colors = TextFieldDefaults.outlinedTextFieldColors(backgroundColor = MaterialTheme.colors.surface),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Button(
            onClick = submit,
            enabled = canSubmit,
            elevation = flat(),
            colors = waterButton(),
            modifier = Modifier.padding(top = 8.dp).height(56.dp),
        ) {
            Text(stringResource(Res.string.add))
        }
    }
}

/** Removing a friend is rare and final, so it waits behind a menu instead of sitting next to Nudge. */
@Composable
private fun FriendMenu(username: String, enabled: Boolean, onRemove: () -> Unit) {
    Box {
        var open by remember { mutableStateOf(false) }
        IconButton(onClick = { open = true }, enabled = enabled) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(Res.string.more_for, username), tint = MaterialTheme.colors.muted)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(onClick = {
                open = false
                onRemove()
            }) { Text(stringResource(Res.string.remove_name, username), color = MaterialTheme.colors.error) }
        }
    }
}

/**
 * A person's place on the leaderboard, with how far they are towards their own goal today, or with [weekDays], the days
 * of this week so far, on how many of them they reached it.
 */
@Composable
private fun LeaderboardRow(
    rank: Int,
    entry: LeaderboardEntryDto,
    isYou: Boolean,
    weekDays: Int? = null,
    actions: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$rank",
            style = MaterialTheme.typography.h5,
            color = if (rank == 1) colors.primary else colors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(28.dp),
        )
        Spacer(Modifier.width(8.dp))
        Avatar(entry.user.username, isYou = isYou)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (isYou) stringResource(Res.string.name_you, entry.user.username) else entry.user.username,
                    style = MaterialTheme.typography.subtitle1,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                StreakMark(entry.streakDays, Modifier.padding(start = 8.dp))
            }
            Text(
                if (weekDays == null) {
                    stringResource(Res.string.amount_of_goal, entry.todayMl, entry.goalMl)
                } else {
                    pluralStringResource(Res.plurals.week_goal_days, weekDays, entry.weekGoalDays, weekDays)
                },
                style = MaterialTheme.typography.caption,
                color = colors.muted,
                maxLines = 1,
            )
            Spacer(Modifier.height(6.dp))
            WaterBar(if (weekDays == null) entry.todayMl.toFloat() / entry.goalMl else entry.weekGoalDays.toFloat() / weekDays, height = 6.dp)
        }
        Spacer(Modifier.width(8.dp))
        actions()
        if (isYou) Spacer(Modifier.width(12.dp))
    }
}

@Composable
private fun PersonRow(username: String, actions: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(username)
        Spacer(Modifier.width(12.dp))
        Text(
            username,
            style = MaterialTheme.typography.subtitle1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actions()
    }
}
