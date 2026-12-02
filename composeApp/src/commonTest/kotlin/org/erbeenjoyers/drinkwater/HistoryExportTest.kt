package org.erbeenjoyers.drinkwater

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.erbeenjoyers.drinkwater.api.DrinkDto
import org.erbeenjoyers.drinkwater.api.DrinkLogEntryDto
import org.erbeenjoyers.drinkwater.api.Language
import kotlin.test.Test
import kotlin.test.assertEquals

class HistoryExportTest {
    private val stockholm = TimeZone.of("Europe/Stockholm")

    private fun entry(id: Int, drink: String, amountMl: Int, at: LocalDateTime) =
        DrinkLogEntryDto(id, DrinkDto(id, drink), amountMl, at.toInstant(stockholm).toEpochMilliseconds())

    private val entries = listOf(
        entry(2, "Kolsyrat vatten", 330, LocalDateTime(2026, 12, 2, 7, 5)),
        entry(1, "Vatten", 250, LocalDateTime(2026, 12, 1, 22, 40)),
    )

    @Test
    fun `swedish spreadsheets get semicolons and the drinks' swedish names`() {
        val csv = drinksCsv(entries, CsvHeadings("Datum", "Tid", "Dryck", "Mängd (ml)"), Language.Swedish, stockholm)
        assertEquals(
            "﻿Datum;Tid;Dryck;Mängd (ml)\r\n2026-12-02;07:05;Kolsyrat vatten;330\r\n2026-12-01;22:40;Vatten;250\r\n",
            csv,
        )
    }

    @Test
    fun `english ones get commas, times follow the zone, and a field with a comma is quoted`() {
        val csv = drinksCsv(entries, CsvHeadings("Date", "Time", "Drink", "Amount, ml"), Language.English, TimeZone.UTC)
        assertEquals(
            "﻿Date,Time,Drink,\"Amount, ml\"\r\n2026-12-02,06:05,Sparkling water,330\r\n2026-12-01,21:40,Water,250\r\n",
            csv,
        )
    }
}
