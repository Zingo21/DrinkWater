package database

import org.erbeenjoyers.drinkwater.api.DEFAULT_AMOUNT_ML
import org.erbeenjoyers.drinkwater.api.DEFAULT_DAILY_GOAL_ML
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import org.jetbrains.exposed.v1.core.*

object Users : Table() {
    val id = integer("id").autoIncrement()
    /** Always stored lowercase so usernames are unique regardless of case. */
    val username = varchar("username", 30).uniqueIndex()
    val passwordHash = varchar("password_hash", 100)
    val createdAt = long("created_at")
    val dailyGoalMl = integer("daily_goal_ml").default(DEFAULT_DAILY_GOAL_ML)
    /**
     * The longest streak the user has had, kept so that a badge stays earned once the streak is older than the stats
     * look back ([services.STREAK_LOOKBACK_DAYS]) or the goal was raised since.
     */
    val bestStreakDays = integer("best_streak_days").default(0)
    /**
     * Goes up by one each time the password changes. Tokens carry the version they were issued
     * for and are rejected once it moves on, so a new password logs the account out everywhere else.
     */
    val tokenVersion = integer("token_version").default(0)
    /**
     * The secret in the user's invite link: whoever opens it becomes their friend without a request. Made when the
     * user first asks for their link, replaced when they ask for a new one. Random, so it needs no unique index.
     */
    val inviteCode = varchar("invite_code", 32).nullable()
    override val primaryKey = PrimaryKey(id)
}

object Drinks : Table() {
    val id = integer("id").autoIncrement()
    val name = varchar("name", 50)
    override val primaryKey = PrimaryKey(id)
}

object DrinkLogs : Table() {
    val id = integer("id").autoIncrement()
    val userId = integer("user_id").references(Users.id)
    val drinkId = integer("drink_id").references(Drinks.id)
    val timestamp = long("timestamp")
    val amountMl = integer("amount_ml").default(DEFAULT_AMOUNT_ML)

    /** The app's id for a drink it may send more than once, see [org.erbeenjoyers.drinkwater.api.DrinkLogRequest]. */
    val clientId = varchar("client_id", 64).nullable()
    override val primaryKey = PrimaryKey(id)
}

enum class FriendshipStatus { PENDING, ACCEPTED }

/**
 * One row per pair of users. [requesterId] sent the request; while [status] is
 * PENDING only [addresseeId] can accept it. Once ACCEPTED the direction no longer matters.
 */
object Friendships : Table() {
    val id = integer("id").autoIncrement()
    val requesterId = integer("requester_id").references(Users.id)
    val addresseeId = integer("addressee_id").references(Users.id)
    val status = enumerationByName<FriendshipStatus>("status", 10)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)

    init {
        uniqueIndex(requesterId, addresseeId)
    }
}

/** Devices that get a user's push notifications. A device token belongs to one user at a time. */
object DeviceTokens : Table() {
    val id = integer("id").autoIncrement()
    val userId = integer("user_id").references(Users.id).index()
    /** Web push subscriptions are longer than FCM tokens; SQLite doesn't enforce the length, so old databases are fine. */
    val token = varchar("token", 2048).uniqueIndex()
    val platform = enumerationByName<DevicePlatform>("platform", 10)
    val updatedAt = long("updated_at")

    /** The device's drink reminders, which the server pushes (the web app's); null when they are off. */
    val reminderIntervalMinutes = integer("reminder_interval_minutes").nullable()
    val reminderStartHour = integer("reminder_start_hour").default(8)
    val reminderEndHour = integer("reminder_end_hour").default(22)

    /** The IANA zone the reminders' hours and days follow; null is UTC. */
    val timeZone = varchar("time_zone", 64).nullable()

    /** The app's language (a [org.erbeenjoyers.drinkwater.api.Language] tag) for this device's pushes; null is English. */
    val language = varchar("language", 8).nullable()

    /** Whether the device gets the summary of the week on Sunday evenings ([services.WeeklySummaryService]). */
    val weeklySummary = bool("weekly_summary").default(true)

    /** The app's id for the device, which its `/notifications` connection names too; null from older apps. */
    val deviceId = varchar("device_id", 64).nullable()

    /** The kinds of notification the device wants pushed, see [org.erbeenjoyers.drinkwater.api.NotificationChoices]. */
    val friendDrinks = bool("notify_friend_drinks").default(true)
    val friendGoals = bool("notify_friend_goals").default(true)
    val nudges = bool("notify_nudges").default(true)

    /** Whether the app shows its pushes itself, see [org.erbeenjoyers.drinkwater.api.DeviceRegistration.appShowsPush]. */
    val appShowsPush = bool("app_shows_push").default(false)
    override val primaryKey = PrimaryKey(id)
}

/** Ideas and problems users sent from the app, read in the admin panel ([services.FeedbackService]). */
object Feedback : Table() {
    val id = integer("id").autoIncrement()
    val userId = integer("user_id").references(Users.id).index()
    val text = text("text")
    val platform = enumerationByName<DevicePlatform>("platform", 10).nullable()
    /** The native app's version; null from the web app, which is [serverVersion]. */
    val appVersion = varchar("app_version", 32).nullable()
    /** What the server ran when it arrived, see [config.AppConfig.version]. */
    val serverVersion = varchar("server_version", 64)
    val createdAt = long("created_at")
    /** Set in the admin panel once it has been dealt with. */
    val done = bool("done").default(false)
    override val primaryKey = PrimaryKey(id)
}
