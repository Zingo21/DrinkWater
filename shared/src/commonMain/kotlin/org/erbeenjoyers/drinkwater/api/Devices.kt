package org.erbeenjoyers.drinkwater.api

import kotlinx.serialization.Serializable

@Serializable
enum class DevicePlatform { ANDROID, IOS, WEB }

/**
 * [token] is the device's Firebase Cloud Messaging registration token, or for [DevicePlatform.WEB] the
 * browser's push subscription as `JSON.stringify(subscription)` gives it.
 *
 * [reminders], when given, makes the server push this device's drink reminders, following the days in
 * [timeZone] (an IANA id, default UTC). Each registration replaces the previous one's, so null turns them off.
 * Only the web app sends them; the Android app schedules its own.
 *
 * [weeklySummary] makes the server push a summary of the week on Sunday evenings, in [timeZone]; [friendDrinks],
 * [friendGoals] and [nudges] are the kinds of [Notification] it wants pushed, see [NotificationChoices].
 *
 * [deviceId] is the app's own random id for this device, which it also connects to `/notifications` with: while the
 * app is open there, the server leaves this device out of the pushes and sends to the user's other devices.
 *
 * [appShowsPush] says that the app shows its pushes itself (the Android app from when it got a Cheers button on a
 * friend's drink), so the server sends them to Firebase as data, see [PushData]. Firebase shows the pushes of apps that
 * don't say so, which can have no buttons.
 */
@Serializable
data class DeviceRegistration(
    val token: String,
    val platform: DevicePlatform,
    val reminders: ReminderSettings? = null,
    val timeZone: String? = null,
    /** The app's [Language] tag, which the server writes this device's push notifications in. */
    val language: String? = null,
    val weeklySummary: Boolean = true,
    val deviceId: String? = null,
    val friendDrinks: Boolean = true,
    val friendGoals: Boolean = true,
    val nudges: Boolean = true,
    val appShowsPush: Boolean = false,
)

/** The keys of a push sent as data, see [DeviceRegistration.appShowsPush]. */
object PushData {
    const val TITLE = "title"
    const val BODY = "body"

    /** With [LOG_ID] and [FRIEND_NAME] on a friend's drink, which the notification's Cheers button toasts. */
    const val FRIEND_ID = "friendId"
    const val FRIEND_NAME = "friendName"
    const val LOG_ID = "logId"
}

/** The longest [DeviceRegistration.deviceId]. */
const val MAX_DEVICE_ID_LENGTH = 64

/** The query parameter of `/notifications` that names the device, see [DeviceRegistration.deviceId]. */
const val DEVICE_PARAMETER = "device"

/** The server's VAPID public key (base64url): the `applicationServerKey` browsers subscribe with. */
@Serializable
data class WebPushKeyDto(val publicKey: String)
