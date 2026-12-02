package org.erbeenjoyers.drinkwater

import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import org.erbeenjoyers.drinkwater.api.LeaderboardEntryDto

/** What the friends screen's leaderboard ranks by: today's water, or this week's days at the goal. */
enum class LeaderboardRange { Today, Week }

/**
 * [entries] in the order of [range]. The server sends them ranked for today; this week the most days at the goal
 * come first, each against their own goal so that a big goal doesn't win on volume alone, and the most water breaks
 * a tie.
 */
fun ranked(entries: List<LeaderboardEntryDto>, range: LeaderboardRange): List<LeaderboardEntryDto> = when (range) {
    LeaderboardRange.Today -> entries
    LeaderboardRange.Week -> entries.sortedWith(
        compareByDescending<LeaderboardEntryDto> { it.weekGoalDays }
            .thenByDescending { it.weekMl }
            .thenBy { it.user.username },
    )
}

/** The days of this week so far on [today], Monday to today, as the server counts [LeaderboardEntryDto.weekGoalDays]. */
fun daysOfWeekSoFar(today: LocalDate): Int = today.dayOfWeek.isoDayNumber
