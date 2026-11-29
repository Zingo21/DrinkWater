package org.erbeenjoyers.drinkwater.ui

import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import org.erbeenjoyers.drinkwater.api.Language
import org.erbeenjoyers.drinkwater.appLanguage

/** Local time of day as `HH:mm`. */
fun Instant.clockTime(): String {
    val time = toLocalDateTime(TimeZone.currentSystemDefault())
    return "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"
}

/** `HH:mm` for a moment earlier today, otherwise with the day in front: `8 Oct 14:05`, `8 okt 14:05`. */
fun Instant.dayAndClockTime(): String {
    val zone = TimeZone.currentSystemDefault()
    val date = toLocalDateTime(zone).date
    return if (date == Clock.System.todayIn(zone)) clockTime() else "${date.dayAndMonth()} ${clockTime()}"
}

/** `Mon`, `Tue`, … or `mån`, `tis`, … in [appLanguage]. */
fun LocalDate.shortWeekday(): String = WEEKDAYS.getValue(appLanguage())[dayOfWeek.ordinal]

/** `Oct`, or `okt` */
fun LocalDate.shortMonth(): String = MONTHS.getValue(appLanguage())[month.ordinal]

/** `8 Oct`, or `8 okt` */
fun LocalDate.dayAndMonth(): String = "$day ${MONTHS.getValue(appLanguage())[month.ordinal]}"

// Written out rather than asked of the platform: kotlinx-datetime has no names, and the web has no locale data here.
private val WEEKDAYS = mapOf(
    Language.English to listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"),
    Language.Swedish to listOf("mån", "tis", "ons", "tor", "fre", "lör", "sön"),
)
private val MONTHS = mapOf(
    Language.English to listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"),
    Language.Swedish to listOf("jan", "feb", "mar", "apr", "maj", "jun", "jul", "aug", "sep", "okt", "nov", "dec"),
)
