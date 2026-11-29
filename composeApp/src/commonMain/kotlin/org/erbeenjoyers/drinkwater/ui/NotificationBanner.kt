package org.erbeenjoyers.drinkwater.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import drinkwater.composeapp.generated.resources.*
import org.erbeenjoyers.drinkwater.NotificationPrompt
import org.erbeenjoyers.drinkwater.shallow
import org.jetbrains.compose.resources.stringResource

/** Invites the user to turn on notifications, or on an iPhone tells them how to make that possible. */
@Composable
fun NotificationBanner(state: NotificationPrompt.State, onTurnOn: () -> Unit, onDismiss: () -> Unit) {
    if (state == NotificationPrompt.State.HIDDEN) return
    Surface(
        color = MaterialTheme.colors.shallow,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp)) {
            Text(
                stringResource(if (state == NotificationPrompt.State.ASK) Res.string.banner_ask else Res.string.banner_iphone),
                style = MaterialTheme.typography.body2,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.not_now)) }
                if (state == NotificationPrompt.State.ASK) {
                    TextButton(onClick = onTurnOn) { Text(stringResource(Res.string.turn_on)) }
                }
            }
        }
    }
}
