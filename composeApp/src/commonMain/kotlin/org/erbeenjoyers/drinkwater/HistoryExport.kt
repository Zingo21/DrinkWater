package org.erbeenjoyers.drinkwater

import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.erbeenjoyers.drinkwater.api.DrinkLogEntryDto
import org.erbeenjoyers.drinkwater.api.Language
import org.erbeenjoyers.drinkwater.api.drinkLabel

/** The column headings of [drinksCsv], in the app's language. */
data class CsvHeadings(val date: String, val time: String, val drink: String, val amountMl: String)

/**
 * [entries] as a CSV file: one row per drink with its date and time in [zone], the drink in [language] and the amount.
 * Made for spreadsheets: Swedish ones take `;` between fields (`,` is their decimal mark), English ones `,`, and the
 * byte order mark makes Excel read å, ä and ö as UTF-8.
 */
fun drinksCsv(entries: List<DrinkLogEntryDto>, headings: CsvHeadings, language: Language, zone: TimeZone): String {
    val separator = if (language == Language.Swedish) ";" else ","
    fun row(vararg fields: String) = fields.joinToString(separator) { csvField(it, separator) }
    val rows = entries.map { entry ->
        val at = Instant.fromEpochMilliseconds(entry.timestamp).toLocalDateTime(zone)
        row(
            at.date.toString(),
            "${at.hour.toString().padStart(2, '0')}:${at.minute.toString().padStart(2, '0')}",
            drinkLabel(entry.drink.name, language),
            entry.amountMl.toString(),
        )
    }
    return BYTE_ORDER_MARK + (listOf(row(headings.date, headings.time, headings.drink, headings.amountMl)) + rows)
        .joinToString("\r\n", postfix = "\r\n")
}

/** [value] quoted if it holds anything that would otherwise end the field. */
private fun csvField(value: String, separator: String): String =
    if (value.contains(separator) || value.contains('"') || value.contains('\n') || value.contains('\r')) {
        "\"" + value.replace("\"", "\"\"") + "\""
    } else {
        value
    }

private const val BYTE_ORDER_MARK = "﻿"
