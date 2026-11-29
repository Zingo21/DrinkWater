package org.erbeenjoyers.drinkwater

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.erbeenjoyers.drinkwater.api.DayTotalDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HistoryTest {
    private val today = LocalDate(2026, 11, 29)

    /** [totals] for the days ending today, oldest first, the rest of [count] days before them empty. */
    private fun days(count: Int, vararg totals: Int): List<DayTotalDto> =
        (count - 1 downTo 0).map { daysAgo ->
            val index = totals.size - 1 - daysAgo
            DayTotalDto(today.minus(DatePeriod(days = daysAgo)).toString(), totals.getOrElse(index) { 0 })
        }

    @Test
    fun `a week or a month is one bar a day`() {
        val bars = historyBars(days(7, 2500, 1000, 0, 2000, 1999, 3000, 500), HistoryRange.Week, goalMl = 2000)
        assertEquals(7, bars.size)
        assertEquals(today, bars.last().start)
        assertEquals(listOf(true, false, false, true, false, true, false), bars.map { it.reachedGoal })
    }

    @Test
    fun `a year is twelve months of averages, counted from the first day anything was logged`() {
        // Logging started on 20 November, with 2000 ml every day since: ten days, every one at the goal.
        val year = days(365, *IntArray(10) { 2000 })
        val bars = historyBars(year, HistoryRange.Year, goalMl = 2000)
        assertEquals(12, bars.size)
        assertEquals(LocalDate(2026, 11, 1), bars.last().start)
        // November's days before the 20th aren't counted, so the average is the full 2000.
        assertEquals(2000, bars.last().averageMl)
        assertEquals(true, bars.last().reachedGoal)
        assertEquals(List(11) { 0 }, bars.dropLast(1).map { it.averageMl })
        assertEquals(List(11) { false }, bars.dropLast(1).map { it.reachedGoal })
    }

    @Test
    fun `the summary covers the days since the first drink`() {
        assertNull(historySummary(days(30), goalMl = 2000))
        val summary = historySummary(days(30, 1000, 0, 3000, 2000), goalMl = 2000)!!
        assertEquals(HistorySummary(averageMl = 1500, daysReached = 2, days = 4), summary)
    }
}
