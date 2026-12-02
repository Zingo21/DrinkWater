package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.Settings
import io.ktor.http.HttpStatusCode
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.erbeenjoyers.drinkwater.client.ApiError
import org.erbeenjoyers.drinkwater.client.DrinkWaterApi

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

/** A [PendingDrink.clientId]: random, so that two devices, or two users, don't come up with the same one. */
@OptIn(ExperimentalUuidApi::class)
fun newClientId(): String = Uuid.random().toString()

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

/**
 * How [PendingDrinkStore.send] went. [sent] holds the logs of the drinks that got through, by client id; [refused] the
 * server's answers to drinks it won't ever take, e.g. too old by now, which are dropped. [stopped] means it gave up
 * before the end, offline or on a struggling or busy server, or on [unauthorized], an expired session.
 */
class PendingSendResult(
    val sent: Map<String, Int>,
    val refused: List<ApiError>,
    val stopped: Boolean,
    val unauthorized: ApiError? = null,
)

/**
 * Sends [userId]'s pending drinks, oldest first, until one doesn't get through, and forgets each one the server has
 * answered for. Used by the app and by Android's widget, which share the store.
 */
suspend fun PendingDrinkStore.send(api: DrinkWaterApi, userId: Int): PendingSendResult {
    val sent = linkedMapOf<String, Int>()
    val refused = mutableListOf<ApiError>()
    for (drink in load().filter { it.userId == userId }) {
        try {
            sent[drink.clientId] = api.logDrink(drink.drinkId, drink.amountMl, drink.timeZone, drink.loggedAt, drink.clientId).id
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            if (e.status == HttpStatusCode.Unauthorized) return PendingSendResult(sent, refused, stopped = true, unauthorized = e)
            if (e.status.value >= 500 || e.status == HttpStatusCode.TooManyRequests) return PendingSendResult(sent, refused, stopped = true)
            refused += e
        } catch (e: Exception) {
            // Still offline.
            return PendingSendResult(sent, refused, stopped = true)
        }
        save(load().filterNot { it.clientId == drink.clientId })
    }
    return PendingSendResult(sent, refused, stopped = false)
}
