package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.Settings
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * A drink logged while the server couldn't be reached, waiting to be sent with the time it was drunk ([loggedAt],
 * epoch milliseconds). [clientId] makes sending it twice log it once, see
 * [org.erbeenjoyers.drinkwater.api.DrinkLogRequest]. It belongs to [userId], whose next login sends it if they
 * logged out in between.
 */
@Serializable
data class PendingDrink(
    val clientId: String,
    val userId: Int,
    val drinkId: Int,
    val drinkName: String,
    val amountMl: Int,
    val loggedAt: Long,
    val timeZone: String,
)

/** The pending drinks' total on [date] in [zone], to show on top of what the server counted. */
fun List<PendingDrink>.totalOn(date: LocalDate, zone: TimeZone): Int =
    filter { Instant.fromEpochMilliseconds(it.loggedAt).toLocalDateTime(zone).date == date }.sumOf { it.amountMl }

/** Keeps the [PendingDrink]s on the device until they have been sent, also when the app is closed meanwhile. */
class PendingDrinkStore(private val settings: Settings) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(PendingDrink.serializer())

    fun load(): List<PendingDrink> {
        val stored = settings.getStringOrNull(KEY) ?: return emptyList()
        return try {
            json.decodeFromString(serializer, stored)
        } catch (e: SerializationException) {
            // Written by an incompatible version of the app.
            emptyList()
        }
    }

    fun save(drinks: List<PendingDrink>) {
        if (drinks.isEmpty()) settings.remove(KEY) else settings.putString(KEY, json.encodeToString(serializer, drinks))
    }

    private companion object {
        const val KEY = "pendingDrinks"
    }
}
