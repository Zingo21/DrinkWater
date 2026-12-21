import config.AndroidAppConfig
import config.AppConfig
import config.JwtConfig
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.erbeenjoyers.drinkwater.api.AuthResponse
import org.erbeenjoyers.drinkwater.api.DEFAULT_AMOUNT_ML
import org.erbeenjoyers.drinkwater.api.DEFAULT_DAILY_GOAL_ML
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import org.erbeenjoyers.drinkwater.api.Language
import org.erbeenjoyers.drinkwater.api.drinkLabel
import org.erbeenjoyers.drinkwater.api.drinkName
import org.erbeenjoyers.drinkwater.api.describe
import org.erbeenjoyers.drinkwater.api.DrinkDto
import org.erbeenjoyers.drinkwater.api.PushData
import org.erbeenjoyers.drinkwater.api.DrinkLogRequest
import org.erbeenjoyers.drinkwater.api.FriendRequestCreate
import org.erbeenjoyers.drinkwater.api.FriendRequestCreateResponse
import org.erbeenjoyers.drinkwater.api.FriendRequestResult
import org.erbeenjoyers.drinkwater.api.FriendRequestsResponse
import org.erbeenjoyers.drinkwater.api.LeaderboardEntryDto
import org.erbeenjoyers.drinkwater.api.LoginRequest
import org.erbeenjoyers.drinkwater.api.MAX_FEEDBACK_LENGTH
import org.erbeenjoyers.drinkwater.api.MAX_FEEDBACK_PER_DAY
import org.erbeenjoyers.drinkwater.api.MAX_LOG_DELAY_DAYS
import org.erbeenjoyers.drinkwater.api.NOTIFICATIONS_PROTOCOL
import org.erbeenjoyers.drinkwater.api.Notification
import org.erbeenjoyers.drinkwater.api.NotificationChoices
import org.erbeenjoyers.drinkwater.api.RegisterRequest
import org.erbeenjoyers.drinkwater.api.ReminderSettings
import org.erbeenjoyers.drinkwater.api.UserDto
import org.erbeenjoyers.drinkwater.client.ApiError
import org.erbeenjoyers.drinkwater.client.DrinkWaterApi
import org.erbeenjoyers.drinkwater.module
import push.FcmPushSender
import push.NoPush
import push.PushMessage
import push.Device
import kotlin.test.assertNull
import push.PushResult
import push.PushSender
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ApiTest {
    /** Records what would have been pushed. Tokens in [dead] are reported as no longer registered. */
    private class RecordingPush(private val dead: Set<String> = emptySet()) : PushSender {
        val sent = Channel<Pair<String, PushMessage>>(Channel.UNLIMITED)

        override suspend fun send(device: Device, message: PushMessage): PushResult {
            sent.send(device.token to message)
            return if (device.token in dead) PushResult.UNREGISTERED else PushResult.SENT
        }

        /** Everything pushed until nothing more arrives for a moment. */
        suspend fun drain(): List<Pair<String, PushMessage>> = buildList {
            while (true) add(withTimeoutOrNull(300.milliseconds) { sent.receive() } ?: break)
        }
    }

    private fun apiTest(
        push: PushSender = NoPush,
        webAppDir: File? = null,
        version: String = AppConfig.DEV_VERSION,
        androidApp: AndroidAppConfig? = null,
        block: suspend ApplicationTestBuilder.(HttpClient) -> Unit,
    ) {
        val dbFile = File.createTempFile("drinkwater-test", ".db")
        try {
            testApplication {
                application {
                    val config = AppConfig(
                        "jdbc:sqlite:${dbFile.absolutePath}",
                        JwtConfig(secret = "test-secret"),
                        webAppDir = webAppDir,
                        version = version,
                        androidApp = androidApp,
                    )
                    module(config, push)
                }
                val client = createClient {
                    install(ContentNegotiation) { json() }
                    install(WebSockets)
                }
                block(client)
            }
        } finally {
            dbFile.delete()
        }
    }

    private suspend fun HttpClient.register(username: String, password: String = "password123"): AuthResponse {
        val response = post("/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest(username, password))
        }
        assertEquals(HttpStatusCode.Created, response.status)
        return response.body()
    }

    private suspend fun HttpClient.sendFriendRequest(token: String, username: String): HttpResponse =
        post("/friends/requests") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(FriendRequestCreate(username))
        }

    @Test
    fun `the server says which version it runs, without a login`() {
        apiTest { client -> assertEquals("dev", DrinkWaterApi("http://localhost", client).serverInfo().version) }
        apiTest(version = "main (6ce0990)") { client ->
            assertEquals("main (6ce0990)", DrinkWaterApi("http://localhost", client).serverInfo().version)
        }
    }

    @Test
    fun `register, login and fetch me`() = apiTest { client ->
        val registered = client.register("Anna")
        assertEquals("anna", registered.user.username)

        val duplicate = client.post("/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest("ANNA", "password123"))
        }
        assertEquals(HttpStatusCode.Conflict, duplicate.status)

        val wrongPassword = client.post("/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(LoginRequest("anna", "wrong-password"))
        }
        assertEquals(HttpStatusCode.Unauthorized, wrongPassword.status)

        val login = client.post("/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(LoginRequest("Anna", "password123"))
        }.body<AuthResponse>()

        val me = client.get("/me") { bearerAuth(login.token) }.body<UserDto>()
        assertEquals(registered.user, me)
    }

    @Test
    fun `the health check answers without a token`() = apiTest { client ->
        val health = client.get("/health")
        assertEquals(HttpStatusCode.OK, health.status)
        assertEquals("OK", health.bodyAsText())
        assertEquals("no-store", health.headers[HttpHeaders.CacheControl])
    }

    @Test
    fun `rejects invalid registration and missing token`() = apiTest { client ->
        val shortPassword = client.post("/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest("bertil", "short"))
        }
        assertEquals(HttpStatusCode.BadRequest, shortPassword.status)

        assertEquals(HttpStatusCode.Unauthorized, client.get("/me").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/me") { bearerAuth("not-a-token") }.status)
    }

    @Test
    fun `friend request flow`() = apiTest { client ->
        val anna = client.register("anna")
        val bertil = client.register("bertil")
        val cecilia = client.register("cecilia")

        val sent = client.sendFriendRequest(anna.token, "bertil")
        assertEquals(HttpStatusCode.Created, sent.status)
        val request = sent.body<FriendRequestCreateResponse>().request

        assertEquals(HttpStatusCode.Conflict, client.sendFriendRequest(anna.token, "bertil").status)
        assertEquals(HttpStatusCode.BadRequest, client.sendFriendRequest(anna.token, "anna").status)
        assertEquals(HttpStatusCode.NotFound, client.sendFriendRequest(anna.token, "nobody").status)

        val bertilRequests = client.get("/friends/requests") { bearerAuth(bertil.token) }.body<FriendRequestsResponse>()
        assertEquals(listOf(request), bertilRequests.incoming)
        assertTrue(bertilRequests.outgoing.isEmpty())

        // Only the recipient can accept.
        assertEquals(
            HttpStatusCode.NotFound,
            client.post("/friends/requests/${request.id}/accept") { bearerAuth(anna.token) }.status,
        )
        val accepted = client.post("/friends/requests/${request.id}/accept") { bearerAuth(bertil.token) }
        assertEquals(anna.user, accepted.body<UserDto>())

        assertEquals(listOf(bertil.user), client.get("/friends") { bearerAuth(anna.token) }.body<List<UserDto>>())
        assertEquals(listOf(anna.user), client.get("/friends") { bearerAuth(bertil.token) }.body<List<UserDto>>())

        // A request to someone who already sent you one accepts it.
        client.sendFriendRequest(cecilia.token, "anna")
        val mutual = client.sendFriendRequest(anna.token, "cecilia").body<FriendRequestCreateResponse>()
        assertEquals(FriendRequestResult.ACCEPTED, mutual.result)

        val removed = client.delete("/friends/${bertil.user.id}") { bearerAuth(anna.token) }
        assertEquals(HttpStatusCode.NoContent, removed.status)
        assertEquals(listOf(cecilia.user), client.get("/friends") { bearerAuth(anna.token) }.body<List<UserDto>>())
    }

    @Test
    fun `declining a friend request removes it`() = apiTest { client ->
        val anna = client.register("anna")
        val bertil = client.register("bertil")
        val request = client.sendFriendRequest(anna.token, "bertil").body<FriendRequestCreateResponse>().request

        val declined = client.delete("/friends/requests/${request.id}") { bearerAuth(bertil.token) }
        assertEquals(HttpStatusCode.NoContent, declined.status)

        val annaRequests = client.get("/friends/requests") { bearerAuth(anna.token) }.body<FriendRequestsResponse>()
        assertTrue(annaRequests.outgoing.isEmpty())
        assertTrue(client.get("/friends") { bearerAuth(anna.token) }.body<List<UserDto>>().isEmpty())
    }

    @Test
    fun `friends are notified when someone drinks`() = apiTest { client ->
        val anna = client.register("anna")
        val bertil = client.register("bertil")
        val request = client.sendFriendRequest(anna.token, "bertil").body<FriendRequestCreateResponse>().request
        client.post("/friends/requests/${request.id}/accept") { bearerAuth(bertil.token) }

        val water = client.get("/drinks").body<List<DrinkDto>>().first()

        client.webSocket("/notifications", request = { header(HttpHeaders.Authorization, "Bearer ${bertil.token}") }) {
            val logged = client.post("/drink") {
                bearerAuth(anna.token)
                contentType(ContentType.Application.Json)
                setBody(DrinkLogRequest(water.id))
            }
            assertEquals(HttpStatusCode.Created, logged.status)

            val frame = withTimeout(5.seconds) { incoming.receive() }
            assertIs<Frame.Text>(frame)
            val notification = Json.decodeFromString(Notification.serializer(), frame.readText())
            assertIs<Notification.FriendDrank>(notification)
            assertEquals(anna.user, notification.friend)
            assertEquals(water, notification.drink)
        }
    }

    @Test
    fun `logging a drink requires a token`() = apiTest { client ->
        val response = client.post("/drink") {
            contentType(ContentType.Application.Json)
            setBody(DrinkLogRequest(1))
        }
        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `feedback is checked and limited to a few a day`() = apiTest { client ->
        val api = DrinkWaterApi("http://localhost", client, language = Language.Swedish)
        api.register("anna", "password123")

        val blank = assertFailsWith<ApiError> { api.sendFeedback("   ") }
        assertEquals(HttpStatusCode.BadRequest, blank.status)
        assertEquals("Skriv något först", blank.message)
        val long = assertFailsWith<ApiError> { api.sendFeedback("a".repeat(MAX_FEEDBACK_LENGTH + 1)) }
        assertEquals(HttpStatusCode.BadRequest, long.status)

        repeat(MAX_FEEDBACK_PER_DAY) { api.sendFeedback("Idea $it", DevicePlatform.ANDROID, "1.2.0") }
        assertEquals(HttpStatusCode.TooManyRequests, assertFailsWith<ApiError> { api.sendFeedback("One more") }.status)

        val loggedOut = DrinkWaterApi("http://localhost", client)
        assertEquals(HttpStatusCode.Unauthorized, assertFailsWith<ApiError> { loggedOut.sendFeedback("Hi") }.status)
    }

    @Test
    fun `the shared client can register, log in and log a drink`() = apiTest { client ->
        val api = DrinkWaterApi("http://localhost", client)

        val registered = api.register("anna", "password123")
        assertEquals(registered.user, api.me())

        val water = api.drinks().first()
        val log = api.logDrink(water.id)
        assertEquals(registered.user.id, log.userId)
        assertEquals(water.id, log.drinkId)

        val wrongPassword = assertFailsWith<ApiError> { api.login("anna", "wrong-password") }
        assertEquals(HttpStatusCode.Unauthorized, wrongPassword.status)
        assertEquals("Wrong username or password", wrongPassword.message)

        api.token = null
        assertEquals(HttpStatusCode.Unauthorized, assertFailsWith<ApiError> { api.logDrink(water.id) }.status)

        assertEquals(registered.user, api.login("Anna", "password123").user)
        api.logDrink(water.id)
    }

    @Test
    fun `the shared client handles friends and live notifications`() = apiTest { client ->
        val anna = DrinkWaterApi("http://localhost", client)
        val bertil = DrinkWaterApi("http://localhost", client)
        val annaUser = anna.register("anna", "password123").user
        val bertilUser = bertil.register("bertil", "password123").user

        assertEquals(HttpStatusCode.NotFound, assertFailsWith<ApiError> { anna.sendFriendRequest("nobody") }.status)

        val sent = anna.sendFriendRequest("Bertil")
        assertEquals(FriendRequestResult.SENT, sent.result)
        assertEquals(listOf(sent.request), anna.friendRequests().outgoing)
        assertEquals(listOf(sent.request), bertil.friendRequests().incoming)

        // Declining removes it, after which a new request can be sent and accepted.
        bertil.deleteFriendRequest(sent.request.id)
        assertTrue(anna.friendRequests().outgoing.isEmpty())
        val again = anna.sendFriendRequest("bertil")
        assertEquals(annaUser, bertil.acceptFriendRequest(again.request.id))
        assertEquals(listOf(bertilUser), anna.friends())
        assertEquals(listOf(annaUser), bertil.friends())

        val water = anna.drinks().first()
        coroutineScope {
            val connected = CompletableDeferred<Unit>()
            val notification = async { bertil.notifications { connected.complete(Unit) }.first() }
            withTimeout(5.seconds) { connected.await() }
            anna.logDrink(water.id)

            val received = withTimeout(5.seconds) { notification.await() }
            assertIs<Notification.FriendDrank>(received)
            assertEquals(annaUser, received.friend)
            assertEquals(water, received.drink)
        }

        anna.removeFriend(bertilUser.id)
        assertTrue(bertil.friends().isEmpty())
    }

    @Test
    fun `amounts, history, stats and the daily goal`() = apiTest { client ->
        val anna = DrinkWaterApi("http://localhost", client)
        val bertil = DrinkWaterApi("http://localhost", client)
        val annaUser = anna.register("anna", "password123").user
        bertil.register("bertil", "password123")
        bertil.acceptFriendRequest(anna.sendFriendRequest("bertil").request.id)
        val water = anna.drinks().first()
        val zone = "Europe/Stockholm"

        val empty = anna.stats(zone)
        assertEquals(DEFAULT_DAILY_GOAL_ML, empty.goalMl)
        assertEquals(0, empty.todayMl)
        assertEquals(0, empty.streakDays)
        assertEquals(7, empty.days.size)

        assertEquals(HttpStatusCode.BadRequest, assertFailsWith<ApiError> { anna.setDailyGoal(100) }.status)
        assertEquals(800, anna.setDailyGoal(800).dailyGoalMl)

        assertEquals(HttpStatusCode.BadRequest, assertFailsWith<ApiError> { anna.logDrink(water.id, 0) }.status)
        assertEquals(HttpStatusCode.BadRequest, assertFailsWith<ApiError> { anna.logDrink(water.id, 250, "Nowhere/City") }.status)
        assertEquals(HttpStatusCode.BadRequest, assertFailsWith<ApiError> { anna.stats("Nowhere/City") }.status)

        coroutineScope {
            val connected = CompletableDeferred<Unit>()
            val reachedGoal = async {
                bertil.notifications { connected.complete(Unit) }.first { it is Notification.FriendReachedGoal }
            }
            withTimeout(5.seconds) { connected.await() }

            val first = anna.logDrink(water.id, 500, zone)
            assertEquals(500, first.amountMl)
            assertEquals(false, first.goalReached)
            // Only the drink that crosses the goal reports it.
            assertEquals(true, anna.logDrink(water.id, 330, zone).goalReached)
            assertEquals(false, anna.logDrink(water.id, timeZone = zone).goalReached)

            val notification = withTimeout(5.seconds) { reachedGoal.await() }
            assertEquals(Notification.FriendReachedGoal(annaUser, 800), notification)
        }

        val stats = anna.stats(zone)
        assertEquals(800, stats.goalMl)
        assertEquals(500 + 330 + DEFAULT_AMOUNT_ML, stats.todayMl)
        assertEquals(1, stats.streakDays)
        assertEquals(stats.todayMl, stats.days.last().totalMl)
        assertTrue(stats.days.dropLast(1).all { it.totalMl == 0 })
        assertEquals(7, stats.days.size)

        // Longer history for the month and year charts, ending today like the week.
        val year = anna.stats(zone, days = 366)
        assertEquals(366, year.days.size)
        assertEquals(stats.days, year.days.takeLast(7))
        for (days in listOf(0, 367)) {
            assertEquals(HttpStatusCode.BadRequest, assertFailsWith<ApiError> { anna.stats(zone, days = days) }.status)
        }

        val history = anna.drinkHistory()
        assertEquals(listOf(DEFAULT_AMOUNT_ML, 330, 500), history.map { it.amountMl })
        assertTrue(history.all { it.drink == water })
        assertEquals(1, anna.drinkHistory(limit = 1).size)
        assertTrue(anna.drinkHistory(to = history.last().timestamp).isEmpty())
        assertEquals(3, anna.drinkHistory(from = history.last().timestamp).size)
        assertTrue(bertil.drinkHistory().isEmpty())

        // You can only delete your own logs.
        assertEquals(HttpStatusCode.NotFound, assertFailsWith<ApiError> { bertil.deleteDrinkLog(history.first().id) }.status)
        anna.deleteDrinkLog(history.first().id)
        assertEquals(830, anna.stats(zone).todayMl)
    }

    @Test
    fun `the leaderboard ranks you and your friends by what you drank today`() = apiTest { client ->
        val anna = DrinkWaterApi("http://localhost", client)
        val bertil = DrinkWaterApi("http://localhost", client)
        val cecilia = DrinkWaterApi("http://localhost", client)
        val david = DrinkWaterApi("http://localhost", client)
        val annaUser = anna.register("anna", "password123").user
        val bertilUser = bertil.register("bertil", "password123").user
        val ceciliaUser = cecilia.register("cecilia", "password123").user
        val davidUser = david.register("david", "password123").user
        bertil.acceptFriendRequest(anna.sendFriendRequest("bertil").request.id)
        cecilia.acceptFriendRequest(anna.sendFriendRequest("cecilia").request.id)
        // A request that hasn't been accepted doesn't put anyone on the board.
        anna.sendFriendRequest("david")
        val water = anna.drinks().first()
        val zone = "Europe/Stockholm"

        assertEquals(listOf(LeaderboardEntryDto(davidUser, 0, DEFAULT_DAILY_GOAL_ML, 0)), david.leaderboard(zone))

        bertil.setDailyGoal(500)
        bertil.logDrink(water.id, 600, zone)
        anna.logDrink(water.id, 400, zone)
        anna.logDrink(water.id, 500, zone)
        david.logDrink(water.id, 5_000, zone)

        assertEquals(
            listOf(
                // Today is part of this week, whichever day it is.
                LeaderboardEntryDto(annaUser, 900, DEFAULT_DAILY_GOAL_ML, 0, weekMl = 900, weekGoalDays = 0),
                LeaderboardEntryDto(bertilUser, 600, 500, 1, weekMl = 600, weekGoalDays = 1),
                LeaderboardEntryDto(ceciliaUser, 0, DEFAULT_DAILY_GOAL_ML, 0),
            ),
            anna.leaderboard(zone),
        )
        // Bertil and Cecilia aren't friends with each other.
        assertEquals(listOf(annaUser, bertilUser), bertil.leaderboard(zone).map { it.user })
        assertEquals(HttpStatusCode.BadRequest, assertFailsWith<ApiError> { anna.leaderboard("Nowhere/City") }.status)
    }

    @Test
    fun `nudging a friend`() = apiTest { client ->
        val anna = DrinkWaterApi("http://localhost", client)
        val bertil = DrinkWaterApi("http://localhost", client)
        val cecilia = DrinkWaterApi("http://localhost", client)
        val annaUser = anna.register("anna", "password123").user
        val bertilUser = bertil.register("bertil", "password123").user
        val ceciliaUser = cecilia.register("cecilia", "password123").user
        bertil.acceptFriendRequest(anna.sendFriendRequest("bertil").request.id)

        // Only friends can be nudged.
        assertEquals(HttpStatusCode.NotFound, assertFailsWith<ApiError> { anna.nudge(ceciliaUser.id) }.status)
        assertEquals(HttpStatusCode.NotFound, assertFailsWith<ApiError> { anna.nudge(annaUser.id) }.status)

        coroutineScope {
            val connected = CompletableDeferred<Unit>()
            val notification = async { bertil.notifications { connected.complete(Unit) }.first() }
            withTimeout(5.seconds) { connected.await() }
            anna.nudge(bertilUser.id)

            assertEquals(Notification.Nudge(annaUser), withTimeout(5.seconds) { notification.await() })
        }

        // Not again right away, but the cooldown is per direction.
        assertEquals(HttpStatusCode.TooManyRequests, assertFailsWith<ApiError> { anna.nudge(bertilUser.id) }.status)
        bertil.nudge(annaUser.id)
    }

    @Test
    fun `a friend's drink is pushed with what the Cheers button needs to an app that shows its pushes itself`() {
        val push = RecordingPush()
        apiTest(push) { client ->
            val anna = DrinkWaterApi("http://localhost", client)
            val bertil = DrinkWaterApi("http://localhost", client)
            val annaUser = anna.register("anna", "password123").user
            bertil.register("bertil", "password123")
            bertil.acceptFriendRequest(anna.sendFriendRequest("bertil").request.id)
            bertil.registerDevice("new-phone", DevicePlatform.ANDROID, appShowsPush = true)
            push.drain()

            val log = anna.logDrink(anna.drinks().first().id)
            val message = push.drain().single().second
            assertEquals(
                mapOf(PushData.FRIEND_ID to "${annaUser.id}", PushData.FRIEND_NAME to "anna", PushData.LOG_ID to "${log.id}"),
                message.data,
            )
            val request = FcmPushSender.fcmRequest(Device("new-phone", DevicePlatform.ANDROID, appShowsPush = true), message)
            assertEquals("${log.id}", request["message"]!!.jsonObject["data"]!!.jsonObject[PushData.LOG_ID]!!.jsonPrimitive.content)
            assertEquals(null, request["message"]!!.jsonObject["notification"], "the app shows it, not Firebase")

            // An older app gets it as before, shown by Firebase.
            val older = FcmPushSender.fcmRequest(Device("old-phone", DevicePlatform.ANDROID), message)
            assertEquals(message.body, older["message"]!!.jsonObject["notification"]!!.jsonObject["body"]!!.jsonPrimitive.content)
            assertEquals(null, older["message"]!!.jsonObject["data"])
        }
    }

    @Test
    fun `raising a glass to a friend's drink`() = apiTest { client ->
        val anna = DrinkWaterApi("http://localhost", client)
        val bertil = DrinkWaterApi("http://localhost", client)
        val cecilia = DrinkWaterApi("http://localhost", client)
        val annaUser = anna.register("anna", "password123").user
        val bertilUser = bertil.register("bertil", "password123").user
        cecilia.register("cecilia", "password123")
        bertil.acceptFriendRequest(anna.sendFriendRequest("bertil").request.id)
        val water = anna.drinks().first()

        coroutineScope {
            val connected = CompletableDeferred<Unit>()
            val received = async { bertil.notifications { connected.complete(Unit) }.first() }
            withTimeout(5.seconds) { connected.await() }
            val log = anna.logDrink(water.id, 330)

            // Bertil hears of it with the log, which is what he raises his glass to.
            val drank = withTimeout(5.seconds) { received.await() }
            assertIs<Notification.FriendDrank>(drank)
            assertEquals(log.id, drank.logId)
            assertEquals("Skål! anna drack 330 ml vatten", drank.describe(Language.Swedish))
        }

        val log = anna.drinkHistory().single()
        coroutineScope {
            val connected = CompletableDeferred<Unit>()
            val received = async { anna.notifications { connected.complete(Unit) }.first() }
            withTimeout(5.seconds) { connected.await() }
            bertil.cheers(annaUser.id, log.id)

            val cheers = withTimeout(5.seconds) { received.await() }
            assertEquals(Notification.Cheers(bertilUser, water, 330), cheers)
            assertEquals("bertil skålar för dina 330 ml vatten", cheers.describe(Language.Swedish))
        }

        // Once per drink, only for friends, only the friend's own drinks.
        assertEquals(HttpStatusCode.Conflict, assertFailsWith<ApiError> { bertil.cheers(annaUser.id, log.id) }.status)
        assertEquals(HttpStatusCode.NotFound, assertFailsWith<ApiError> { cecilia.cheers(annaUser.id, log.id) }.status)
        val own = bertil.logDrink(water.id)
        assertEquals(HttpStatusCode.NotFound, assertFailsWith<ApiError> { bertil.cheers(annaUser.id, own.id) }.status)
        assertEquals(HttpStatusCode.NotFound, assertFailsWith<ApiError> { anna.cheers(annaUser.id, log.id) }.status)

        // A drink from yesterday is past toasting.
        val old = anna.logDrink(water.id, loggedAt = System.currentTimeMillis() - 25.hours.inWholeMilliseconds)
        assertEquals(HttpStatusCode.NotFound, assertFailsWith<ApiError> { bertil.cheers(annaUser.id, old.id) }.status)
    }

    @Test
    fun `a drink sent later keeps its time, is logged once and isn't news for friends`() {
        val push = RecordingPush()
        apiTest(push) { client ->
            val anna = DrinkWaterApi("http://localhost", client)
            val bertil = DrinkWaterApi("http://localhost", client)
            anna.register("anna", "password123")
            bertil.register("bertil", "password123")
            bertil.acceptFriendRequest(anna.sendFriendRequest("bertil").request.id)
            bertil.registerDevice("phone", DevicePlatform.ANDROID)
            push.drain()
            val water = anna.drinks().first()

            // Drunk on the train two hours ago, sent now that the phone is back online.
            val drunkAt = System.currentTimeMillis() - 2.hours.inWholeMilliseconds
            val log = anna.logDrink(water.id, 330, loggedAt = drunkAt, clientId = "train")
            assertEquals(drunkAt, log.timestamp)
            assertTrue(push.drain().isEmpty(), "two hours later it is no news")

            // The answer got lost and the app sends it again: the same log, still once.
            assertEquals(log.id, anna.logDrink(water.id, 330, loggedAt = drunkAt, clientId = "train").id)
            assertEquals(listOf(log.id), anna.drinkHistory().map { it.id })

            // Another user's app may well come up with the same id.
            bertil.logDrink(water.id, 250, loggedAt = drunkAt, clientId = "train")
            assertEquals(1, bertil.drinkHistory().size)

            // Sent right away, it is news as before, and a clock a little ahead counts as now.
            val ahead = anna.logDrink(water.id, 250, loggedAt = System.currentTimeMillis() + 60_000, clientId = "ahead")
            assertTrue(ahead.timestamp <= System.currentTimeMillis())
            assertEquals(listOf("Cheers! anna drank 250 ml water"), push.drain().map { it.second.body })

            val tooOld = System.currentTimeMillis() - (MAX_LOG_DELAY_DAYS + 1).days.inWholeMilliseconds
            assertEquals(HttpStatusCode.BadRequest, assertFailsWith<ApiError> { anna.logDrink(water.id, loggedAt = tooOld) }.status)
            assertEquals(HttpStatusCode.BadRequest, assertFailsWith<ApiError> { anna.logDrink(water.id, clientId = "x".repeat(65)) }.status)
        }
    }

    @Test
    fun `a seven day streak tells friends and counts as the best streak`() {
        val push = RecordingPush()
        apiTest(push) { client ->
            val anna = DrinkWaterApi("http://localhost", client)
            val bertil = DrinkWaterApi("http://localhost", client)
            anna.register("anna", "password123")
            bertil.register("bertil", "password123")
            bertil.acceptFriendRequest(anna.sendFriendRequest("bertil").request.id)
            bertil.registerDevice("phone", DevicePlatform.ANDROID)
            val water = anna.drinks().first()

            // The last six days, sent late: no news for friends, and no streak to celebrate on a day that is over.
            val now = System.currentTimeMillis()
            for (daysAgo in 6 downTo 1) {
                val log = anna.logDrink(water.id, DEFAULT_DAILY_GOAL_ML, "UTC", loggedAt = now - daysAgo.days.inWholeMilliseconds)
                assertEquals(0, log.streakDays)
            }
            push.drain()

            val today = anna.logDrink(water.id, DEFAULT_DAILY_GOAL_ML, "UTC")
            assertEquals(true, today.goalReached)
            assertEquals(7, today.streakDays)
            assertTrue("anna has reached their goal 7 days in a row" in push.drain().map { it.second.body })
            assertEquals(7, anna.stats("UTC").bestStreakDays)

            // Taken back, the streak is gone but the badge stays: the best streak is kept on the server.
            anna.deleteDrinkLog(today.id)
            val stats = anna.stats("UTC")
            assertEquals(6, stats.streakDays)
            assertEquals(7, stats.bestStreakDays)
        }
    }

    @Test
    fun `a device with the app open isn't pushed to, the user's other devices are`() {
        val push = RecordingPush()
        apiTest(push) { client ->
            val phone = DrinkWaterApi("http://localhost", client).apply { deviceId = "phone" }
            val computer = DrinkWaterApi("http://localhost", client).apply { deviceId = "computer" }
            val older = DrinkWaterApi("http://localhost", client)
            val bertil = DrinkWaterApi("http://localhost", client)
            val anna = phone.register("anna", "password123")
            computer.token = phone.token
            older.token = phone.token
            bertil.register("bertil", "password123")
            bertil.acceptFriendRequest(phone.sendFriendRequest("bertil").request.id)
            phone.registerDevice("phone-token", DevicePlatform.ANDROID)
            computer.registerDevice("computer-token", DevicePlatform.ANDROID)
            push.drain()

            coroutineScope {
                // The app stays open on the computer for all of this.
                val connected = CompletableDeferred<Unit>()
                val received = Channel<Notification>(Channel.UNLIMITED)
                val listening = launch { computer.notifications { connected.complete(Unit) }.collect { received.send(it) } }
                withTimeout(5.seconds) { connected.await() }

                bertil.nudge(anna.user.id)
                // The computer shows it in the app; the phone in the pocket gets the push.
                assertIs<Notification.Nudge>(withTimeout(5.seconds) { received.receive() })
                assertEquals(listOf("phone-token"), push.drain().map { it.first })

                // A device registered by an older app, without an id, can't be told apart from the computer.
                older.registerDevice("older-token", DevicePlatform.ANDROID)
                bertil.logDrink(bertil.drinks().first().id)
                assertIs<Notification.FriendDrank>(withTimeout(5.seconds) { received.receive() })
                assertEquals(listOf("phone-token"), push.drain().map { it.first })
                listening.cancel()
            }
        }
    }

    @Test
    fun `a device only gets pushed the kinds of notification it wants`() {
        val push = RecordingPush()
        apiTest(push) { client ->
            val anna = DrinkWaterApi("http://localhost", client).apply { deviceId = "phone" }
            val bertil = DrinkWaterApi("http://localhost", client)
            val annaUser = anna.register("anna", "password123").user
            bertil.register("bertil", "password123")
            bertil.acceptFriendRequest(anna.sendFriendRequest("bertil").request.id)
            anna.registerDevice("phone-token", DevicePlatform.ANDROID, choices = NotificationChoices(friendDrinks = false))
            push.drain()

            bertil.logDrink(bertil.drinks().first().id)
            assertTrue(push.drain().isEmpty(), "Anna turned friends' drinks off")
            bertil.nudge(annaUser.id)
            assertEquals(listOf("bertil nudged you: time for a drink of water"), push.drain().map { it.second.body })

            // Registering again with the choices changed takes effect.
            anna.registerDevice("phone-token", DevicePlatform.ANDROID)
            bertil.logDrink(bertil.drinks().first().id, 300)
            assertEquals(listOf("Cheers! bertil drank 300 ml water"), push.drain().map { it.second.body })
        }
    }

    @Test
    fun `sending the same friend request again doesn't notify again`() {
        val push = RecordingPush()
        apiTest(push) { client ->
            val anna = DrinkWaterApi("http://localhost", client)
            val bertil = DrinkWaterApi("http://localhost", client)
            val cecilia = DrinkWaterApi("http://localhost", client)
            anna.register("anna", "password123")
            bertil.register("bertil", "password123")
            cecilia.register("cecilia", "password123")
            bertil.registerDevice("phone", DevicePlatform.ANDROID)

            val first = anna.sendFriendRequest("bertil").request
            assertEquals(listOf("anna sent you a friend request"), push.drain().map { it.second.body })

            // Cancelled by Anna, or declined by Bertil, and sent again: it's there, but quietly.
            anna.deleteFriendRequest(first.id)
            val second = anna.sendFriendRequest("bertil").request
            bertil.deleteFriendRequest(second.id)
            val third = anna.sendFriendRequest("bertil").request
            assertTrue(push.drain().isEmpty())
            assertEquals(listOf(third.id), bertil.friendRequests().incoming.map { it.id })

            // Someone else's request still notifies.
            cecilia.sendFriendRequest("bertil")
            assertEquals(listOf("cecilia sent you a friend request"), push.drain().map { it.second.body })
        }
    }

    @Test
    fun `an app in Swedish gets the server's messages and its pushes in Swedish`() {
        val push = RecordingPush()
        apiTest(push) { client ->
            val anna = DrinkWaterApi("http://localhost", client, Language.Swedish)
            val bertil = DrinkWaterApi("http://localhost", client)
            anna.register("anna", "password123")
            bertil.register("bertil", "password123")
            anna.registerDevice("phone", DevicePlatform.ANDROID)

            assertEquals("Fel lösenord", assertFailsWith<ApiError> { anna.deleteAccount("wrong-password") }.message)
            assertEquals("Wrong password", assertFailsWith<ApiError> { bertil.deleteAccount("wrong-password") }.message)

            bertil.sendFriendRequest("anna")
            assertEquals(listOf("bertil skickade en vänförfrågan till dig"), push.drain().map { it.second.body })
        }
    }

    @Test
    fun `the language is the first one asked for that DrinkWater speaks`() {
        assertEquals(Language.Swedish, Language.fromAcceptLanguage("sv-SE,sv;q=0.9,en;q=0.8"))
        assertEquals(Language.Swedish, Language.fromAcceptLanguage("de-DE, sv;q=0.5"))
        assertEquals(Language.English, Language.fromAcceptLanguage("en-GB,sv;q=0.9"))
        assertEquals(Language.English, Language.fromAcceptLanguage("de"))
        assertEquals(Language.English, Language.fromAcceptLanguage(null))
        assertEquals(Language.Swedish, Language.of("sv_SE"))
        assertEquals("vatten", drinkName("Vatten", Language.Swedish))
        assertEquals("water", drinkName("Vatten", Language.English))
        assertEquals("Lemonad", drinkName("Lemonad", Language.English))
        assertEquals("coffee", drinkName("Kaffe", Language.English))
        assertEquals("Kolsyrat vatten", drinkLabel("Kolsyrat vatten", Language.Swedish))
        assertEquals("Sparkling water", drinkLabel("Kolsyrat vatten", Language.English))
    }

    @Test
    fun `opening someone's invite link makes you friends at once`() {
        val push = RecordingPush()
        apiTest(push) { client ->
            val anna = DrinkWaterApi("http://localhost", client)
            val bertil = DrinkWaterApi("http://localhost", client)
            val cecilia = DrinkWaterApi("http://localhost", client)
            val david = DrinkWaterApi("http://localhost", client)
            val annaUser = anna.register("anna", "password123").user
            val bertilUser = bertil.register("bertil", "password123").user
            cecilia.register("cecilia", "password123")
            val davidUser = david.register("david", "password123").user
            anna.registerDevice("phone", DevicePlatform.ANDROID)

            // The same code until it is replaced.
            val code = anna.invite().code
            assertEquals(code, anna.invite().code)

            assertEquals(annaUser, bertil.acceptInvite(code))
            assertEquals(listOf(bertilUser), anna.friends())
            assertEquals(listOf(annaUser), bertil.friends())
            assertEquals(listOf("bertil used your invite and is now your friend"), push.drain().map { it.second.body })

            // Opening it again changes nothing and tells nobody.
            assertEquals(annaUser, bertil.acceptInvite(code))
            assertTrue(push.drain().isEmpty())
            assertEquals(HttpStatusCode.BadRequest, assertFailsWith<ApiError> { anna.acceptInvite(code) }.status)

            // A pending request between the two, either way, is settled by the invite.
            david.sendFriendRequest("anna")
            assertEquals(annaUser, david.acceptInvite(code))
            assertEquals(setOf(bertilUser, davidUser), anna.friends().toSet())
            assertTrue(anna.friendRequests().incoming.isEmpty())

            // A new link retires the old one.
            val newCode = anna.resetInvite().code
            assertTrue(newCode != code)
            assertEquals(HttpStatusCode.NotFound, assertFailsWith<ApiError> { cecilia.acceptInvite(code) }.status)
            assertEquals(HttpStatusCode.NotFound, assertFailsWith<ApiError> { cecilia.acceptInvite("../../me") }.status)
            assertEquals(annaUser, cecilia.acceptInvite(newCode))

            val stranger = DrinkWaterApi("http://localhost", client)
            assertEquals(HttpStatusCode.Unauthorized, assertFailsWith<ApiError> { stranger.acceptInvite(newCode) }.status)
        }
    }

    @Test
    fun `users without the app open get a push instead`() {
        val push = RecordingPush(dead = setOf("old-phone"))
        apiTest(push) { client ->
            val anna = DrinkWaterApi("http://localhost", client)
            val bertil = DrinkWaterApi("http://localhost", client)
            anna.register("anna", "password123")
            val bertilUser = bertil.register("bertil", "password123").user
            bertil.acceptFriendRequest(anna.sendFriendRequest("bertil").request.id)
            // Anna has no registered device, so accepting her request pushed nothing.
            assertTrue(push.drain().isEmpty())

            bertil.registerDevice("phone", DevicePlatform.ANDROID)
            bertil.registerDevice("phone", DevicePlatform.ANDROID)
            bertil.registerDevice("old-phone", DevicePlatform.IOS)
            assertEquals(HttpStatusCode.BadRequest, assertFailsWith<ApiError> { bertil.registerDevice(" ", DevicePlatform.IOS) }.status)

            val water = anna.drinks().first()
            anna.logDrink(water.id, 330)
            val pushed = push.drain()
            assertEquals(setOf("phone", "old-phone"), pushed.map { it.first }.toSet())
            assertEquals(2, pushed.size)
            assertTrue(pushed.all { it.second.body == "Cheers! anna drank 330 ml water" })

            // The token FCM reported as gone has been forgotten.
            anna.nudge(bertilUser.id)
            assertEquals(listOf("phone" to "anna nudged you: time for a drink of water"), push.drain().map { it.first to it.second.body })

            // With the app open the notification arrives live and nothing is pushed.
            coroutineScope {
                val connected = CompletableDeferred<Unit>()
                val live = async { bertil.notifications { connected.complete(Unit) }.first() }
                withTimeout(5.seconds) { connected.await() }
                anna.logDrink(water.id)
                assertIs<Notification.FriendDrank>(withTimeout(5.seconds) { live.await() })
            }
            assertTrue(push.drain().isEmpty())

            // A device that logs in as someone else stops getting the previous user's pushes.
            anna.registerDevice("phone", DevicePlatform.ANDROID)
            anna.logDrink(water.id)
            assertTrue(push.drain().isEmpty())

            // And unregistering, as on log-out, stops them altogether.
            bertil.nudge(anna.me().id)
            assertEquals(listOf("phone"), push.drain().map { it.first })
            anna.unregisterDevice("phone")
            bertil.logDrink(water.id)
            assertTrue(push.drain().isEmpty())
        }
    }

    @Test
    fun `changing the password logs out other devices`() = apiTest { client ->
        val phone = DrinkWaterApi("http://localhost", client)
        val tablet = DrinkWaterApi("http://localhost", client)
        val user = phone.register("anna", "password123").user
        tablet.login("anna", "password123")

        val wrong = assertFailsWith<ApiError> { phone.changePassword("not-my-password", "new-password1") }
        assertEquals(HttpStatusCode.Forbidden, wrong.status)
        val tooShort = assertFailsWith<ApiError> { phone.changePassword("password123", "short") }
        assertEquals(HttpStatusCode.BadRequest, tooShort.status)

        val oldToken = phone.token
        assertEquals(user, phone.changePassword("password123", "new-password1").user)
        assertTrue(phone.token != oldToken)

        // The device that changed it carries on with its new token; the other one has to log in again.
        assertEquals(user, phone.me())
        assertEquals(HttpStatusCode.Unauthorized, assertFailsWith<ApiError> { tablet.me() }.status)

        assertEquals(HttpStatusCode.Unauthorized, assertFailsWith<ApiError> { tablet.login("anna", "password123") }.status)
        tablet.login("anna", "new-password1")
        assertEquals(user, tablet.me())
    }

    @Test
    fun `a used session is refreshed, a revoked one is not`() = apiTest { client ->
        val phone = DrinkWaterApi("http://localhost", client)
        val user = phone.register("anna", "password123").user
        assertEquals(user, phone.refreshToken().user)
        assertEquals(user, phone.me())

        val tablet = DrinkWaterApi("http://localhost", client)
        tablet.login("anna", "password123")
        phone.changePassword("password123", "new-password1")
        assertEquals(HttpStatusCode.Unauthorized, assertFailsWith<ApiError> { tablet.refreshToken() }.status)
    }

    @Test
    fun `logging out other devices ends their sessions, connections and pushes`() {
        val push = RecordingPush()
        apiTest(push = push) { client ->
            val phone = DrinkWaterApi("http://localhost", client)
            val tablet = DrinkWaterApi("http://localhost", client)
            val bertil = DrinkWaterApi("http://localhost", client)
            val anna = phone.register("anna", "password123").user
            tablet.login("anna", "password123")
            bertil.register("bertil", "password123")
            bertil.acceptFriendRequest(phone.sendFriendRequest("bertil").request.id)
            phone.registerDevice("phone", DevicePlatform.ANDROID)
            tablet.registerDevice("tablet", DevicePlatform.ANDROID)
            push.drain()

            coroutineScope {
                val connected = CompletableDeferred<Unit>()
                val tabletLive = async { tablet.notifications { connected.complete(Unit) }.toList() }
                withTimeout(5.seconds) { connected.await() }

                assertEquals(anna, phone.logOutOtherDevices(keepDevice = "phone").user)
                // The server closed the tablet's connection, so its flow ends.
                withTimeout(5.seconds) { tabletLive.await() }
            }

            assertEquals(anna, phone.me())
            assertEquals(HttpStatusCode.Unauthorized, assertFailsWith<ApiError> { tablet.me() }.status)
            assertEquals(HttpStatusCode.Unauthorized, assertFailsWith<ApiError> { tablet.refreshToken() }.status)

            // Only the device that stayed logged in still gets pushes.
            bertil.nudge(anna.id)
            assertEquals(listOf("phone"), push.drain().map { it.first })

            // The password is unchanged.
            tablet.login("anna", "password123")
            assertEquals(anna, tablet.me())
        }
    }

    @Test
    fun `deleting the account removes the user and their friendships`() = apiTest { client ->
        val anna = DrinkWaterApi("http://localhost", client)
        val bertil = DrinkWaterApi("http://localhost", client)
        anna.register("anna", "password123")
        val bertilUser = bertil.register("bertil", "password123").user
        bertil.acceptFriendRequest(anna.sendFriendRequest("bertil").request.id)
        anna.logDrink(anna.drinks().first().id)
        val annaToken = anna.token

        val wrong = assertFailsWith<ApiError> { anna.deleteAccount("wrong-password") }
        assertEquals(HttpStatusCode.Forbidden, wrong.status)

        anna.deleteAccount("password123")

        assertTrue(bertil.friends().isEmpty())
        assertEquals(listOf(bertilUser), bertil.leaderboard().map { it.user })
        assertEquals(HttpStatusCode.NotFound, assertFailsWith<ApiError> { bertil.sendFriendRequest("anna") }.status)

        anna.token = annaToken
        assertEquals(HttpStatusCode.Unauthorized, assertFailsWith<ApiError> { anna.me() }.status)
        assertEquals(HttpStatusCode.Unauthorized, assertFailsWith<ApiError> { anna.login("anna", "password123") }.status)

        // The username is free again.
        anna.register("anna", "password456")
    }

    @Test
    fun `browsers can send the token as a WebSocket subprotocol`() = apiTest { client ->
        val anna = DrinkWaterApi("http://localhost", client)
        anna.register("anna", "password123")
        val bertil = client.register("bertil")
        anna.acceptFriendRequest(
            client.post("/friends/requests") {
                bearerAuth(bertil.token)
                contentType(ContentType.Application.Json)
                setBody(FriendRequestCreate("anna"))
            }.body<FriendRequestCreateResponse>().request.id,
        )

        // What a browser sends: no Authorization header, the token as the second subprotocol.
        client.webSocket("/notifications", request = {
            header(HttpHeaders.SecWebSocketProtocol, "$NOTIFICATIONS_PROTOCOL, ${bertil.token}")
        }) {
            assertEquals(NOTIFICATIONS_PROTOCOL, call.response.headers[HttpHeaders.SecWebSocketProtocol])
            anna.logDrink(anna.drinks().first().id)
            val frame = withTimeout(5.seconds) { incoming.receive() }
            assertIs<Frame.Text>(frame)
            assertIs<Notification.FriendDrank>(Json.decodeFromString(Notification.serializer(), frame.readText()))
        }

        val rejected = runCatching {
            client.webSocket("/notifications", request = {
                header(HttpHeaders.SecWebSocketProtocol, "$NOTIFICATIONS_PROTOCOL, not-a-token")
            }) { incoming.receive() }
        }
        assertTrue(rejected.isFailure)
    }

    @Test
    fun `the web app is served next to the API`() {
        val dir = createTempDirectory("drinkwater-web").toFile()
        File(dir, "index.html").writeText("<!doctype html><title>DrinkWater</title>")
        File(dir, "composeApp.js").writeText("// app")
        File(dir, "0c7a3ff214d646587a58.wasm").writeBytes(byteArrayOf(0, 97, 115, 109))
        try {
            apiTest(webAppDir = dir) { client ->
                val index = client.get("/")
                assertEquals(HttpStatusCode.OK, index.status)
                assertTrue(index.bodyAsText().contains("<title>DrinkWater</title>"))
                assertEquals("no-cache", index.headers[HttpHeaders.CacheControl])

                val wasm = client.get("/0c7a3ff214d646587a58.wasm")
                assertEquals(ContentType("application", "wasm"), wasm.contentType()?.withoutParameters())
                assertTrue(wasm.headers[HttpHeaders.CacheControl]!!.contains("max-age=31536000"))
                assertEquals("no-cache", client.get("/composeApp.js").headers[HttpHeaders.CacheControl])

                // Invite links open the web app, which reads the code from the fragment.
                val invite = client.get("/invite")
                assertEquals(HttpStatusCode.OK, invite.status)
                assertTrue(invite.bodyAsText().contains("<title>DrinkWater</title>"))
                assertEquals("no-cache", invite.headers[HttpHeaders.CacheControl])

                // The API is unaffected.
                assertEquals("OK", client.get("/health").bodyAsText())
                assertEquals(HttpStatusCode.NotFound, client.get("/missing.js").status)
                assertEquals("Vatten", client.get("/drinks").body<List<DrinkDto>>().first().name)
                assertEquals(HttpStatusCode.Unauthorized, client.get("/me").status)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `the server vouches for the Android app only when told its signing certificate`() {
        apiTest { client ->
            assertEquals(HttpStatusCode.NotFound, client.get("/.well-known/assetlinks.json").status)
        }
        val fingerprint = (1..32).joinToString(":") { "%02X".format(it) }
        apiTest(androidApp = AndroidAppConfig(listOf(fingerprint))) { client ->
            val response = client.get("/.well-known/assetlinks.json")
            assertEquals(ContentType.Application.Json, response.contentType()?.withoutParameters())
            val target = Json.parseToJsonElement(response.bodyAsText()).jsonArray.single().jsonObject["target"]!!.jsonObject
            assertEquals("org.erbeenjoyers.drinkwater", target["package_name"]!!.jsonPrimitive.content)
            assertEquals(listOf(fingerprint), target["sha256_cert_fingerprints"]!!.jsonArray.map { it.jsonPrimitive.content })
        }
        assertFailsWith<IllegalArgumentException> { AndroidAppConfig(listOf("AB:CD")) }
    }

    @Test
    fun `the fingerprint a release image carries is used unless the host sets one`() {
        val built = (1..32).joinToString(":") { "%02X".format(it) }
        val own = (32 downTo 1).joinToString(":") { "%02x".format(it) }
        fun config(vararg env: Pair<String, String>) = AndroidAppConfig.fromEnvironment(mapOf(*env)::get)

        assertNull(config())
        assertEquals(listOf(built), config(AndroidAppConfig.BUILT_IN_ENV to built)?.certFingerprints)
        // compose.yaml passes ANDROID_APP_CERT_SHA256 on even when .env has none, as an empty value.
        assertEquals(listOf(built), config("ANDROID_APP_CERT_SHA256" to "", AndroidAppConfig.BUILT_IN_ENV to built)?.certFingerprints)
        assertEquals(listOf(own.uppercase()), config("ANDROID_APP_CERT_SHA256" to own, AndroidAppConfig.BUILT_IN_ENV to built)?.certFingerprints)
    }

    @Test
    fun `password checks are rate limited per client`() = apiTest { client ->
        val api = DrinkWaterApi("http://localhost", client)
        api.register("anna", "password123")
        repeat(9) { assertFailsWith<ApiError> { api.login("anna", "wrong-password") } }

        // The eleventh attempt within a minute is refused, even with the right password.
        val limited = assertFailsWith<ApiError> { api.login("anna", "password123") }
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        // Routes that don't check a password are not limited.
        assertEquals("anna", api.me().username)
    }

    @Test
    fun `browsers register web push subscriptions`() {
        val webPush = object : PushSender {
            override val webPushKey = "BKey"
            override suspend fun send(device: Device, message: PushMessage) = PushResult.SENT
        }
        apiTest { client ->
            val api = DrinkWaterApi("http://localhost", client)
            assertNull(api.webPushKey(), "web push is off without a subject")
        }
        apiTest(push = webPush) { client ->
            val api = DrinkWaterApi("http://localhost", client)
            assertEquals("BKey", api.webPushKey())
            api.register("anna", "password123")

            val subscription = """{"endpoint":"https://web.push.apple.com/QGuQyavXut","expirationTime":null,""" +
                """"keys":{"p256dh":"BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA_0QTpQtUbVlUls0VJXg7A8u-Ts1XbjhazAkj7I99e8QcYP7DkM",""" +
                """"auth":"tBHItJI5svbpez7KI4CCXg"}}"""
            api.registerDevice(subscription, DevicePlatform.WEB)
            api.registerDevice(subscription, DevicePlatform.WEB, ReminderSettings(enabled = true), "Europe/Stockholm")
            listOf(
                ReminderSettings(enabled = true, startHour = 20, endHour = 8) to "Europe/Stockholm",
                ReminderSettings(enabled = true, intervalMinutes = 0) to "Europe/Stockholm",
                ReminderSettings(enabled = true) to "Mars/Olympus_Mons",
            ).forEach { (reminders, zone) ->
                val invalid = assertFailsWith<ApiError> { api.registerDevice(subscription, DevicePlatform.WEB, reminders, zone) }
                assertEquals(HttpStatusCode.BadRequest, invalid.status)
            }
            api.unregisterDevice(subscription)

            val elsewhere = subscription.replace("web.push.apple.com", "example.com")
            val rejected = assertFailsWith<ApiError> { api.registerDevice(elsewhere, DevicePlatform.WEB) }
            assertEquals(HttpStatusCode.BadRequest, rejected.status)
        }
    }
}
