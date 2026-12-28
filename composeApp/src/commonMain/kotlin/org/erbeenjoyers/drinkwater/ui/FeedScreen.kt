package org.erbeenjoyers.drinkwater.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import drinkwater.composeapp.generated.resources.*
import org.erbeenjoyers.drinkwater.FeedState
import org.erbeenjoyers.drinkwater.api.Notification
import org.erbeenjoyers.drinkwater.api.describe
import org.erbeenjoyers.drinkwater.appLanguage
import org.erbeenjoyers.drinkwater.muted
import org.erbeenjoyers.drinkwater.shallow
import org.jetbrains.compose.resources.stringResource

@Composable
fun FeedScreen(state: FeedState, onCheers: (Notification.FriendDrank) -> Unit) {
    val colors = MaterialTheme.colors
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        // Whether friends' drinks arrive right now: a filled dot when connected, a hollow one while connecting.
        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (state.connected) colors.primary else colors.shallow),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(if (state.connected) Res.string.live else Res.string.connecting),
                style = MaterialTheme.typography.caption,
                color = if (state.connected) colors.primary else colors.muted,
            )
        }

        if (state.items.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(DropIcon, contentDescription = null, tint = colors.shallow, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(Res.string.feed_empty),
                    style = MaterialTheme.typography.body2,
                    color = colors.muted,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                item(key = "items") {
                    RowGroup {
                        state.items.forEachIndexed { index, item ->
                            if (index > 0) RowDivider(start = 16.dp)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.notification.describe(appLanguage()), style = MaterialTheme.typography.body1)
                                    val drank = item.notification as? Notification.FriendDrank
                                    val logId = drank?.logId
                                    if (drank != null && logId != null) {
                                        val cheered = logId in state.cheered
                                        TextButton(
                                            onClick = { onCheers(drank) },
                                            enabled = !cheered,
                                            shape = CircleShape,
                                            colors = ButtonDefaults.textButtonColors(backgroundColor = colors.shallow),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            modifier = Modifier.padding(top = 8.dp),
                                        ) { Text(stringResource(if (cheered) Res.string.cheered else Res.string.cheers)) }
                                    }
                                }
                                Text(
                                    item.receivedAt.clockTime(),
                                    style = MaterialTheme.typography.caption,
                                    color = colors.muted,
                                    modifier = Modifier.padding(start = 12.dp, top = 3.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
