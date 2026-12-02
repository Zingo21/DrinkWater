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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import drinkwater.composeapp.generated.resources.*
import kotlin.time.Instant
import org.erbeenjoyers.drinkwater.HistoryRange
import org.erbeenjoyers.drinkwater.StatsState
import org.erbeenjoyers.drinkwater.api.DayTotalDto
import org.erbeenjoyers.drinkwater.api.DrinkLogEntryDto
import org.erbeenjoyers.drinkwater.api.MAX_DAILY_GOAL_ML
import org.erbeenjoyers.drinkwater.api.MIN_DAILY_GOAL_ML
import org.erbeenjoyers.drinkwater.api.STREAK_MILESTONES
import org.erbeenjoyers.drinkwater.api.StatsDto
import org.erbeenjoyers.drinkwater.api.drinkName
import org.erbeenjoyers.drinkwater.appLanguage
import org.erbeenjoyers.drinkwater.historyBars
import org.erbeenjoyers.drinkwater.historySummary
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
    onRangeChange: (HistoryRange) -> Unit = {},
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

        item(key = "badges") {
            SectionTitle(stringResource(Res.string.badges))
            Badges(stats)
        }

        item(key = "history") {
            SectionTitle(stringResource(Res.string.history))
            HistoryChart(state.chartDays, state.range, stats.goalMl, onRangeChange)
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

/**
 * The streak badges ([STREAK_MILESTONES]), the earned ones in the sun's colour like the streak itself, and how far
 * the current streak is from the next one.
 */
@Composable
private fun Badges(stats: StatsDto) {
    val colors = MaterialTheme.colors
    RowGroup {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 14.dp)) {
            STREAK_MILESTONES.forEach { days ->
                val earned = stats.bestStreakDays >= days
                val label = pluralStringResource(Res.plurals.badge_days, days, days)
                val description = stringResource(if (earned) Res.string.badge_earned else Res.string.badge_not_yet, label)
                Column(
                    Modifier.weight(1f).clearAndSetSemantics { contentDescription = description },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(if (earned) colors.sun.copy(alpha = 0.18f) else colors.shallow),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = null,
                            tint = if (earned) colors.sun else colors.muted.copy(alpha = 0.4f),
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(label, style = MaterialTheme.typography.body2, color = if (earned) colors.onSurface else colors.muted)
                }
            }
        }
        val next = STREAK_MILESTONES.firstOrNull { it > stats.bestStreakDays }
        Text(
            if (next == null) {
                stringResource(Res.string.all_badges)
            } else {
                pluralStringResource(Res.plurals.next_badge, next - stats.streakDays, next - stats.streakDays, next)
            },
            style = MaterialTheme.typography.body2,
            color = colors.muted,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        )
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
 * The history chart: a bar per day for the week and the month, per month (its average per day) for the year, with a
 * line at the goal. Tapping a bar shows its exact amount above the chart; the latest is shown until then. [days] is
 * null while a longer range loads.
 */
@Composable
private fun HistoryChart(days: List<DayTotalDto>?, range: HistoryRange, goalMl: Int, onRangeChange: (HistoryRange) -> Unit) {
    val rangeLabels = mapOf(
        HistoryRange.Week to stringResource(Res.string.range_week),
        HistoryRange.Month to stringResource(Res.string.range_month),
        HistoryRange.Year to stringResource(Res.string.range_year),
    )
    Segmented(HistoryRange.entries, selected = range, label = { rangeLabels.getValue(it) }, onSelect = onRangeChange)
    Spacer(Modifier.height(16.dp))

    if (days == null) {
        Box(Modifier.fillMaxWidth().height(CHART_HEIGHT + 60.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }
    val bars = historyBars(days, range, goalMl)
    // Which bar was tapped, until the range changes.
    var selectedStart by rememberSaveable(range) { mutableStateOf<String?>(null) }
    val selected = bars.firstOrNull { it.start.toString() == selectedStart } ?: bars.last()
    // Leave headroom above the goal line so its label never sits on top of a bar that just reached it.
    val scaleMax = maxOf(goalMl, bars.maxOf { it.averageMl }) * 1.15f
    val goalFraction = goalMl / scaleMax
    val recessive = MaterialTheme.colors.onSurface.copy(alpha = 0.25f)
    val colors = MaterialTheme.colors
    val corner = if (range == HistoryRange.Week) 10.dp else 4.dp

    Column(Modifier.fillMaxWidth()) {
        Text(
            if (range == HistoryRange.Year) {
                stringResource(Res.string.month_average, "${selected.start.shortMonth()} ${selected.start.year}", selected.averageMl)
            } else {
                "${selected.start.shortWeekday()} ${selected.start.dayAndMonth()}: ${selected.averageMl} ml"
            },
            style = MaterialTheme.typography.subtitle1,
        )
        Row(Modifier.align(Alignment.End).padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            DashedLine(recessive, Modifier.width(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(Res.string.goal_line, goalMl), style = MaterialTheme.typography.caption, color = mutedText())
        }

        Box(Modifier.fillMaxWidth().height(CHART_HEIGHT)) {
            Row(Modifier.fillMaxSize()) {
                bars.forEach { bar ->
                    val isSelected = bar == selected
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable { selectedStart = bar.start.toString() }
                            .semantics { contentDescription = "${bar.start}: ${bar.averageMl} ml" },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        // Deep water for days (or months, on average) that reached the goal.
                        Box(
                            Modifier
                                .fillMaxHeight(bar.averageMl / scaleMax)
                                .fillMaxWidth(if (isSelected) 0.7f else 0.55f)
                                .widthIn(max = 30.dp)
                                .background(
                                    when {
                                        isSelected && range != HistoryRange.Week -> colors.onSurface.copy(alpha = 0.7f)
                                        bar.reachedGoal -> colors.primary
                                        else -> colors.midWater
                                    },
                                    RoundedCornerShape(topStart = corner, topEnd = corner, bottomStart = 2.dp, bottomEnd = 2.dp),
                                ),
                        )
                    }
                }
            }
            // The goal line; its key is above the chart, where no bar can run through it.
            Box(Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(bottom = CHART_HEIGHT * goalFraction)) {
                DashedLine(recessive)
            }
        }
        Divider(color = colors.shallow)

        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            bars.forEachIndexed { index, bar ->
                val isSelected = bar == selected
                val label = when (range) {
                    HistoryRange.Week -> bar.start.shortWeekday()
                    HistoryRange.Year -> bar.start.shortMonth().take(1).uppercase()
                    // Every fifth day, counted back from today, so today always has its date.
                    HistoryRange.Month -> if ((bars.size - 1 - index) % 5 == 0) bar.start.day.toString() else ""
                }
                Text(
                    label,
                    style = MaterialTheme.typography.caption,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isSelected) MaterialTheme.colors.onSurface else mutedText(),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Visible,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                )
            }
        }

        historySummary(days.takeLast(range.days), goalMl)?.let { summary ->
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(Res.string.history_summary, summary.averageMl, summary.daysReached, summary.days),
                style = MaterialTheme.typography.body2,
                color = mutedText(),
            )
        }
    }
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
private fun DashedLine(color: Color, modifier: Modifier = Modifier.fillMaxWidth()) {
    Canvas(modifier.height(1.dp)) {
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
