package org.erbeenjoyers.drinkwater.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import drinkwater.composeapp.generated.resources.*
import org.erbeenjoyers.drinkwater.AuthState
import org.erbeenjoyers.drinkwater.muted
import org.erbeenjoyers.drinkwater.normalizeServerUrl
import org.jetbrains.compose.resources.stringResource

/** Lets debug builds point the app at another server, e.g. a computer on the same wifi. */
data class ServerChoice(
    val current: String,
    val default: String,
    val httpsOnly: Boolean,
    val onChange: (String) -> Unit,
)

/**
 * @param server shown below the form when the server can be changed.
 * @param version which versions run, shown at the bottom, see [org.erbeenjoyers.drinkwater.versionText].
 */
@Composable
fun AuthScreen(
    state: AuthState,
    onLogin: (username: String, password: String) -> Unit,
    onRegister: (username: String, password: String) -> Unit,
    onInputChanged: () -> Unit,
    server: ServerChoice? = null,
    version: String? = null,
) {
    var registering by rememberSaveable { mutableStateOf(false) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    val canSubmit = !state.busy && username.isNotBlank() && password.isNotEmpty()
    val submit = {
        if (canSubmit) {
            if (registering) onRegister(username, password) else onLogin(username, password)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 400.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(DropIcon, contentDescription = null, tint = MaterialTheme.colors.primary, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(12.dp))
            Text("DrinkWater", style = MaterialTheme.typography.h2)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(if (registering) Res.string.auth_register_title else Res.string.auth_log_in_title),
                style = MaterialTheme.typography.body1,
                color = MaterialTheme.colors.muted,
            )
            Spacer(Modifier.height(32.dp))

            OutlinedTextField(
                value = username,
                onValueChange = {
                    username = it
                    onInputChanged()
                },
                label = { Text(stringResource(Res.string.username)) },
                singleLine = true,
                enabled = !state.busy,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
                colors = TextFieldDefaults.outlinedTextFieldColors(backgroundColor = MaterialTheme.colors.surface),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = password,
                onValueChange = {
                    password = it
                    onInputChanged()
                },
                label = { Text(stringResource(Res.string.password)) },
                singleLine = true,
                enabled = !state.busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                colors = TextFieldDefaults.outlinedTextFieldColors(backgroundColor = MaterialTheme.colors.surface),
                modifier = Modifier.fillMaxWidth(),
            )
            if (registering) {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(Res.string.password_hint, MIN_PASSWORD_LENGTH),
                    style = MaterialTheme.typography.caption,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (state.notice != null) {
                Spacer(Modifier.height(12.dp))
                Text(state.notice, modifier = Modifier.fillMaxWidth())
            }
            if (state.error != null) {
                Spacer(Modifier.height(12.dp))
                Text(state.error, color = MaterialTheme.colors.error, modifier = Modifier.fillMaxWidth())
            }

            Spacer(Modifier.height(24.dp))
            Button(
                onClick = submit,
                enabled = canSubmit,
                elevation = flat(),
                colors = waterButton(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (state.busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colors.onPrimary, strokeWidth = 2.dp)
                } else {
                    Text(stringResource(if (registering) Res.string.create_account else Res.string.log_in))
                }
            }
            TextButton(
                onClick = {
                    registering = !registering
                    onInputChanged()
                },
                enabled = !state.busy,
            ) {
                Text(stringResource(if (registering) Res.string.have_account else Res.string.new_here))
            }
            if (!registering) {
                Text(
                    stringResource(Res.string.forgot_password),
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.muted,
                    textAlign = TextAlign.Center,
                )
            }

            if (server != null) {
                var editing by rememberSaveable { mutableStateOf(false) }
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = { editing = true }, enabled = !state.busy) {
                    Text(stringResource(Res.string.server_current, server.current), style = MaterialTheme.typography.caption)
                }
                if (editing) {
                    ServerDialog(
                        server,
                        onDismiss = { editing = false },
                        onSave = { url ->
                            editing = false
                            if (url != server.current) server.onChange(url)
                        },
                    )
                }
            }

            if (version != null) {
                Spacer(Modifier.height(16.dp))
                Text(
                    version,
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.muted,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ServerDialog(server: ServerChoice, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var input by rememberSaveable { mutableStateOf(server.current) }
    val url = normalizeServerUrl(input, server.httpsOnly)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.server)) },
        text = {
            Column {
                Text(
                    stringResource(if (server.httpsOnly) Res.string.server_help_https else Res.string.server_help_local),
                    style = MaterialTheme.typography.body2,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    isError = url == null,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { url?.let(onSave) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (url == null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(if (server.httpsOnly) Res.string.server_error_https else Res.string.server_error_any),
                        color = MaterialTheme.colors.error,
                        style = MaterialTheme.typography.caption,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { url?.let(onSave) }, enabled = url != null) { Text(stringResource(Res.string.save)) }
        },
        dismissButton = {
            Row {
                if (server.current != server.default) {
                    TextButton(onClick = { onSave(server.default) }) { Text(stringResource(Res.string.use_default)) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
            }
        },
    )
}
