package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.MapSettings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PendingDrinksTest {
    private val stockholm = TimeZone.of("Europe/Stockholm")

    private fun drink(id: String, amountMl: Int, at: LocalDateTime) =
        PendingDrink(id, userId = 1, drinkId = 1, drinkName = "Vatten", amountMl, at.toInstant(stockholm).toEpochMilliseconds(), stockholm.id)

    @Test
    fun `pending drinks are kept until saved empty, and unreadable ones are dropped`() {
        val settings = MapSettings()
        val store = PendingDrinkStore(settings)
        assertEquals(emptyList(), store.load())

        val drinks = listOf(drink("a", 250, LocalDateTime(2026, 12, 1, 9, 0)), drink("b", 330, LocalDateTime(2026, 12, 1, 9, 30)))
        store.save(drinks)
        assertEquals(drinks, PendingDrinkStore(settings).load())

        store.save(emptyList())
        assertFalse(settings.hasKey("pendingDrinks"))

        settings.putString("pendingDrinks", "{not a list")
        assertEquals(emptyList(), store.load())
    }

    @Test
    fun `only the day's pending drinks count towards it`() {
        val drinks = listOf(
            drink("yesterday", 500, LocalDateTime(2026, 11, 30, 23, 30)),
            drink("morning", 250, LocalDateTime(2026, 12, 1, 0, 15)),
            drink("noon", 330, LocalDateTime(2026, 12, 1, 12, 0)),
        )
        assertEquals(580, drinks.totalOn(LocalDate(2026, 12, 1), stockholm))
        // 00:15 in Stockholm is still 30 November in UTC.
        assertEquals(750, drinks.totalOn(LocalDate(2026, 11, 30), TimeZone.UTC))
    }
}
