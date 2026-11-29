package org.erbeenjoyers.drinkwater

import kotlinx.datetime.LocalDate
import org.erbeenjoyers.drinkwater.api.DayTotalDto

/** How far back the stats screen's chart looks. [days] is what it asks the server for. */
enum class HistoryRange(val days: Int) {
    Week(7),
    Month(30),
    Year(365),
}

/**
 * One bar of the history chart: a day, or for [HistoryRange.Year] a month starting on [start]. [averageMl] is the
 * day's total, or the month's average per day, which is what gets compared with the goal.
 */
data class HistoryBar(val start: LocalDate, val days: Int, val averageMl: Int, val reachedGoal: Boolean)

/** What the chart says under itself: the average per day and on how many of the days the goal was reached. */
data class HistorySummary(val averageMl: Int, val daysReached: Int, val days: Int)

/**
 * Days that count towards averages: from the first day anything was logged, so that a new user's year isn't mostly
 * the months before they started. Empty when nothing was logged at all.
 */
private fun List<DayTotalDto>.counted(): List<DayTotalDto> = dropWhile { it.totalMl == 0 }

/** The bars for [days], oldest first, as the server sent them (one per day, ending today). */
fun historyBars(days: List<DayTotalDto>, range: HistoryRange, goalMl: Int): List<HistoryBar> {
    if (range != HistoryRange.Year) {
        return days.map { HistoryBar(LocalDate.parse(it.date), 1, it.totalMl, it.totalMl >= goalMl) }
    }
    val counted = days.counted().map { it.date }.toSet()
    return days.groupBy { LocalDate.parse(it.date).let { date -> LocalDate(date.year, date.month, 1) } }
        .map { (month, inMonth) ->
            val countedDays = inMonth.filter { it.date in counted }
            val average = if (countedDays.isEmpty()) 0 else countedDays.sumOf { it.totalMl } / countedDays.size
            HistoryBar(month, inMonth.size, average, countedDays.isNotEmpty() && average >= goalMl)
        }
        // A year back from today starts in the middle of a month; that sliver is too short to compare.
        .let { months -> if (months.size > 12) months.drop(months.size - 12) else months }
}

/** The average and goal days over [days], from the first day anything was logged; null before that. */
fun historySummary(days: List<DayTotalDto>, goalMl: Int): HistorySummary? {
    val counted = days.counted()
    if (counted.isEmpty()) return null
    return HistorySummary(
        averageMl = counted.sumOf { it.totalMl } / counted.size,
        daysReached = counted.count { it.totalMl >= goalMl },
        days = counted.size,
    )
}
