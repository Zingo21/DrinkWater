package routes

import auth.UserPrincipal
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.routing.Route
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.webSocket
import kotlinx.coroutines.channels.consumeEach
import org.erbeenjoyers.drinkwater.api.DEVICE_PARAMETER
import org.erbeenjoyers.drinkwater.api.MAX_DEVICE_ID_LENGTH
import org.erbeenjoyers.drinkwater.api.NOTIFICATIONS_PROTOCOL
import services.NotificationService

/**
 * Live notifications while the app is open. The client sends its token as `Authorization: Bearer <token>`,
 * or, from a browser, as the subprotocols `drinkwater, <token>` (see [NOTIFICATIONS_PROTOCOL]), and
 * receives [org.erbeenjoyers.drinkwater.api.Notification]s as JSON text frames. The query parameter
 * [DEVICE_PARAMETER] names the device, as it registered for push.
 */
fun Route.notificationRoutes(notifications: NotificationService) {
    authenticate {
        // A client that offers the subprotocol must get it back, or the browser drops the connection.
        webSocket("/notifications", protocol = NOTIFICATIONS_PROTOCOL) { listen(notifications) }
        webSocket("/notifications") { listen(notifications) }
    }
}

private suspend fun DefaultWebSocketServerSession.listen(notifications: NotificationService) {
    val userId = call.principal<UserPrincipal>()!!.userId
    // Which device this is, so that it isn't pushed what it already shows (see NotificationService).
    val deviceId = call.request.queryParameters[DEVICE_PARAMETER]?.takeIf { it.isNotBlank() && it.length <= MAX_DEVICE_ID_LENGTH }
    notifications.register(userId, this, deviceId)
    try {
        // Keep the connection open until the client disconnects; incoming frames are ignored.
        incoming.consumeEach { }
    } finally {
        notifications.unregister(userId, this)
    }
}
