package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.Settings
import kotlin.time.Instant
import org.erbeenjoyers.drinkwater.api.NotificationChoices
import org.erbeenjoyers.drinkwater.api.ReminderSettings

/** Keeps the [ReminderSettings] on the device. They belong to the device, not the account. */
class ReminderStore(private val settings: Settings) {
    fun load(): ReminderSettings {
        val defaults = ReminderSettings()
        val startHour = settings.getInt(START_HOUR, defaults.startHour).coerceIn(0, 22)
        return ReminderSettings(
            enabled = settings.getBoolean(ENABLED, defaults.enabled),
            intervalMinutes = settings.getInt(INTERVAL, defaults.intervalMinutes).coerceAtLeast(1),
            startHour = startHour,
            endHour = settings.getInt(END_HOUR, defaults.endHour).coerceIn(startHour + 1, 23),
        )
    }

    /** Which notifications the server should push this device, all of them unless some were turned off. */
    fun loadNotificationChoices() = NotificationChoices(
        friendDrinks = settings.getBoolean(FRIEND_DRINKS, true),
        friendGoals = settings.getBoolean(FRIEND_GOALS, true),
        nudges = settings.getBoolean(NUDGES, true),
        weeklySummary = settings.getBoolean(WEEKLY_SUMMARY, true),
    )

    fun saveNotificationChoices(choices: NotificationChoices) {
        settings.putBoolean(FRIEND_DRINKS, choices.friendDrinks)
        settings.putBoolean(FRIEND_GOALS, choices.friendGoals)
        settings.putBoolean(NUDGES, choices.nudges)
        settings.putBoolean(WEEKLY_SUMMARY, choices.weeklySummary)
    }

    fun save(reminders: ReminderSettings) {
        settings.putBoolean(ENABLED, reminders.enabled)
        settings.putInt(INTERVAL, reminders.intervalMinutes)
        settings.putInt(START_HOUR, reminders.startHour)
        settings.putInt(END_HOUR, reminders.endHour)
    }

    private companion object {
        const val ENABLED = "reminders.enabled"
        const val INTERVAL = "reminders.intervalMinutes"
        const val START_HOUR = "reminders.startHour"
        const val END_HOUR = "reminders.endHour"
        const val WEEKLY_SUMMARY = "weeklySummary"
        const val FRIEND_DRINKS = "notify.friendDrinks"
        const val FRIEND_GOALS = "notify.friendGoals"
        const val NUDGES = "notify.nudges"
    }
}

/** The platform's side of reminders: showing a notification at a given time, also when the app is closed. */
interface ReminderScheduler {
    /** Replaces the pending reminder with one at [at], or with none when [at] is null. */
    fun schedule(at: Instant?)
}
