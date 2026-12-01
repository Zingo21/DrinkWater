import database.DatabaseFactory
import database.Db
import database.DrinkLogs
import database.Drinks
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import org.erbeenjoyers.drinkwater.api.DeviceRegistration
import org.erbeenjoyers.drinkwater.api.Language
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*
import push.Device
import push.PushMessage
import push.PushResult
import push.PushSender
import services.DeviceService
import services.UserService
import services.WeekSummary
import services.WeeklySummaryService
import services.weeklySummaryMessage

class WeeklySummaryServiceTest {
    private val dbFile = File.createTempFile("drinkwater-summaries", ".db")
    private val db: Db = DatabaseFactory.init("jdbc:sqlite:${dbFile.absolutePath}")
    private val users = UserService(db)
    private val devices = DeviceService(db)
    private val stockholm = TimeZone.of("Europe/Stockholm")

    private class RecordingPush(private val dead: Set<String> = emptySet()) : PushSender {
        val sent = mutableListOf<Pair<String, PushMessage>>()

        override suspend fun send(device: Device, message: PushMessage): PushResult {
            sent += device.token to message
            return if (device.token in dead) PushResult.UNREGISTERED else PushResult.SENT
        }
    }

    private val push = RecordingPush(dead = setOf("dead-phone"))
    private val summaries = WeeklySummaryService(db, devices, push)

    @AfterTest
    fun deleteDatabase() {
        dbFile.delete()
    }

    /** 2026-10-[day] at [hour]:[minute] in Stockholm. The 11th is a Sunday. */
    private fun at(day: Int, hour: Int, minute: Int = 0): Instant =
        LocalDateTime(2026, 10, day, hour, minute).toInstant(stockholm)

    private suspend fun user(name: String): Int = users.register(name, "password123").id

    private suspend fun phone(
        userId: Int,
        token: String,
        zone: String? = "Europe/Stockholm",
        language: Language = Language.English,
        weeklySummary: Boolean = true,
    ) = devices.register(userId, DeviceRegistration(token, DevicePlatform.ANDROID, null, zone, language.tag, weeklySummary))

    private suspend fun drink(userId: Int, at: Instant, amountMl: Int) = db.query {
        val water = Drinks.selectAll().first()[Drinks.id]
        DrinkLogs.insert {
            it[DrinkLogs.userId] = userId
            it[drinkId] = water
            it[timestamp] = at.toEpochMilliseconds()
            it[DrinkLogs.amountMl] = amountMl
        }
    }

    /** What was pushed in the minute up to [at]. */
    private suspend fun sentAt(at: Instant): List<Pair<String, PushMessage>> {
        push.sent.clear()
        summaries.sendDue(after = at - 1.minutes, upTo = at)
        return push.sent.toList()
    }

    /** Anna reached the default goal of 2000 ml on three days, Monday to Wednesday, and drank 1000 ml on Thursday. */
    private suspend fun annaWithAWeek(): Int {
        val anna = user("anna")
        for (day in 5..7) drink(anna, at(day, 12), 2000)
        drink(anna, at(8, 12), 1000)
        // The Sunday before is last week.
        drink(anna, at(4, 12), 3000)
        return anna
    }

    @Test
    fun `sums up Monday to Sunday at seven on Sunday evening`() = runBlocking {
        phone(annaWithAWeek(), "phone")
        assertEquals(emptyList(), sentAt(at(11, 18, 59)))
        assertEquals(listOf("phone" to weeklySummaryMessage(Language.English, WeekSummary(3, 1000))), sentAt(at(11, 19)))
        assertEquals(emptyList(), sentAt(at(11, 19, 1)))
        assertEquals(
            "You reached your goal on 3 of 7 days and drank 1000 ml a day on average.",
            weeklySummaryMessage(Language.English, WeekSummary(3, 1000)).body,
        )
    }

    @Test
    fun `follows each device's time zone and language, and stays away from who doesn't want it`() = runBlocking {
        val anna = annaWithAWeek()
        phone(anna, "stockholm")
        phone(anna, "london", zone = "Europe/London", language = Language.Swedish)
        phone(anna, "turned-off", weeklySummary = false)
        // Nothing logged all week: no row of zeros.
        phone(user("bertil"), "bertil")

        assertEquals(listOf("stockholm"), sentAt(at(11, 19)).map { it.first })
        // 19:00 in London is 20:00 in Stockholm.
        val london = sentAt(at(11, 20))
        assertEquals(listOf("london"), london.map { it.first })
        assertEquals("Du nådde målet 3 av 7 dagar och drack i snitt 1000 ml om dagen.", london.single().second.body)
    }

    @Test
    fun `forgets phones the push service no longer knows`() = runBlocking {
        val anna = annaWithAWeek()
        phone(anna, "dead-phone")
        assertEquals(listOf("dead-phone"), sentAt(at(11, 19)).map { it.first })
        assertEquals(emptyList(), devices.devices(anna))
    }

    @Test
    fun `the last summary time is the latest Sunday evening`() {
        assertEquals(at(11, 19), WeeklySummaryService.lastSummaryTime(at(11, 19), stockholm))
        assertEquals(at(4, 19), WeeklySummaryService.lastSummaryTime(at(11, 18, 59), stockholm))
        assertEquals(at(11, 19), WeeklySummaryService.lastSummaryTime(at(14, 8), stockholm))
    }
}
