package org.erbeenjoyers.drinkwater.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.TextFieldDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import org.erbeenjoyers.drinkwater.muted
import org.erbeenjoyers.drinkwater.shallow
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.erbeenjoyers.drinkwater.FriendsState
import org.erbeenjoyers.drinkwater.InviteState
import org.erbeenjoyers.drinkwater.api.FriendRequestDto
import org.erbeenjoyers.drinkwater.api.LeaderboardEntryDto
import org.erbeenjoyers.drinkwater.api.UserDto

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
    if (!state.loaded) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.loadError == null) {
                CircularProgressIndicator()
            } else {
                Text(state.loadError, color = MaterialTheme.colors.error)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onRetry, elevation = flat(), colors = waterButton()) { Text("Try again") }
            }
        }
        return
    }

    var friendToRemove by remember { mutableStateOf<UserDto?>(null) }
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
            item(key = "incoming-header") { SectionTitle("Requests to you") }
            item(key = "incoming") {
                RowGroup {
                    state.incoming.forEachIndexed { index, request ->
                        if (index > 0) RowDivider()
                        PersonRow(request.from.username) {
                            TextButton(onClick = { onDeleteRequest(request) }, enabled = !state.working) { Text("Decline") }
                            Spacer(Modifier.width(4.dp))
                            Button(
                                onClick = { onAccept(request) },
                                enabled = !state.working,
                                elevation = flat(),
                                colors = waterButton(),
                            ) { Text("Accept") }
                        }
                    }
                }
            }
        }

        if (state.outgoing.isNotEmpty()) {
            item(key = "outgoing-header") { SectionTitle("Sent requests") }
            item(key = "outgoing") {
                RowGroup {
                    state.outgoing.forEachIndexed { index, request ->
                        if (index > 0) RowDivider()
                        PersonRow(request.to.username) {
                            TextButton(onClick = { onDeleteRequest(request) }, enabled = !state.working) { Text("Cancel") }
                        }
                    }
                }
            }
        }

        item(key = "leaderboard-header") { SectionTitle("Today's leaderboard") }
        item(key = "leaderboard") {
            RowGroup {
                state.leaderboard.forEachIndexed { index, entry ->
                    val friend = entry.user
                    if (index > 0) RowDivider(start = 96.dp)
                    LeaderboardRow(rank = index + 1, entry = entry, isYou = friend.id == userId) {
                        if (friend.id != userId) {
                            TextButton(
                                onClick = { onNudge(friend) },
                                enabled = !state.working,
                                shape = CircleShape,
                                colors = ButtonDefaults.textButtonColors(backgroundColor = MaterialTheme.colors.shallow),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) { Text("Nudge") }
                            FriendMenu(friend.username, enabled = !state.working, onRemove = { friendToRemove = friend })
                        }
                    }
                }
            }
        }
        if (state.leaderboard.none { it.user.id != userId }) {
            item(key = "no-friends") {
                Text(
                    "No friends yet. Invite someone or add them by username to see when they drink and nudge each other.",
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
            title = { Text("Remove ${friend.username}?") },
            text = { Text("You'll stop seeing each other's drinks. You can send a new friend request later.") },
            confirmButton = {
                TextButton(onClick = {
                    friendToRemove = null
                    onRemoveFriend(friend)
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { friendToRemove = null }) { Text("Keep") }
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
        Text("Invite friends", style = MaterialTheme.typography.h5)
        Spacer(Modifier.height(4.dp))
        Text(
            "Send them a link or let them scan a QR code. Whoever opens it becomes your friend right away.",
            style = MaterialTheme.typography.body2,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onInvite, elevation = flat(), colors = waterButton()) { Text("Show link and QR code") }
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
            label = { Text("Or add a friend by username") },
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
            Text("Add")
        }
    }
}

/** Removing a friend is rare and final, so it waits behind a menu instead of sitting next to Nudge. */
@Composable
private fun FriendMenu(username: String, enabled: Boolean, onRemove: () -> Unit) {
    Box {
        var open by remember { mutableStateOf(false) }
        IconButton(onClick = { open = true }, enabled = enabled) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More for $username", tint = MaterialTheme.colors.muted)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(onClick = {
                open = false
                onRemove()
            }) { Text("Remove $username", color = MaterialTheme.colors.error) }
        }
    }
}

/** A person's place on the leaderboard, with how far they are towards their own goal today. */
@Composable
private fun LeaderboardRow(rank: Int, entry: LeaderboardEntryDto, isYou: Boolean, actions: @Composable RowScope.() -> Unit) {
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
                    if (isYou) "${entry.user.username} (you)" else entry.user.username,
                    style = MaterialTheme.typography.subtitle1,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                StreakMark(entry.streakDays, Modifier.padding(start = 8.dp))
            }
            Text(
                "${entry.todayMl} of ${entry.goalMl} ml",
                style = MaterialTheme.typography.caption,
                color = colors.muted,
                maxLines = 1,
            )
            Spacer(Modifier.height(6.dp))
            WaterBar(entry.todayMl.toFloat() / entry.goalMl, height = 6.dp)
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
