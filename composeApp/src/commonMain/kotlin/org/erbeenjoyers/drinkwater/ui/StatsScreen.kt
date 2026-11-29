package org.erbeenjoyers.drinkwater.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import drinkwater.composeapp.generated.resources.*
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import org.erbeenjoyers.drinkwater.StatsState
import org.erbeenjoyers.drinkwater.api.DayTotalDto
import org.erbeenjoyers.drinkwater.api.DrinkLogEntryDto
import org.erbeenjoyers.drinkwater.api.MAX_DAILY_GOAL_ML
import org.erbeenjoyers.drinkwater.api.MIN_DAILY_GOAL_ML
import org.erbeenjoyers.drinkwater.api.StatsDto
import org.erbeenjoyers.drinkwater.api.drinkName
import org.erbeenjoyers.drinkwater.appLanguage
import org.erbeenjoyers.drinkwater.midWater
import org.erbeenjoyers.drinkwater.muted
import org.erbeenjoyers.drinkwater.shallow
import org.erbeenjoyers.drinkwater.sun
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun StatsScreen(
    state: StatsState,
    onSetGoal: (goalMl: Int, onSaved: () -> Unit) -> Unit,
    onDeleteDrink: (DrinkLogEntryDto) -> Unit,
    onRetry: () -> Unit,
) {
    val stats = state.stats
    if (stats == null) {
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
                Button(onClick = onRetry, elevation = flat(), colors = waterButton()) { Text(stringResource(Res.string.try_again)) }
            }
        }
        return
    }

    var editingGoal by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
        item(key = "today") {
            Today(stats, onChangeGoal = { editingGoal = true })
        }

        item(key = "week") {
            SectionTitle(stringResource(Res.string.last_7_days))
            WeekChart(stats)
        }

        item(key = "recent-header") { SectionTitle(stringResource(Res.string.latest_drinks)) }
        if (state.recent.isEmpty()) {
            item(key = "no-drinks") {
                Text(stringResource(Res.string.nothing_logged), style = MaterialTheme.typography.body2, color = MaterialTheme.colors.muted)
            }
        } else {
            item(key = "recent") {
                RowGroup {
                    state.recent.forEachIndexed { index, entry ->
                        if (index > 0) RowDivider()
                        LoggedDrink(entry, enabled = !state.working, onDelete = { onDeleteDrink(entry) })
                    }
                }
            }
        }
    }

    if (editingGoal) {
        GoalDialog(
            currentGoalMl = stats.goalMl,
            saving = state.working,
            onSave = { goal -> onSetGoal(goal) { editingGoal = false } },
            onDismiss = { editingGoal = false },
        )
    }
}

@Composable
private fun Today(stats: StatsDto, onChangeGoal: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        SectionTitle(stringResource(Res.string.today)) {
            TextButton(onClick = onChangeGoal) { Text(stringResource(Res.string.change_goal)) }
        }
        Row {
            Text("${stats.todayMl}", style = MaterialTheme.typography.h2, modifier = Modifier.alignByBaseline())
            Text(
                if (stats.todayMl >= stats.goalMl) {
                    stringResource(Res.string.ml_goal_reached, stats.goalMl)
                } else {
                    stringResource(Res.string.of_goal, stats.goalMl)
                },
                style = MaterialTheme.typography.body1,
                color = MaterialTheme.colors.muted,
                modifier = Modifier.alignByBaseline().padding(start = 8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        WaterBar(stats.todayMl.toFloat() / stats.goalMl, height = 12.dp)
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (stats.streakDays > 0) {
                Icon(Icons.Filled.Star, contentDescription = null, tint = MaterialTheme.colors.sun, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                if (stats.streakDays == 0) {
                    stringResource(Res.string.no_streak)
                } else {
                    pluralStringResource(Res.plurals.streak_days, stats.streakDays, stats.streakDays)
                },
                style = MaterialTheme.typography.body1,
            )
        }
    }
}

/** One logged drink, with the way to take it back. */
@Composable
private fun LoggedDrink(entry: DrinkLogEntryDto, enabled: Boolean, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colors.shallow), contentAlignment = Alignment.Center) {
            Icon(DropIcon, contentDescription = null, tint = MaterialTheme.colors.primary, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${entry.amountMl} ml ${drinkName(entry.drink.name, appLanguage())}",
                style = MaterialTheme.typography.subtitle1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                Instant.fromEpochMilliseconds(entry.timestamp).dayAndClockTime(),
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.muted,
            )
        }
        IconButton(onClick = onDelete, enabled = enabled) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.remove_logged, entry.amountMl, drinkName(entry.drink.name, appLanguage())), tint = MaterialTheme.colors.muted)
        }
    }
}

private val CHART_HEIGHT = 140.dp

/**
 * One bar per day with a line at the goal. Tapping a day shows its exact total above the chart;
 * today is shown until then.
 */
@Composable
private fun WeekChart(stats: StatsDto) {
    var selectedDate by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = stats.days.firstOrNull { it.date == selectedDate } ?: stats.days.last()
    // Leave headroom above the goal line so its label never sits on top of a bar that just reached it.
    val scaleMax = maxOf(stats.goalMl, stats.days.maxOf { it.totalMl }) * 1.15f
    val goalFraction = stats.goalMl / scaleMax
    val recessive = MaterialTheme.colors.onSurface.copy(alpha = 0.25f)
    val colors = MaterialTheme.colors

    Column(Modifier.fillMaxWidth()) {
        Text(
            "${selected.label(long = true)}: ${selected.totalMl} ml",
            style = MaterialTheme.typography.subtitle1,
        )
        Spacer(Modifier.height(12.dp))

        Box(Modifier.fillMaxWidth().height(CHART_HEIGHT)) {
            Row(Modifier.fillMaxSize()) {
                stats.days.forEach { day ->
                    val isSelected = day.date == selected.date
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable { selectedDate = day.date }
                            .semantics { contentDescription = "${day.label(long = true)}: ${day.totalMl} ml" },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        // Deep water for days that reached the goal; the selected day is told by its label.
                        Box(
                            Modifier
                                .fillMaxHeight(day.totalMl / scaleMax)
                                .fillMaxWidth(if (isSelected) 0.62f else 0.5f)
                                .widthIn(max = 30.dp)
                                .background(
                                    if (day.totalMl >= stats.goalMl) colors.primary else colors.midWater,
                                    RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp, bottomStart = 3.dp, bottomEnd = 3.dp),
                                ),
                        )
                    }
                }
            }
            // The goal line, with its label resting on it.
            Column(Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(bottom = CHART_HEIGHT * goalFraction)) {
                Text(stringResource(Res.string.goal_line, stats.goalMl), style = MaterialTheme.typography.caption, color = mutedText())
                DashedLine(recessive)
            }
        }
        Divider(color = colors.shallow)

        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            stats.days.forEach { day ->
                val isSelected = day.date == selected.date
                Text(
                    day.label(long = false),
                    style = MaterialTheme.typography.caption,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isSelected) MaterialTheme.colors.onSurface else mutedText(),
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(horizontal = 2.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** `Thu` under a bar, `Thu 8 Oct` where there is room. */
private fun DayTotalDto.label(long: Boolean): String {
    val day = LocalDate.parse(date)
    return if (long) "${day.shortWeekday()} ${day.dayAndMonth()}" else day.shortWeekday()
}

@Composable
private fun GoalDialog(currentGoalMl: Int, saving: Boolean, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(currentGoalMl.toString()) }
    val goal = text.toIntOrNull()?.takeIf { it in MIN_DAILY_GOAL_ML..MAX_DAILY_GOAL_ML }
    val save = {
        if (goal != null && !saving) onSave(goal)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.daily_goal)) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { new -> text = new.filter { it.isDigit() }.take(5) },
                    label = { Text(stringResource(Res.string.ml_per_day)) },
                    singleLine = true,
                    isError = goal == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(Res.string.range_ml, MIN_DAILY_GOAL_ML, MAX_DAILY_GOAL_ML),
                    style = MaterialTheme.typography.caption,
                    color = if (goal == null) MaterialTheme.colors.error else mutedText(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = save, enabled = goal != null && !saving) { Text(stringResource(Res.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
        },
    )
}

@Composable
private fun DashedLine(color: Color) {
    Canvas(Modifier.fillMaxWidth().height(1.dp)) {
        drawLine(
            color,
            start = Offset(0f, 0f),
            end = Offset(size.width, 0f),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
        )
    }
}

@Composable
private fun mutedText() = MaterialTheme.colors.muted
