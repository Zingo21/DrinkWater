package org.erbeenjoyers.drinkwater.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.AlertDialog
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import drinkwater.composeapp.generated.resources.*
import org.erbeenjoyers.drinkwater.AccountState
import org.erbeenjoyers.drinkwater.api.MAX_FEEDBACK_LENGTH
import org.erbeenjoyers.drinkwater.muted
import org.jetbrains.compose.resources.stringResource

/** What the server requires, see UserService; shown under every new password field. */
const val MIN_PASSWORD_LENGTH = 8

@Composable
fun ChangePasswordDialog(
    state: AccountState,
    onChange: (currentPassword: String, newPassword: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var current by rememberSaveable { mutableStateOf("") }
    var new by rememberSaveable { mutableStateOf("") }
    var repeated by rememberSaveable { mutableStateOf("") }

    val mismatch = repeated.isNotEmpty() && repeated != new
    val canSave = !state.busy && current.isNotEmpty() && new.length >= MIN_PASSWORD_LENGTH && new == repeated

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.change_password)) },
        text = {
            Column {
                Text(
                    stringResource(Res.string.change_password_text),
                    style = MaterialTheme.typography.body2,
                )
                Spacer(Modifier.height(12.dp))
                PasswordField(stringResource(Res.string.current_password), current, { current = it }, enabled = !state.busy)
                Spacer(Modifier.height(8.dp))
                PasswordField(stringResource(Res.string.new_password), new, { new = it }, enabled = !state.busy)
                Text(stringResource(Res.string.password_hint, MIN_PASSWORD_LENGTH), style = MaterialTheme.typography.caption)
                Spacer(Modifier.height(8.dp))
                PasswordField(stringResource(Res.string.repeat_password), repeated, { repeated = it }, enabled = !state.busy, isError = mismatch)
                if (mismatch) {
                    Text(stringResource(Res.string.passwords_mismatch), color = MaterialTheme.colors.error, style = MaterialTheme.typography.caption)
                }
                state.error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colors.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onChange(current, new) }, enabled = canSave) {
                Text(stringResource(if (state.busy) Res.string.saving else Res.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.busy) { Text(stringResource(Res.string.cancel)) }
        },
    )
}

@Composable
fun DeleteAccountDialog(state: AccountState, onDelete: (password: String) -> Unit, onDismiss: () -> Unit) {
    var password by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.delete_account_title)) },
        text = {
            Column {
                Text(
                    stringResource(Res.string.delete_account_text),
                    style = MaterialTheme.typography.body2,
                )
                Spacer(Modifier.height(12.dp))
                PasswordField(stringResource(Res.string.password), password, { password = it }, enabled = !state.busy)
                state.error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colors.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDelete(password) }, enabled = !state.busy && password.isNotEmpty()) {
                Text(stringResource(if (state.busy) Res.string.deleting else Res.string.delete_account), color = MaterialTheme.colors.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.busy) { Text(stringResource(Res.string.cancel)) }
        },
    )
}

@Composable
fun LogOutOthersDialog(state: AccountState, onLogOut: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.log_out_others_title)) },
        text = {
            Column {
                Text(
                    stringResource(Res.string.log_out_others_text),
                    style = MaterialTheme.typography.body2,
                )
                state.error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colors.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onLogOut, enabled = !state.busy) {
                Text(stringResource(if (state.busy) Res.string.logging_out else Res.string.log_out_others))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.busy) { Text(stringResource(Res.string.cancel)) }
        },
    )
}

/** An idea or a problem for whoever runs the server, who reads it in the admin panel. */
@Composable
fun FeedbackDialog(state: AccountState, onSend: (text: String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val tooLong = text.trim().length > MAX_FEEDBACK_LENGTH

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.send_feedback)) },
        text = {
            Column {
                Text(stringResource(Res.string.feedback_text), style = MaterialTheme.typography.body2)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(Res.string.feedback_label)) },
                    enabled = !state.busy,
                    isError = tooLong,
                    minLines = 4,
                    maxLines = 8,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                // Only once it matters, so a short message isn't watched by a counter.
                if (text.length > MAX_FEEDBACK_LENGTH - 200) {
                    Text(
                        "${text.trim().length} / $MAX_FEEDBACK_LENGTH",
                        color = if (tooLong) MaterialTheme.colors.error else MaterialTheme.colors.muted,
                        style = MaterialTheme.typography.caption,
                    )
                }
                state.error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colors.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSend(text) }, enabled = !state.busy && text.isNotBlank() && !tooLong) {
                Text(stringResource(if (state.busy) Res.string.sending else Res.string.send))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.busy) { Text(stringResource(Res.string.cancel)) }
        },
    )
}

@Composable
private fun PasswordField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    isError: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        isError = isError,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
}
