package org.erbeenjoyers.drinkwater.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import drinkwater.composeapp.generated.resources.*
import org.erbeenjoyers.drinkwater.api.NotificationChoices
import org.erbeenjoyers.drinkwater.api.REMINDER_INTERVALS_MINUTES
import org.erbeenjoyers.drinkwater.api.ReminderSettings
import org.jetbrains.compose.resources.stringResource

/**
 * Lets the user turn their own drink reminders on and choose when they come, and, when [notifications] is given (where
 * the server can push this device), choose which notifications it gets.
 */
@Composable
fun RemindersDialog(
    current: ReminderSettings,
    onSave: (ReminderSettings, NotificationChoices) -> Unit,
    onDismiss: () -> Unit,
    notifications: NotificationChoices? = null,
) {
    var settings by remember { mutableStateOf(current) }
    var choices by remember { mutableStateOf(notifications ?: NotificationChoices()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.reminders)) },
        text = {
            // Scrolls on a small screen once the reminders' settings are open too.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.remind_me), modifier = Modifier.weight(1f))
                    Switch(checked = settings.enabled, onCheckedChange = { settings = settings.copy(enabled = it) })
                }
                if (settings.enabled) {
                    Spacer(Modifier.height(8.dp))
                    // An interval saved by another version of the app may not be in the list; step from the nearest.
                    val index = REMINDER_INTERVALS_MINUTES.indexOfLast { it <= settings.intervalMinutes }.coerceAtLeast(0)
                    Stepper(
                        label = stringResource(Res.string.remind_after),
                        value = intervalLabel(settings.intervalMinutes),
                        onLess = REMINDER_INTERVALS_MINUTES.getOrNull(index - 1)?.let { { settings = settings.copy(intervalMinutes = it) } },
                        onMore = REMINDER_INTERVALS_MINUTES.getOrNull(index + 1)?.let { { settings = settings.copy(intervalMinutes = it) } },
                    )
                    Stepper(
                        label = stringResource(Res.string.not_before),
                        value = hourLabel(settings.startHour),
                        onLess = { settings = settings.copy(startHour = settings.startHour - 1) }.takeIf { settings.startHour > 0 },
                        onMore = { settings = settings.copy(startHour = settings.startHour + 1) }
                            .takeIf { settings.startHour < settings.endHour - 1 },
                    )
                    Stepper(
                        label = stringResource(Res.string.not_after),
                        value = hourLabel(settings.endHour),
                        onLess = { settings = settings.copy(endHour = settings.endHour - 1) }
                            .takeIf { settings.endHour > settings.startHour + 1 },
                        onMore = { settings = settings.copy(endHour = settings.endHour + 1) }.takeIf { settings.endHour < 23 },
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(Res.string.reminders_stop),
                        style = MaterialTheme.typography.caption,
                    )
                }
                if (notifications != null) {
                    Spacer(Modifier.height(12.dp))
                    Divider()
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(Res.string.notifications), style = MaterialTheme.typography.subtitle1)
                    Choice(stringResource(Res.string.notify_friend_drinks), choices.friendDrinks) { choices = choices.copy(friendDrinks = it) }
                    Choice(stringResource(Res.string.notify_friend_goals), choices.friendGoals) { choices = choices.copy(friendGoals = it) }
                    Choice(stringResource(Res.string.notify_nudges), choices.nudges) { choices = choices.copy(nudges = it) }
                    Choice(stringResource(Res.string.weekly_summary), choices.weeklySummary) { choices = choices.copy(weeklySummary = it) }
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(Res.string.notify_requests_always), style = MaterialTheme.typography.caption)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(settings, choices) }) { Text(stringResource(Res.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
        },
    )
}

/** One kind of notification, on or off. */
@Composable
private fun Choice(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** A value with a button on each side to step it down or up. A null action disables its button. */
@Composable
private fun Stepper(label: String, value: String, onLess: (() -> Unit)?, onMore: (() -> Unit)?) {
    val less = stringResource(Res.string.step_less, label)
    val more = stringResource(Res.string.step_more, label)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        TextButton(
            onClick = { onLess?.invoke() },
            enabled = onLess != null,
            modifier = Modifier.semantics { contentDescription = less },
        ) { Text("−") }
        Text(value, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 56.dp))
        TextButton(
            onClick = { onMore?.invoke() },
            enabled = onMore != null,
            modifier = Modifier.semantics { contentDescription = more },
        ) { Text("+") }
    }
}

/** `30 min`, `2 h`, `1 h 30` */
private fun intervalLabel(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60}"
}

private fun hourLabel(hour: Int): String = "${hour.toString().padStart(2, '0')}:00"
