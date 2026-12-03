package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.Settings

/**
 * The app's random id for this device ([org.erbeenjoyers.drinkwater.api.DeviceRegistration.deviceId]), made the first
 * time and kept, so that the server can tell which of a user's devices has the app open.
 */
class DeviceIdStore(private val settings: Settings) {
    fun id(): String = settings.getStringOrNull(KEY) ?: newClientId().also { settings.putString(KEY, it) }

    private companion object {
        const val KEY = "deviceId"
    }
}
