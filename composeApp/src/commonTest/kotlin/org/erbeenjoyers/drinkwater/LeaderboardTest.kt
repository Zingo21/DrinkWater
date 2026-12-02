package org.erbeenjoyers.drinkwater

import kotlinx.datetime.LocalDate
import org.erbeenjoyers.drinkwater.api.LeaderboardEntryDto
import org.erbeenjoyers.drinkwater.api.UserDto
import kotlin.test.Test
import kotlin.test.assertEquals

class LeaderboardTest {
    private fun entry(id: Int, name: String, todayMl: Int, weekMl: Int, weekGoalDays: Int) =
        LeaderboardEntryDto(UserDto(id, name), todayMl, goalMl = 2000, streakDays = 0, weekMl = weekMl, weekGoalDays = weekGoalDays)

    private val anna = entry(1, "anna", todayMl = 2500, weekMl = 6000, weekGoalDays = 2)
    private val bertil = entry(2, "bertil", todayMl = 500, weekMl = 9000, weekGoalDays = 4)
    private val cecilia = entry(3, "cecilia", todayMl = 0, weekMl = 9500, weekGoalDays = 4)
    private val david = entry(4, "david", todayMl = 0, weekMl = 9500, weekGoalDays = 4)

    @Test
    fun `today keeps the server's order, the week ranks days at the goal, then water`() {
        val fromServer = listOf(anna, bertil, cecilia, david)
        assertEquals(fromServer, ranked(fromServer, LeaderboardRange.Today))
        assertEquals(listOf(cecilia, david, bertil, anna), ranked(fromServer, LeaderboardRange.Week))
    }

    @Test
    fun `the week so far starts on Monday`() {
        // 30 November 2026 is a Monday.
        assertEquals(1, daysOfWeekSoFar(LocalDate(2026, 11, 30)))
        assertEquals(7, daysOfWeekSoFar(LocalDate(2026, 12, 6)))
    }
}
