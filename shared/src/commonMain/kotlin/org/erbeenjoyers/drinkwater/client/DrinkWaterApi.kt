package org.erbeenjoyers.drinkwater.client

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.plugin
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSecure
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.erbeenjoyers.drinkwater.api.AuthResponse
import org.erbeenjoyers.drinkwater.api.NOTIFICATIONS_PROTOCOL
import org.erbeenjoyers.drinkwater.api.ChangePasswordRequest
import org.erbeenjoyers.drinkwater.api.DeleteAccountRequest
import org.erbeenjoyers.drinkwater.api.DEFAULT_AMOUNT_ML
import org.erbeenjoyers.drinkwater.api.DEVICE_PARAMETER
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import org.erbeenjoyers.drinkwater.api.DeviceRegistration
import org.erbeenjoyers.drinkwater.api.FeedbackRequest
import org.erbeenjoyers.drinkwater.api.MAX_FEEDBACK_PER_DAY
import org.erbeenjoyers.drinkwater.api.InviteAcceptRequest
import org.erbeenjoyers.drinkwater.api.InviteDto
import org.erbeenjoyers.drinkwater.api.ReminderSettings
import org.erbeenjoyers.drinkwater.api.ServerInfo
import org.erbeenjoyers.drinkwater.api.DrinkDto
import org.erbeenjoyers.drinkwater.api.DrinkLogDto
import org.erbeenjoyers.drinkwater.api.DrinkLogEntryDto
import org.erbeenjoyers.drinkwater.api.DrinkLogRequest
import org.erbeenjoyers.drinkwater.api.ErrorResponse
import org.erbeenjoyers.drinkwater.api.FriendRequestCreate
import org.erbeenjoyers.drinkwater.api.FriendRequestCreateResponse
import org.erbeenjoyers.drinkwater.api.FriendRequestsResponse
import org.erbeenjoyers.drinkwater.api.GoalDto
import org.erbeenjoyers.drinkwater.api.LeaderboardEntryDto
import org.erbeenjoyers.drinkwater.api.Language
import org.erbeenjoyers.drinkwater.api.LogOutOthersRequest
import org.erbeenjoyers.drinkwater.api.LoginRequest
import org.erbeenjoyers.drinkwater.api.Notification
import org.erbeenjoyers.drinkwater.api.NotificationChoices
import org.erbeenjoyers.drinkwater.api.RegisterRequest
import org.erbeenjoyers.drinkwater.api.StatsDto
import org.erbeenjoyers.drinkwater.api.UserDto
import org.erbeenjoyers.drinkwater.api.WebPushKeyDto

/** The server answered with an error status. [message] is the server's own description of what went wrong. */
class ApiError(val status: HttpStatusCode, override val message: String) : Exception(message)

/**
 * The server couldn't be reached. Thrown instead of what the HTTP engine throws when that isn't an [Exception]: in the
 * browser a failed fetch is a [kotlin.Error], which callers catching [Exception] for "no network" would miss.
 */
class ServerUnreachable(cause: Throwable) : Exception("Could not reach the server", cause)

/**
 * Client for the DrinkWater server. Calls throw [ApiError] when the server rejects the request,
 * and when it can't be reached an [Exception]: the engine's own, or [ServerUnreachable].
 *
 * [baseUrl] is the server root, e.g. `http://10.0.2.2:8080`. By default the HTTP engine on the
 * classpath is used (OkHttp on Android, Darwin on iOS).
 */
class DrinkWaterApi(
    baseUrl: String,
    httpClient: HttpClient = HttpClient(),
    /** The app's language, sent as `Accept-Language` so that the server's error messages are in it too. */
    private val language: Language? = null,
) {
    /** Sent as `Authorization: Bearer <token>`. Set by [register] and [login]; restore it yourself after a restart. */
    var token: String? = null

    /** This device's id, see [DeviceRegistration.deviceId], sent by [registerDevice] and [notifications]. */
    var deviceId: String? = null

    private val json = Json { ignoreUnknownKeys = true }

    private val notificationsBase = URLBuilder(baseUrl).apply {
        protocol = if (protocol.isSecure()) URLProtocol.WSS else URLProtocol.WS
        appendPathSegments("notifications")
    }.buildString()

    /** Asked for each time, since [deviceId] can be set after the client was made. */
    private val notificationsUrl: String
        get() = URLBuilder(notificationsBase).apply { deviceId?.let { parameters.append(DEVICE_PARAMETER, it) } }.buildString()

    private val client = httpClient.config {
        expectSuccess = false
        install(ContentNegotiation) {
            json(json)
        }
        install(WebSockets)
        defaultRequest {
            url(baseUrl)
            language?.let { header(HttpHeaders.AcceptLanguage, it.tag) }
        }
    }

    init {
        client.plugin(HttpSend).intercept { request ->
            try {
                execute(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw e
            } catch (e: Throwable) {
                throw ServerUnreachable(e)
            }
        }
    }

    suspend fun register(username: String, password: String): AuthResponse =
        client.post("/auth/register") { jsonBody(RegisterRequest(username, password)) }
            .result<AuthResponse>()
            .also { token = it.token }

    suspend fun login(username: String, password: String): AuthResponse =
        client.post("/auth/login") { jsonBody(LoginRequest(username, password)) }
            .result<AuthResponse>()
            .also { token = it.token }

    suspend fun me(): UserDto = client.get("/me") { authorize() }.result()

    /**
     * Changes the password and switches to the new token the server answers with; every other
     * device is logged out, and [keepDevice] is this device's push token as for [logOutOtherDevices]. Fails with 403
     * if [currentPassword] is wrong.
     */
    suspend fun changePassword(currentPassword: String, newPassword: String, keepDevice: String? = null): AuthResponse =
        client.put("/me/password") {
            authorize()
            jsonBody(ChangePasswordRequest(currentPassword, newPassword, keepDevice))
        }.result<AuthResponse>()
            .also { token = it.token }

    /**
     * Swaps the token for a fresh one, so a session lasts as long as it is used. Fails with 401 if the token has
     * already expired or been revoked.
     */
    suspend fun refreshToken(): AuthResponse {
        val sent = token
        val response = client.post("/auth/refresh") { authorize() }.result<AuthResponse>()
        // A password change answered meanwhile has the newer token; this one may already be revoked.
        if (token == sent) token = response.token
        return response
    }

    /**
     * Logs out every other device and switches to the new token the server answers with. [keepDevice] is this
     * device's push token, which keeps getting pushes; the others stop.
     */
    suspend fun logOutOtherDevices(keepDevice: String? = null): AuthResponse =
        client.post("/me/logout-others") {
            authorize()
            jsonBody(LogOutOthersRequest(keepDevice))
        }.result<AuthResponse>()
            .also { token = it.token }

    /** Deletes the account and everything in it. Fails with 403 if [password] is wrong. */
    suspend fun deleteAccount(password: String) {
        client.delete("/me") {
            authorize()
            jsonBody(DeleteAccountRequest(password))
        }.result<Unit>()
        token = null
    }

    suspend fun drinks(): List<DrinkDto> = client.get("/drinks").result()

    /**
     * Logs a drink for the logged-in user; the server notifies their friends. [timeZone] is the
     * user's IANA time zone, which decides what counts as "today" for the daily goal. [loggedAt] and [clientId] are
     * for a drink sent later than it was drunk, see [DrinkLogRequest].
     */
    suspend fun logDrink(
        drinkId: Int,
        amountMl: Int = DEFAULT_AMOUNT_ML,
        timeZone: String? = null,
        loggedAt: Long? = null,
        clientId: String? = null,
    ): DrinkLogDto =
        client.post("/drink") {
            authorize()
            jsonBody(DrinkLogRequest(drinkId, amountMl, timeZone, loggedAt, clientId))
        }.result()

    /** The logged-in user's own logs, newest first. [from] is inclusive and [to] exclusive, in epoch milliseconds. */
    suspend fun drinkHistory(from: Long? = null, to: Long? = null, limit: Int? = null): List<DrinkLogEntryDto> =
        client.get("/me/drinks") {
            authorize()
            parameter("from", from)
            parameter("to", to)
            parameter("limit", limit)
        }.result()

    suspend fun deleteDrinkLog(logId: Int) {
        client.delete("/me/drinks/$logId") { authorize() }.result<Unit>()
    }

    /** Today's total, the streak and the last week, with days as they fall in [timeZone] (UTC if null). */
    /** [days] of daily totals in [StatsDto.days], 7 when null; the server takes up to 366. */
    suspend fun stats(timeZone: String? = null, days: Int? = null): StatsDto =
        client.get("/me/stats") {
            authorize()
            parameter("tz", timeZone)
            parameter("days", days)
        }.result()

    suspend fun setDailyGoal(dailyGoalMl: Int): GoalDto =
        client.put("/me/goal") {
            authorize()
            jsonBody(GoalDto(dailyGoalMl))
        }.result()

    suspend fun friends(): List<UserDto> = client.get("/friends") { authorize() }.result()

    /**
     * The logged-in user and their friends, whoever has drunk the most today first. Days are
     * drawn in [timeZone] for everyone (UTC if null).
     */
    suspend fun leaderboard(timeZone: String? = null): List<LeaderboardEntryDto> =
        client.get("/friends/leaderboard") {
            authorize()
            parameter("tz", timeZone)
        }.result()

    suspend fun removeFriend(friendId: Int) {
        client.delete("/friends/$friendId") { authorize() }.result<Unit>()
    }

    /** Reminds a friend to drink. Fails with 429 if you nudged them a moment ago. */
    suspend fun nudge(friendId: Int) {
        client.post("/friends/$friendId/nudge") { authorize() }.result<Unit>()
    }

    /** Toasts a friend's drink, the log in [Notification.FriendDrank.logId]. Fails with 409 if you already did. */
    suspend fun cheers(friendId: Int, logId: Int) {
        client.post("/friends/$friendId/drinks/$logId/cheers") { authorize() }.result<Unit>()
    }

    suspend fun friendRequests(): FriendRequestsResponse = client.get("/friends/requests") { authorize() }.result()

    /** Sends a friend request to [username]. If they already sent one to you, it is accepted instead. */
    suspend fun sendFriendRequest(username: String): FriendRequestCreateResponse =
        client.post("/friends/requests") {
            authorize()
            jsonBody(FriendRequestCreate(username))
        }.result()

    /** Accepts an incoming request and returns the new friend. */
    suspend fun acceptFriendRequest(requestId: Int): UserDto =
        client.post("/friends/requests/$requestId/accept") { authorize() }.result()

    /** The logged-in user's invite, made on first use. */
    suspend fun invite(): InviteDto = client.get("/me/invite") { authorize() }.result()

    /** Replaces the invite, so links shared until now stop working. */
    suspend fun resetInvite(): InviteDto = client.post("/me/invite/reset") { authorize() }.result()

    /** Becomes friends with whoever's invite [code] is, without a request; returns them. */
    suspend fun acceptInvite(code: String): UserDto =
        client.post("/friends/invite") {
            authorize()
            jsonBody(InviteAcceptRequest(code))
        }.result()

    /** Declines an incoming request or cancels an outgoing one. */
    suspend fun deleteFriendRequest(requestId: Int) {
        client.delete("/friends/requests/$requestId") { authorize() }.result<Unit>()
    }

    /** Sends an idea or a problem to whoever runs the server. Fails with 429 after [MAX_FEEDBACK_PER_DAY] in a day. */
    suspend fun sendFeedback(text: String, platform: DevicePlatform? = null, appVersion: String? = null) {
        client.post("/me/feedback") {
            authorize()
            jsonBody(FeedbackRequest(text, platform, appVersion))
        }.result<Unit>()
    }

    /** The key browsers subscribe to web push with, or null if the server has web push turned off. */
    suspend fun webPushKey(): String? {
        val response = client.get("/push/web-key")
        if (response.status == HttpStatusCode.NotFound) return null
        return response.result<WebPushKeyDto>().publicKey
    }

    /** Which version the server runs. Needs no login; servers older than this endpoint answer 404, an [ApiError]. */
    suspend fun serverInfo(): ServerInfo = client.get("/version").result()

    /**
     * Makes this device get the logged-in user's push notifications. [deviceToken] comes from Firebase Cloud
     * Messaging, or for [DevicePlatform.WEB] is the browser's push subscription as JSON. With [reminders] the
     * server also pushes the device's drink reminders. [choices] say which notifications it wants, the summary of the
     * week on Sunday evenings among them, see [DeviceRegistration].
     */
    suspend fun registerDevice(
        deviceToken: String,
        platform: DevicePlatform,
        reminders: ReminderSettings? = null,
        timeZone: String? = null,
        choices: NotificationChoices = NotificationChoices(),
        appShowsPush: Boolean = false,
    ) {
        client.put("/me/devices") {
            authorize()
            jsonBody(
                DeviceRegistration(
                    deviceToken,
                    platform,
                    reminders,
                    timeZone,
                    language?.tag,
                    weeklySummary = choices.weeklySummary,
                    deviceId = deviceId,
                    friendDrinks = choices.friendDrinks,
                    friendGoals = choices.friendGoals,
                    nudges = choices.nudges,
                    appShowsPush = appShowsPush,
                ),
            )
        }.result<Unit>()
    }

    /**
     * Stops push notifications to this device. [authToken] lets a log-out finish this call
     * after [token] has already been cleared.
     */
    suspend fun unregisterDevice(deviceToken: String, authToken: String? = token) {
        client.delete("/me/devices/${deviceToken.encodeURLPathPart()}") {
            authToken?.let { bearerAuth(it) }
        }.result<Unit>()
    }

    /**
     * Live notifications for the logged-in user. Collecting opens a WebSocket and [onConnected] is called
     * once it is up. The flow completes when the server closes the connection and fails if the
     * connection can't be made or breaks, so collect it again to reconnect.
     */
    fun notifications(onConnected: () -> Unit = {}): Flow<Notification> = channelFlow {
        try {
            listen(onConnected)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw e
        } catch (e: Throwable) {
            // A WebSocket the browser couldn't open or lost, see [ServerUnreachable].
            throw ServerUnreachable(e)
        }
    }

    private suspend fun ProducerScope<Notification>.listen(onConnected: () -> Unit) {
        client.webSocket(
            notificationsUrl,
            request = {
                authorize()
                // For browsers, which drop the Authorization header; see NOTIFICATIONS_PROTOCOL. One value per
                // subprotocol: the browser engine passes each value to the WebSocket as a protocol of its own.
                token?.let { headers.appendAll(HttpHeaders.SecWebSocketProtocol, listOf(NOTIFICATIONS_PROTOCOL, it)) }
            },
        ) {
            onConnected()
            for (frame in incoming) {
                if (frame !is Frame.Text) continue
                val notification = try {
                    json.decodeFromString(Notification.serializer(), frame.readText())
                } catch (e: SerializationException) {
                    // A kind of notification this version of the app doesn't know about yet.
                    continue
                }
                send(notification)
            }
        }
    }

    fun close() {
        client.close()
    }

    private fun HttpRequestBuilder.authorize() {
        token?.let { bearerAuth(it) }
    }

    private inline fun <reified T> HttpRequestBuilder.jsonBody(body: T) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend inline fun <reified T> HttpResponse.result(): T {
        if (status.isSuccess()) return body()
        val message = try {
            body<ErrorResponse>().error
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not one of our own error bodies, e.g. a proxy's HTML error page.
            status.description
        }
        throw ApiError(status, message)
    }
}
