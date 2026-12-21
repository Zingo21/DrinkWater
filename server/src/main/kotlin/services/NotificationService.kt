package services

import io.ktor.websocket.CloseReason
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.erbeenjoyers.drinkwater.api.Notification
import org.erbeenjoyers.drinkwater.api.PushData
import org.erbeenjoyers.drinkwater.api.describe
import org.erbeenjoyers.drinkwater.api.kind
import org.slf4j.LoggerFactory
import push.Device
import push.PushMessage
import push.PushResult
import push.PushSender
import java.util.concurrent.ConcurrentHashMap

/**
 * Delivers notifications to users. Someone with the app open gets them over their `/notifications`
 * WebSockets; a user can be connected from several devices at once, so each user maps to a set of
 * connections. Each of their registered devices without the app open gets a push, if it wants that kind
 * ([org.erbeenjoyers.drinkwater.api.NotificationChoices]): a connection names its device, so the phone in a pocket
 * still hears of it while the app is open on a computer. A device registered by an older app, without an id, can't
 * be told apart from the ones that are open, and is only pushed to while none is.
 *
 * Pushes are sent from [pushScope] so a slow push service never holds up the request that caused them.
 */
class NotificationService(
    private val json: Json,
    private val devices: DeviceService,
    private val push: PushSender,
    private val pushScope: CoroutineScope,
) {
    private val log = LoggerFactory.getLogger(NotificationService::class.java)
    private val sessions = ConcurrentHashMap<Int, MutableSet<Connection>>()

    /** An open `/notifications` connection, and the device it says it is, if it said. */
    private class Connection(val session: WebSocketSession, val deviceId: String?)

    fun register(userId: Int, session: WebSocketSession, deviceId: String? = null) {
        sessions.computeIfAbsent(userId) { ConcurrentHashMap.newKeySet() }.add(Connection(session, deviceId))
    }

    fun unregister(userId: Int, session: WebSocketSession) {
        sessions.computeIfPresent(userId) { _, connections ->
            connections.removeIf { it.session == session }
            connections.ifEmpty { null }
        }
    }

    /** Closes every open connection of [userId], e.g. when their account is deleted. */
    suspend fun disconnect(userId: Int) {
        sessions.remove(userId)?.forEach { connection ->
            try {
                connection.session.close(CloseReason(CloseReason.Codes.NORMAL, "Account deleted"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Already gone.
            }
        }
    }

    suspend fun send(userId: Int, notification: Notification) {
        val message = json.encodeToString(Notification.serializer(), notification)
        var delivered = false
        val open = mutableSetOf<String>()
        sessions[userId]?.forEach { connection ->
            try {
                connection.session.send(message)
                delivered = true
                connection.deviceId?.let { open += it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The connection is gone; the route's finally block may not have run yet.
                unregister(userId, connection.session)
            }
        }
        if (push.enabled) {
            pushScope.launch {
                pushTo(userId, notification) { device -> if (device.id != null) device.id !in open else !delivered }
            }
        }
    }

    suspend fun sendToAll(userIds: Collection<Int>, notification: Notification) {
        userIds.forEach { send(it, notification) }
    }

    /** Pushes [notification] to those of [userId]'s devices that want its kind and are [closed]. */
    private suspend fun pushTo(userId: Int, notification: Notification, closed: (Device) -> Boolean) {
        try {
            devices.devices(userId).filter { it.choices.wants(notification.kind) && closed(it) }.forEach { device ->
                val message = PushMessage(title = "DrinkWater", body = notification.describe(device.language), data = notification.pushData())
                if (push.send(device, message) == PushResult.UNREGISTERED) devices.forget(device.token)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Could not push to user {}", userId, e)
        }
    }
}

/** What a push of [this] carries besides its text, for an app that shows it itself: the drink to toast, if any. */
private fun Notification.pushData(): Map<String, String> = when {
    this is Notification.FriendDrank && logId != null -> mapOf(
        PushData.FRIEND_ID to friend.id.toString(),
        PushData.FRIEND_NAME to friend.username,
        PushData.LOG_ID to logId.toString(),
    )
    else -> emptyMap()
}
