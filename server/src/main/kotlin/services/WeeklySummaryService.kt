package services

import database.Db
import database.DeviceTokens
import database.DrinkLogs
import database.Users
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.erbeenjoyers.drinkwater.api.Language
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*
import org.slf4j.LoggerFactory
import push.Device
import push.PushMessage
import push.PushResult
import push.PushSender

/** A week, Monday to Sunday: on how many days the goal was reached, and the average a day in ml. */
data class WeekSummary(val daysReached: Int, val averageMl: Int)

/** The weekly summary in a device's language. */
fun weeklySummaryMessage(language: Language, week: WeekSummary) = PushMessage(
    title = when (language) {
        Language.English -> "Your week"
        Language.Swedish -> "Din vecka"
    },
    body = when (language) {
        Language.English ->
            "You reached your goal on ${week.daysReached} of 7 days and drank ${week.averageMl} ml a day on average."
        Language.Swedish ->
            "Du nådde målet ${week.daysReached} av 7 dagar och drack i snitt ${week.averageMl} ml om dagen."
    },
    tag = "weekly-summary",
    // Still worth reading the next morning, not a week later.
    ttlSeconds = 12 * 3600,
)

/**
 * Pushes a summary of the week to every device that wants one ([DeviceTokens.weeklySummary]) on Sunday at
 * [SUMMARY_TIME] in the device's time zone. A user who logged nothing all week gets none: a row of zeros only nags.
 *
 * Like [ReminderService], it stores nothing about what went out: every [CHECK_PERIOD] [run] asks whether a device's
 * Sunday evening came after the previous check, and summaries due while the server was down are skipped.
 */
class WeeklySummaryService(
    private val db: Db,
    private val devices: DeviceService,
    private val push: PushSender,
    private val clock: Clock = Clock.System,
) {
    private val log = LoggerFactory.getLogger(WeeklySummaryService::class.java)

    /** Checks for due summaries until cancelled. */
    suspend fun run() {
        if (!push.enabled) return
        var previous = clock.now()
        while (true) {
            delay(CHECK_PERIOD)
            val now = clock.now()
            try {
                sendDue(after = previous, upTo = now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Could not send weekly summaries", e)
            }
            previous = now
        }
    }

    /** Pushes the summaries of every device whose Sunday evening falls after [after] and no later than [upTo]. */
    suspend fun sendDue(after: Instant, upTo: Instant) {
        for ((device, week) in due(after, upTo)) {
            if (push.send(device, weeklySummaryMessage(device.language, week)) == PushResult.UNREGISTERED) {
                devices.forget(device.token)
            }
        }
    }

    private suspend fun due(after: Instant, upTo: Instant): List<Pair<Device, WeekSummary>> = db.query {
        val due = (DeviceTokens innerJoin Users).selectAll()
            .where { DeviceTokens.weeklySummary eq true }
            .filter { lastSummaryTime(upTo, zoneOf(it[DeviceTokens.timeZone])) > after }
        if (due.isEmpty()) return@query emptyList()

        // A week in any time zone started less than this long ago.
        val since = (upTo - LOG_LOOKBACK).toEpochMilliseconds()
        val logs = DrinkLogs.select(DrinkLogs.userId, DrinkLogs.timestamp, DrinkLogs.amountMl)
            .where { (DrinkLogs.userId inList due.map { it[Users.id] }.distinct()) and (DrinkLogs.timestamp greater since) }
            .groupBy({ it[DrinkLogs.userId] }) { LoggedAmount(it[DrinkLogs.timestamp], it[DrinkLogs.amountMl]) }

        due.mapNotNull { row ->
            val zone = row[DeviceTokens.timeZone]?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
            val today = upTo.toJavaInstant().atZone(zone).toLocalDate()
            val goalMl = row[Users.dailyGoalMl]
            // Sent on Sunday, so the seven days ending today are Monday to Sunday.
            val week = computeStats(logs[row[Users.id]].orEmpty(), goalMl, zone, today, days = 7).days
            val total = week.sumOf { it.totalMl }
            if (total == 0) return@mapNotNull null
            row.toDevice() to WeekSummary(daysReached = week.count { it.totalMl >= goalMl }, averageMl = total / week.size)
        }
    }

    companion object {
        val CHECK_PERIOD: Duration = 1.minutes
        val SUMMARY_TIME = LocalTime(19, 0)
        private val LOG_LOOKBACK: Duration = 9.days

        /** The latest Sunday at [SUMMARY_TIME] in [zone] that is no later than [upTo]. */
        fun lastSummaryTime(upTo: Instant, zone: TimeZone): Instant {
            var date = upTo.toLocalDateTime(zone).date
            while (date.dayOfWeek != DayOfWeek.SUNDAY) date = date.minus(DatePeriod(days = 1))
            val sunday = LocalDateTime(date, SUMMARY_TIME).toInstant(zone)
            return if (sunday <= upTo) sunday else LocalDateTime(date.minus(DatePeriod(days = 7)), SUMMARY_TIME).toInstant(zone)
        }

        // Checked when the device registered, but the JVM's zone rules could have changed since.
        private fun zoneOf(id: String?): TimeZone = id?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: TimeZone.UTC
    }
}
