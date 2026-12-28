package services

import database.Db
import database.DrinkLogs
import database.Drinks
import database.Users
import io.ktor.http.HttpStatusCode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.erbeenjoyers.drinkwater.api.DrinkDto
import org.erbeenjoyers.drinkwater.api.DrinkLogDto
import org.erbeenjoyers.drinkwater.api.DrinkLogEntryDto
import org.erbeenjoyers.drinkwater.api.DrinkLogRequest
import org.erbeenjoyers.drinkwater.api.LeaderboardEntryDto
import org.erbeenjoyers.drinkwater.api.MAX_AMOUNT_ML
import org.erbeenjoyers.drinkwater.api.MAX_CLIENT_ID_LENGTH
import org.erbeenjoyers.drinkwater.api.MAX_LOG_DELAY_DAYS
import org.erbeenjoyers.drinkwater.api.Notification
import org.erbeenjoyers.drinkwater.api.STREAK_MILESTONES
import org.erbeenjoyers.drinkwater.api.StatsDto
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*

class DrinkService(
    private val db: Db,
    private val users: UserService,
    private val friends: FriendService,
    private val notifications: NotificationService,
) {
    suspend fun drinks(): List<DrinkDto> = db.query {
        Drinks.selectAll().orderBy(Drinks.id).map { DrinkDto(it[Drinks.id], it[Drinks.name]) }
    }

    /**
     * Logs a drink for [userId] and notifies that user's friends, unless it was drunk a while ago and is only arriving
     * now (see [DrinkLogRequest.loggedAt]): "Anna drank" is news when it happens, not when her phone is back online.
     * A [DrinkLogRequest.clientId] that is already logged gives back that log without logging it again.
     */
    suspend fun logDrink(userId: Int, request: DrinkLogRequest): DrinkLogDto {
        if (request.amountMl !in 1..MAX_AMOUNT_ML) {
            throw ApiException(HttpStatusCode.BadRequest, "Amount must be between 1 and $MAX_AMOUNT_ML ml", swedish = "Mängden måste vara mellan 1 och $MAX_AMOUNT_ML ml")
        }
        val clientId = request.clientId
        if (clientId != null && (clientId.isBlank() || clientId.length > MAX_CLIENT_ID_LENGTH)) {
            throw ApiException(HttpStatusCode.BadRequest, "Invalid client id")
        }
        val zone = parseTimeZone(request.timeZone)
        val now = System.currentTimeMillis()
        val timestamp = loggedAt(request.loggedAt, now)
        val day = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()

        val logged = db.query {
            if (clientId != null) {
                val existing = DrinkLogs.selectAll()
                    .where { (DrinkLogs.userId eq userId) and (DrinkLogs.clientId eq clientId) }
                    .singleOrNull()
                if (existing != null) {
                    val log = DrinkLogDto(
                        existing[DrinkLogs.id], userId, existing[DrinkLogs.drinkId], existing[DrinkLogs.timestamp], existing[DrinkLogs.amountMl],
                    )
                    return@query Logged(log, drink = null, goalMl = 0)
                }
            }
            val drink = Drinks.selectAll().where { Drinks.id eq request.drinkId }.singleOrNull()
                ?.let { DrinkDto(it[Drinks.id], it[Drinks.name]) }
                ?: throw ApiException(HttpStatusCode.NotFound, "Drink not found", swedish = "Drycken finns inte")
            val goalMl = dailyGoal(userId)
            // The whole day the drink belongs to, which for one sent later may already have later drinks.
            val total = DrinkLogs.amountMl.sum()
            val before = DrinkLogs.select(total)
                .where {
                    (DrinkLogs.userId eq userId) and
                        (DrinkLogs.timestamp greaterEq startOfDayMillis(day, zone)) and
                        (DrinkLogs.timestamp less startOfDayMillis(day.plusDays(1), zone))
                }
                .single()[total] ?: 0

            val id = DrinkLogs.insert {
                it[DrinkLogs.userId] = userId
                it[drinkId] = request.drinkId
                it[DrinkLogs.timestamp] = timestamp
                it[amountMl] = request.amountMl
                it[DrinkLogs.clientId] = clientId
            } get DrinkLogs.id
            val goalReached = before < goalMl && before + request.amountMl >= goalMl
            val streak = if (goalReached) recordStreak(userId, goalMl, zone, day, now) else 0
            Logged(DrinkLogDto(id, userId, request.drinkId, timestamp, request.amountMl, goalReached, streak), drink, goalMl)
        }

        val log = logged.log
        val user = users.findById(userId)
        if (logged.drink != null && user != null && now - timestamp <= NEWS_WINDOW_MILLIS) {
            val friendIds = friends.friendIds(userId)
            notifications.sendToAll(friendIds, Notification.FriendDrank(user, logged.drink, timestamp, request.amountMl, log.id))
            if (log.goalReached) {
                notifications.sendToAll(friendIds, Notification.FriendReachedGoal(user, logged.goalMl))
            }
            if (log.streakDays in STREAK_MILESTONES) {
                notifications.sendToAll(friendIds, Notification.FriendStreak(user, log.streakDays))
            }
        }
        return log
    }

    /**
     * After a drink reached [day]'s goal: keeps the user's best streak ([Users.bestStreakDays]) up to date, and gives
     * the streak it made, if [day] is today (a drink sent later for an earlier day makes no streak to celebrate now).
     */
    private fun JdbcTransaction.recordStreak(userId: Int, goalMl: Int, zone: ZoneId, day: LocalDate, now: Long): Int {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val since = startOfDayMillis(today.minusDays(STREAK_LOOKBACK_DAYS), zone)
        val logs = DrinkLogs.select(DrinkLogs.timestamp, DrinkLogs.amountMl)
            .where { (DrinkLogs.userId eq userId) and (DrinkLogs.timestamp greaterEq since) }
            .map { LoggedAmount(it[DrinkLogs.timestamp], it[DrinkLogs.amountMl]) }
        val stats = computeStats(logs, goalMl, zone, today)
        Users.update({ (Users.id eq userId) and (Users.bestStreakDays less stats.bestStreakDays) }) {
            it[bestStreakDays] = stats.bestStreakDays
        }
        return if (day == today) stats.streakDays else 0
    }

    /** What [logDrink] stored, or found already stored ([drink] null then). */
    private class Logged(val log: DrinkLogDto, val drink: DrinkDto?, val goalMl: Int)

    /** When a drink was drunk: [requested], if it is a time the app may still send (see [DrinkLogRequest]), or [now]. */
    private fun loggedAt(requested: Long?, now: Long): Long {
        if (requested == null) return now
        if (requested < now - MAX_LOG_DELAY_DAYS * MILLIS_PER_DAY) {
            throw ApiException(HttpStatusCode.BadRequest, "Too long ago to log", swedish = "För länge sedan för att loggas")
        }
        // A phone's clock can be a little ahead of the server's.
        return requested.coerceAtMost(now)
    }

    /** [userId]'s own logs, newest first. [from] is inclusive and [to] exclusive, both in epoch milliseconds. */
    suspend fun history(userId: Int, from: Long?, to: Long?, limit: Int): List<DrinkLogEntryDto> = db.query {
        val query = (DrinkLogs innerJoin Drinks).selectAll().where { DrinkLogs.userId eq userId }
        if (from != null) query.andWhere { DrinkLogs.timestamp greaterEq from }
        if (to != null) query.andWhere { DrinkLogs.timestamp less to }
        query.orderBy(DrinkLogs.timestamp to SortOrder.DESC, DrinkLogs.id to SortOrder.DESC)
            .limit(limit)
            .map {
                DrinkLogEntryDto(
                    id = it[DrinkLogs.id],
                    drink = DrinkDto(it[Drinks.id], it[Drinks.name]),
                    amountMl = it[DrinkLogs.amountMl],
                    timestamp = it[DrinkLogs.timestamp],
                )
            }
    }

    /** Removes one of [userId]'s own logs, e.g. one that was added by mistake. */
    suspend fun deleteLog(userId: Int, logId: Int) {
        val deleted = db.query {
            DrinkLogs.deleteWhere { (id eq logId) and (DrinkLogs.userId eq userId) }
        }
        if (deleted == 0) throw ApiException(HttpStatusCode.NotFound, "Drink log not found", swedish = "Loggningen finns inte")
    }

    /** Today's total, the streak and the last week for [userId], with days as they fall in [timeZone]. */
    /** [days] is how many days of totals to include, 1 to [MAX_STATS_DAYS]. */
    suspend fun stats(userId: Int, timeZone: String?, days: Int = DEFAULT_STATS_DAYS): StatsDto {
        if (days !in 1..MAX_STATS_DAYS) {
            throw ApiException(HttpStatusCode.BadRequest, "days must be between 1 and $MAX_STATS_DAYS")
        }
        val zone = parseTimeZone(timeZone)
        val today = Instant.now().atZone(zone).toLocalDate()
        val since = startOfDayMillis(today.minusDays(STREAK_LOOKBACK_DAYS), zone)

        val (user, logs) = db.query {
            val logs = DrinkLogs.select(DrinkLogs.timestamp, DrinkLogs.amountMl)
                .where { (DrinkLogs.userId eq userId) and (DrinkLogs.timestamp greaterEq since) }
                .map { LoggedAmount(it[DrinkLogs.timestamp], it[DrinkLogs.amountMl]) }
            Users.select(Users.dailyGoalMl, Users.bestStreakDays).where { Users.id eq userId }.single() to logs
        }
        val stats = computeStats(logs, user[Users.dailyGoalMl], zone, today, days)
        // A streak that is older than the logs read here, or was measured against a lower goal, still counts.
        return stats.copy(bestStreakDays = maxOf(stats.bestStreakDays, user[Users.bestStreakDays]))
    }

    /**
     * [userId] and their friends, whoever has drunk the most today first. Everyone's days are
     * drawn in [timeZone], the time zone of the user who is looking.
     */
    suspend fun leaderboard(userId: Int, timeZone: String?): List<LeaderboardEntryDto> {
        val zone = parseTimeZone(timeZone)
        val today = Instant.now().atZone(zone).toLocalDate()
        val since = startOfDayMillis(today.minusDays(STREAK_LOOKBACK_DAYS), zone)
        val ids = friends.friendIds(userId) + userId

        return db.query {
            val logs = DrinkLogs.select(DrinkLogs.userId, DrinkLogs.timestamp, DrinkLogs.amountMl)
                .where { (DrinkLogs.userId inList ids) and (DrinkLogs.timestamp greaterEq since) }
                .groupBy({ it[DrinkLogs.userId] }) { LoggedAmount(it[DrinkLogs.timestamp], it[DrinkLogs.amountMl]) }
            Users.selectAll().where { Users.id inList ids }
                .map {
                    val userLogs = logs[it[Users.id]].orEmpty()
                    val stats = computeStats(userLogs, it[Users.dailyGoalMl], zone, today)
                    val week = computeWeek(userLogs, it[Users.dailyGoalMl], zone, today)
                    LeaderboardEntryDto(it.toUserDto(), stats.todayMl, stats.goalMl, stats.streakDays, week.totalMl, week.goalDays)
                }
                .sortedWith(
                    compareByDescending<LeaderboardEntryDto> { it.todayMl }
                        .thenByDescending { it.streakDays }
                        .thenBy { it.user.username },
                )
        }
    }

    // The receiver isn't used: it is there so this can only be called inside Db.query, where the query has a
    // transaction to run in.
    @Suppress("UnusedReceiverParameter")
    private fun JdbcTransaction.dailyGoal(userId: Int): Int =
        Users.select(Users.dailyGoalMl).where { Users.id eq userId }.single()[Users.dailyGoalMl]

    private companion object {
        const val MILLIS_PER_DAY = 24 * 60 * 60 * 1000L

        /** How old a drink can be and still be news for the user's friends. */
        const val NEWS_WINDOW_MILLIS = 60 * 60 * 1000L
    }
}
