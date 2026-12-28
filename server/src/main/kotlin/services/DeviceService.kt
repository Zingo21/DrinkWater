package services

import database.Db
import database.DeviceTokens
import io.ktor.http.HttpStatusCode
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import org.erbeenjoyers.drinkwater.api.DeviceRegistration
import org.erbeenjoyers.drinkwater.api.Language
import org.erbeenjoyers.drinkwater.api.MAX_DEVICE_ID_LENGTH
import org.erbeenjoyers.drinkwater.api.NotificationChoices
import org.erbeenjoyers.drinkwater.api.ReminderSettings
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.*
import push.Device
import push.WebPushSubscription

/** Keeps track of which devices should get a user's push notifications. */
class DeviceService(private val db: Db) {
    /**
     * Makes [registration]'s device receive [userId]'s pushes, and its reminders if it sent any. A device belongs
     * to one user at a time, so registering it again after someone else logged in on it moves it to them.
     */
    suspend fun register(userId: Int, registration: DeviceRegistration) {
        val token = registration.token
        if (token.isBlank() || token.length > MAX_TOKEN_LENGTH) {
            throw ApiException(HttpStatusCode.BadRequest, "Invalid device token")
        }
        if (registration.platform == DevicePlatform.WEB && WebPushSubscription.parse(token) == null) {
            throw ApiException(HttpStatusCode.BadRequest, "Invalid web push subscription")
        }
        val reminders = registration.reminders?.takeIf { it.enabled }
        if (reminders != null && !reminders.isValid) {
            throw ApiException(HttpStatusCode.BadRequest, "Invalid reminder settings")
        }
        val timeZone = registration.timeZone?.also { parseTimeZone(it) }
        val deviceId = registration.deviceId
        if (deviceId != null && (deviceId.isBlank() || deviceId.length > MAX_DEVICE_ID_LENGTH)) {
            throw ApiException(HttpStatusCode.BadRequest, "Invalid device id")
        }

        fun fill(row: UpdateBuilder<*>) {
            row[DeviceTokens.userId] = userId
            row[DeviceTokens.platform] = registration.platform
            row[DeviceTokens.updatedAt] = System.currentTimeMillis()
            row[DeviceTokens.reminderIntervalMinutes] = reminders?.intervalMinutes
            row[DeviceTokens.reminderStartHour] = reminders?.startHour ?: ReminderSettings().startHour
            row[DeviceTokens.reminderEndHour] = reminders?.endHour ?: ReminderSettings().endHour
            row[DeviceTokens.timeZone] = timeZone
            row[DeviceTokens.language] = registration.language?.let { Language.of(it).tag }
            row[DeviceTokens.weeklySummary] = registration.weeklySummary
            row[DeviceTokens.deviceId] = deviceId
            row[DeviceTokens.friendDrinks] = registration.friendDrinks
            row[DeviceTokens.friendGoals] = registration.friendGoals
            row[DeviceTokens.nudges] = registration.nudges
            row[DeviceTokens.appShowsPush] = registration.appShowsPush
        }
        db.query {
            // A token the push service replaced leaves the device's old one behind, which would get every push twice.
            if (deviceId != null) {
                DeviceTokens.deleteWhere {
                    (DeviceTokens.userId eq userId) and (DeviceTokens.deviceId eq deviceId) and (DeviceTokens.token neq token)
                }
            }
            val updated = DeviceTokens.update({ DeviceTokens.token eq token }) { fill(it) }
            if (updated == 0) {
                DeviceTokens.insert {
                    it[DeviceTokens.token] = token
                    fill(it)
                }
            }
        }
    }

    /** Stops pushes to one of [userId]'s devices, e.g. when they log out on it. Unknown tokens are ignored. */
    suspend fun unregister(userId: Int, token: String) {
        db.query {
            DeviceTokens.deleteWhere { (DeviceTokens.token eq token) and (DeviceTokens.userId eq userId) }
        }
    }

    /** Stops pushes to all of [userId]'s devices but [keep], whose sessions just ended. */
    suspend fun forgetOthers(userId: Int, keep: String?) {
        db.query {
            DeviceTokens.deleteWhere {
                if (keep == null) DeviceTokens.userId eq userId else (DeviceTokens.userId eq userId) and (DeviceTokens.token neq keep)
            }
        }
    }

    /** Forgets a token the push service reported as no longer valid. */
    suspend fun forget(token: String) {
        db.query {
            DeviceTokens.deleteWhere { DeviceTokens.token eq token }
        }
    }

    suspend fun devices(userId: Int): List<Device> = db.query {
        DeviceTokens.selectAll().where { DeviceTokens.userId eq userId }
            .map { it.toDevice() }
    }

    private companion object {
        const val MAX_TOKEN_LENGTH = 2048
    }
}

fun ResultRow.toDevice() = Device(
    this[DeviceTokens.token],
    this[DeviceTokens.platform],
    Language.of(this[DeviceTokens.language]),
    id = this[DeviceTokens.deviceId],
    choices = NotificationChoices(
        friendDrinks = this[DeviceTokens.friendDrinks],
        friendGoals = this[DeviceTokens.friendGoals],
        nudges = this[DeviceTokens.nudges],
        weeklySummary = this[DeviceTokens.weeklySummary],
    ),
    appShowsPush = this[DeviceTokens.appShowsPush],
)
