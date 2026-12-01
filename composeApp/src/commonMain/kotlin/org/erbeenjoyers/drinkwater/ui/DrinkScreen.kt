package org.erbeenjoyers.drinkwater.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.LocalContentColor
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import drinkwater.composeapp.generated.resources.*
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.erbeenjoyers.drinkwater.HomeState
import org.erbeenjoyers.drinkwater.PendingDrink
import org.erbeenjoyers.drinkwater.api.DEFAULT_AMOUNT_ML
import org.erbeenjoyers.drinkwater.api.DrinkDto
import org.erbeenjoyers.drinkwater.api.MAX_AMOUNT_ML
import org.erbeenjoyers.drinkwater.api.StatsDto
import org.erbeenjoyers.drinkwater.api.drinkLabel
import org.erbeenjoyers.drinkwater.api.drinkName
import org.erbeenjoyers.drinkwater.appLanguage
import org.erbeenjoyers.drinkwater.muted
import org.erbeenjoyers.drinkwater.shallow
import org.erbeenjoyers.drinkwater.totalOn
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** A small glass, a glass, a can and a bottle. */
private val AMOUNTS_ML = listOf(150, DEFAULT_AMOUNT_ML, 330, 500)

/** The amount picker's last option, the user's own amount; stands in for it among [AMOUNTS_ML]. */
private const val CUSTOM = -1

/**
 * [stats] is null until it has been loaded; the screen works without it.
 *
 * @param customAmountMl the amount the user typed in last time (see [org.erbeenjoyers.drinkwater.CustomAmountStore]),
 *   or null when they never did.
 */
@Composable
fun DrinkScreen(
    state: HomeState,
    stats: StatsDto?,
    onLogDrink: (drink: DrinkDto, amountMl: Int) -> Unit,
    onRetry: () -> Unit,
    customAmountMl: Int? = null,
    onCustomAmountChange: (Int) -> Unit = {},
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when {
            state.loading -> CircularProgressIndicator()

            state.loadError != null -> {
                Text(state.loadError, color = MaterialTheme.colors.error, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onRetry, elevation = flat(), colors = waterButton()) { Text(stringResource(Res.string.try_again)) }
            }

            state.drinks.isEmpty() -> {
                Text(stringResource(Res.string.no_drinks), textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onRetry, elevation = flat(), colors = waterButton()) { Text(stringResource(Res.string.refresh)) }
            }

            else -> DrinkPicker(state, stats, onLogDrink, customAmountMl, onCustomAmountChange)
        }
    }
}

@Composable
private fun ColumnScope.DrinkPicker(
    state: HomeState,
    stats: StatsDto?,
    onLogDrink: (drink: DrinkDto, amountMl: Int) -> Unit,
    customAmountMl: Int?,
    onCustomAmountChange: (Int) -> Unit,
) {
    var selectedId by rememberSaveable { mutableStateOf<Int?>(null) }
    // One of AMOUNTS_ML, or CUSTOM.
    var amountChoice by rememberSaveable { mutableStateOf(DEFAULT_AMOUNT_ML) }
    var typingAmount by rememberSaveable { mutableStateOf(false) }
    val amountMl = if (amountChoice == CUSTOM) customAmountMl ?: DEFAULT_AMOUNT_ML else amountChoice
    val selected = state.drinks.firstOrNull { it.id == selectedId } ?: state.drinks.first()

    Today(stats, state.pending, Modifier.fillMaxWidth().weight(1f))
    Spacer(Modifier.height(16.dp))

    // With a single drink there is nothing to choose between, so only the amounts are shown.
    if (state.drinks.size > 1) {
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.drinks, key = { it.id }) { drink ->
                val isSelected = drink.id == selected.id
                val colors = MaterialTheme.colors
                Text(
                    drinkLabel(drink.name, appLanguage()),
                    style = MaterialTheme.typography.subtitle2,
                    color = if (isSelected) colors.onPrimary else colors.primary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (isSelected) colors.primary else colors.shallow)
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = { selectedId = drink.id })
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    val other = stringResource(Res.string.other_amount_option)
    Segmented(
        AMOUNTS_ML + CUSTOM,
        selected = amountChoice,
        label = { if (it != CUSTOM) "$it ml" else if (customAmountMl != null) "$customAmountMl ml" else other },
        onSelect = { choice ->
            // The user's own amount is typed in the first time, and changed by tapping it once it is chosen.
            if (choice == CUSTOM && (customAmountMl == null || amountChoice == CUSTOM)) typingAmount = true
            amountChoice = choice
        },
    )
    if (typingAmount) {
        AmountDialog(
            current = customAmountMl,
            onSave = { amount ->
                typingAmount = false
                if (amount in AMOUNTS_ML) {
                    amountChoice = amount
                } else {
                    onCustomAmountChange(amount)
                    amountChoice = CUSTOM
                }
            },
            onDismiss = {
                typingAmount = false
                if (customAmountMl == null) amountChoice = DEFAULT_AMOUNT_ML
            },
        )
    }
    Spacer(Modifier.height(12.dp))

    Button(
        onClick = { onLogDrink(selected, amountMl) },
        enabled = !state.logging,
        elevation = flat(),
        colors = waterButton(),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().height(64.dp),
    ) {
        if (state.logging) {
            CircularProgressIndicator(Modifier.size(24.dp), color = MaterialTheme.colors.onPrimary, strokeWidth = 2.dp)
        } else {
            Icon(DropIcon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            // Shrinks to fit rather than cut off a long drink, like "Jag drack 1500 ml kolsyrat vatten".
            BasicText(
                stringResource(Res.string.i_drank, amountMl, drinkName(selected.name, appLanguage())),
                style = MaterialTheme.typography.h5.copy(color = LocalContentColor.current),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 13.sp, maxFontSize = MaterialTheme.typography.h5.fontSize),
            )
        }
    }
}

/** Today's water in the tank, with the number in it; an empty tank until the stats have loaded. */
@Composable
private fun Today(serverStats: StatsDto?, pending: List<PendingDrink>, modifier: Modifier) {
    // What hasn't reached the server yet counts as drunk here, like it will once it has been sent.
    val zone = TimeZone.currentSystemDefault()
    val pendingToday = pending.totalOn(Clock.System.now().toLocalDateTime(zone).date, zone)
    val stats = serverStats?.let { it.copy(todayMl = it.todayMl + pendingToday) }
    val level = if (stats == null) 0f else stats.todayMl.toFloat() / stats.goalMl
    WaterTank(level, modifier.heightIn(min = 220.dp)) { onWater ->
        if (stats == null) return@WaterTank
        val colors = MaterialTheme.colors
        val strong = if (onWater) Color.White else colors.onSurface
        val soft = if (onWater) Color.White.copy(alpha = 0.92f) else colors.muted
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Row {
                Text(
                    "${stats.todayMl}",
                    style = MaterialTheme.typography.h1.copy(fontSize = 76.sp, lineHeight = 80.sp),
                    color = strong,
                    modifier = Modifier.alignByBaseline(),
                )
                Text(" ml", style = MaterialTheme.typography.h4, color = strong, modifier = Modifier.alignByBaseline())
            }
            Text(
                if (stats.todayMl >= stats.goalMl) {
                    stringResource(Res.string.today_goal_reached, stats.goalMl)
                } else {
                    stringResource(Res.string.of_goal_today, stats.goalMl)
                },
                style = MaterialTheme.typography.body1,
                color = soft,
            )
        }
        if (stats.streakDays > 0) {
            StreakMark(
                stats.streakDays,
                text = pluralStringResource(Res.plurals.days_in_a_row, stats.streakDays, stats.streakDays),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp),
            )
        }
        if (pending.isNotEmpty()) {
            Text(
                pluralStringResource(Res.plurals.pending_drinks, pending.size, pending.size),
                style = MaterialTheme.typography.caption,
                color = soft,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            )
        }
    }
}

/** Any amount the server takes, for drinks that aren't one of the usual sizes. */
@Composable
private fun AmountDialog(current: Int?, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(current?.toString() ?: "") }
    val amount = text.toIntOrNull()?.takeIf { it in 1..MAX_AMOUNT_ML }
    val save = { if (amount != null) onSave(amount) }
    // Straight to the keyboard: typing a number is the only thing to do here.
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.other_amount)) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { new -> text = new.filter { it.isDigit() }.take(4) },
                    label = { Text(stringResource(Res.string.millilitres)) },
                    singleLine = true,
                    isError = text.isNotEmpty() && amount == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.focusRequester(focus),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(Res.string.range_ml, 1, MAX_AMOUNT_ML),
                    style = MaterialTheme.typography.caption,
                    color = if (text.isNotEmpty() && amount == null) MaterialTheme.colors.error else MaterialTheme.colors.muted,
                )
            }
        },
        confirmButton = { TextButton(onClick = save, enabled = amount != null) { Text(stringResource(Res.string.use)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}
