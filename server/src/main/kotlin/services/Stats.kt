package services

import io.ktor.http.HttpStatusCode
import org.erbeenjoyers.drinkwater.api.DayTotalDto
import org.erbeenjoyers.drinkwater.api.StatsDto
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

/** How far back logs are read for stats, which also caps how long a streak can be reported. */
const val STREAK_LOOKBACK_DAYS = 366L

/** Days in [StatsDto.days] when the client doesn't ask for more: the week chart. */
const val DEFAULT_STATS_DAYS = 7

/** The most [StatsDto.days] a client can ask for: a year, as far back as logs are read anyway. */
const val MAX_STATS_DAYS = STREAK_LOOKBACK_DAYS.toInt()

data class LoggedAmount(val timestamp: Long, val amountMl: Int)

/** Parses an IANA zone id sent by a client. Days follow UTC when the client didn't send one. */
fun parseTimeZone(id: String?): ZoneId {
    if (id == null) return ZoneOffset.UTC
    return try {
        ZoneId.of(id)
    } catch (e: DateTimeException) {
        throw ApiException(HttpStatusCode.BadRequest, "Unknown time zone", swedish = "Okänd tidszon")
    }
}

fun startOfDayMillis(date: LocalDate, zone: ZoneId): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()

/**
 * Sums [logs] per calendar day in [zone] and measures them against [goalMl], as seen on [today], with the totals of
 * the last [days] days.
 */
fun computeStats(logs: List<LoggedAmount>, goalMl: Int, zone: ZoneId, today: LocalDate, days: Int = DEFAULT_STATS_DAYS): StatsDto {
    val totals = logs
        .groupingBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }
        .fold(0) { total, log -> total + log.amountMl }
    fun total(day: LocalDate) = totals[day] ?: 0

    // A day that isn't over yet doesn't break the streak, it just doesn't count until its goal is reached.
    var day = if (total(today) >= goalMl) today else today.minusDays(1)
    var streak = 0
    while (total(day) >= goalMl) {
        streak++
        day = day.minusDays(1)
    }

    // The longest run of days at the goal among the logs, counting today if it is reached already.
    var best = 0
    var run = 0
    var date = totals.keys.minOrNull() ?: today
    while (!date.isAfter(today)) {
        run = if (total(date) >= goalMl) run + 1 else 0
        best = maxOf(best, run)
        date = date.plusDays(1)
    }

    return StatsDto(
        goalMl = goalMl,
        todayMl = total(today),
        streakDays = streak,
        bestStreakDays = best,
        days = (days - 1 downTo 0).map { daysAgo ->
            val date = today.minusDays(daysAgo.toLong())
            DayTotalDto(date.toString(), total(date))
        },
    )
}

/** This week so far in [zone], Monday to [today]: the total of [logs] and on how many days it reached [goalMl]. */
fun computeWeek(logs: List<LoggedAmount>, goalMl: Int, zone: ZoneId, today: LocalDate): WeekSoFar {
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val totals = logs
        .map { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() to it.amountMl }
        .filter { (day, _) -> !day.isBefore(monday) && !day.isAfter(today) }
        .groupingBy { it.first }
        .fold(0) { total, (_, amountMl) -> total + amountMl }
    return WeekSoFar(totalMl = totals.values.sum(), goalDays = totals.values.count { it >= goalMl })
}

data class WeekSoFar(val totalMl: Int, val goalDays: Int)
