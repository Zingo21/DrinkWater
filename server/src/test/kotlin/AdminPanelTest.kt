import admin.adminModule
import config.AdminConfig
import database.DatabaseFactory
import database.DrinkLogs
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.io.File
import java.net.URLDecoder
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import org.erbeenjoyers.drinkwater.api.FeedbackRequest
import org.jetbrains.exposed.v1.jdbc.*
import push.NoPush
import services.AdminService
import services.DeviceService
import services.FeedbackService
import services.NotificationService
import services.UserService

class AdminPanelTest {
    private val dbFile = File.createTempFile("drinkwater-admin", ".db")
    private val db = DatabaseFactory.init("jdbc:sqlite:${dbFile.absolutePath}")
    private val users = UserService(db)
    private val scope = CoroutineScope(Dispatchers.Default)
    private val notifications = NotificationService(Json, DeviceService(db), NoPush, scope)
    private val feedback = FeedbackService(db, serverVersion = "1.2.0")

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        dbFile.delete()
    }

    private fun panelTest(
        issueRepository: String? = null,
        block: suspend ApplicationTestBuilder.(HttpClient) -> Unit,
    ) = testApplication {
        application {
            val config = AdminConfig(8090, setOf(ADMIN), issueRepository = issueRepository)
            adminModule(config, AdminService(db), users, notifications, feedback)
        }
        block(createClient { followRedirects = false })
    }

    /** What `tailscale serve` passes on for [login]; [fromPanel] adds what a browser sends when a form is posted from the panel. */
    private suspend fun HttpClient.asAdmin(path: String, post: Boolean = false, login: String = ADMIN, fromPanel: Boolean = true): HttpResponse {
        val build: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {
            header("Tailscale-User-Login", login)
            if (fromPanel) header("Sec-Fetch-Site", "same-origin")
        }
        return if (post) post(path, build) else get(path, build)
    }

    @Test
    fun `only allowed people in the tailnet get in`() = panelTest { client ->
        val noIdentity = client.get("/")
        assertEquals(HttpStatusCode.Forbidden, noIdentity.status)
        assertTrue("through Tailscale" in noIdentity.bodyAsText())

        val funnel = client.get("/") {
            header("Tailscale-User-Login", ADMIN)
            header("Tailscale-Funnel-Request", "?1")
        }
        assertEquals(HttpStatusCode.Forbidden, funnel.status)

        val stranger = client.asAdmin("/", login = "someone@example.com")
        assertEquals(HttpStatusCode.Forbidden, stranger.status)
        assertTrue("someone@example.com may not use the admin panel" in stranger.bodyAsText())

        val admin = client.asAdmin("/")
        assertEquals(HttpStatusCode.OK, admin.status)
        assertEquals("DENY", admin.headers["X-Frame-Options"])
        assertEquals("no-store", admin.headers[HttpHeaders.CacheControl])
    }

    @Test
    fun `lists users with their activity`() = panelTest { client ->
        val anna = users.register("anna", "password123")
        users.register("bertil", "password123")
        db.query {
            DrinkLogs.insert {
                it[userId] = anna.id
                it[drinkId] = 1
                it[timestamp] = System.currentTimeMillis()
                it[amountMl] = 330
            }
        }

        val page = client.asAdmin("/").bodyAsText()
        assertTrue("anna" in page && "bertil" in page)
        assertTrue("never" in page, "bertil has not logged a drink")
        assertTrue(Regex("""<span class="value">330</span>\s*<span class="label">ml last 24 hours""").containsMatchIn(page))
        assertTrue("Signed in through Tailscale as $ADMIN" in page)
    }

    @Test
    fun `resets a password only from the panel's own form`() = panelTest { client ->
        val anna = users.register("anna", "password123")
        assertEquals(HttpStatusCode.OK, client.asAdmin("/users/${anna.id}/reset-password").status)

        val crossSite = client.asAdmin("/users/${anna.id}/reset-password", post = true, fromPanel = false)
        assertEquals(HttpStatusCode.Forbidden, crossSite.status)
        assertEquals(anna, users.authenticate("anna", "password123"))
        val versionBefore = users.tokenVersion(anna.id)!!

        val reset = client.asAdmin("/users/${anna.id}/reset-password", post = true)
        assertEquals(HttpStatusCode.OK, reset.status)
        val password = Regex("""<code class="password">([a-z0-9-]+)</code>""").find(reset.bodyAsText())?.groupValues?.get(1)
        assertNotNull(password)
        assertEquals(anna, users.authenticate("anna", password))
        assertEquals(versionBefore + 1, users.tokenVersion(anna.id))
    }

    @Test
    fun `deletes a user only from the panel's own form`() = panelTest { client ->
        val anna = users.register("anna", "password123")
        assertEquals(HttpStatusCode.OK, client.asAdmin("/users/${anna.id}/delete").status)

        val crossSite = client.post("/users/${anna.id}/delete") {
            header("Tailscale-User-Login", ADMIN)
            header("Sec-Fetch-Site", "cross-site")
        }
        assertEquals(HttpStatusCode.Forbidden, crossSite.status)
        assertNotNull(users.findById(anna.id))

        val deleted = client.asAdmin("/users/${anna.id}/delete", post = true)
        assertEquals(HttpStatusCode.Found, deleted.status)
        assertEquals("/?deleted=anna", deleted.headers[HttpHeaders.Location])
        assertNull(users.findById(anna.id))
        assertTrue("Deleted anna." in client.asAdmin("/?deleted=anna").bodyAsText())

        assertEquals(HttpStatusCode.NotFound, client.asAdmin("/users/${anna.id}/delete").status)
        assertFalse("anna</strong>" in client.asAdmin("/").bodyAsText())
    }

    @Test
    fun `shows feedback, which can be marked done and deleted`() = panelTest { client ->
        val anna = users.register("anna", "password123")
        val bertil = users.register("bertil", "password123")
        feedback.submit(anna.id, FeedbackRequest("  A dark <b>mode</b>\nfor the widget  ", DevicePlatform.ANDROID, "1.1.2"), now = 1_000)
        feedback.submit(bertil.id, FeedbackRequest("Bigger glasses", DevicePlatform.WEB), now = 2_000)
        assertTrue("· 2 new" in client.asAdmin("/").bodyAsText())

        val page = client.asAdmin("/feedback").bodyAsText()
        // Escaped, trimmed, and newest first.
        assertTrue("A dark &lt;b&gt;mode&lt;/b&gt;\nfor the widget</p>" in page)
        assertTrue(page.indexOf("Bigger glasses") < page.indexOf("A dark"))
        assertTrue("Android app 1.1.2" in page && "web app 1.2.0" in page)

        val (annas, bertils) = feedback.all().sortedBy { it.createdAt }
        assertEquals(HttpStatusCode.Forbidden, client.asAdmin("/feedback/${annas.id}/done", post = true, fromPanel = false).status)
        val done = client.asAdmin("/feedback/${annas.id}/done", post = true)
        assertEquals(HttpStatusCode.Found, done.status)
        assertEquals("/feedback", done.headers[HttpHeaders.Location])
        assertTrue("· 1 new" in client.asAdmin("/").bodyAsText())
        assertTrue(Regex("""<h2>Done</h2>\s*<div class="feedback done">""").containsMatchIn(client.asAdmin("/feedback").bodyAsText()))

        client.asAdmin("/feedback/${annas.id}/reopen", post = true)
        assertEquals(2, feedback.newCount())

        client.asAdmin("/feedback/${bertils.id}/delete", post = true)
        assertEquals(listOf(annas.id), feedback.all().map { it.id })
        assertEquals(HttpStatusCode.NotFound, client.asAdmin("/feedback/${bertils.id}/done", post = true).status)

        // An account's feedback goes with it.
        users.deleteUser(anna.id)
        assertEquals(emptyList(), feedback.all())
        assertTrue("nothing new" in client.asAdmin("/").bodyAsText())
    }

    @Test
    fun `feedback opens a filled-in GitHub issue without the sender's name`() = panelTest(issueRepository = "owner/repo") { client ->
        val anna = users.register("anna", "password123")
        val idea = "A widget that shows my friends, so that I can see who is ahead of me without opening the app at all\nAnd dark"
        feedback.submit(anna.id, FeedbackRequest(idea, DevicePlatform.ANDROID, "1.2.0"))

        val page = client.asAdmin("/feedback").bodyAsText()
        val link = Regex("""<a href="([^"]+)" target="_blank" class="button" rel="noopener noreferrer">Create issue</a>""")
            .find(page)?.groupValues?.get(1)?.replace("&amp;", "&")
        assertNotNull(link)
        assertTrue(link.startsWith("https://github.com/owner/repo/issues/new?"))
        val query = link.substringAfter('?').split('&').associate {
            val (key, value) = it.split('=')
            key to URLDecoder.decode(value, Charsets.UTF_8)
        }
        assertEquals("A widget that shows my friends, so that I can see who is ahead of me without…", query["title"])
        assertEquals("$idea\n\n---\nSent from the Android app 1.2.0 with Suggest an idea.", query["body"])
        assertFalse("%2B" in link || "+" in link, "spaces are %20")
        assertFalse("anna" in link)
    }

    @Test
    fun `without a repository there is no issue button`() = panelTest { client ->
        feedback.submit(users.register("anna", "password123").id, FeedbackRequest("Bigger glasses"))
        assertFalse("Create issue" in client.asAdmin("/feedback").bodyAsText())
    }

    @Test
    fun `the issue repository comes from the environment or the image, and must be owner and name`() {
        fun repository(vararg env: Pair<String, String>) = AdminConfig.issueRepositoryFromEnvironment { env.toMap()[it] }
        assertNull(repository())
        assertEquals("Zingo21/DrinkWater", repository(AdminConfig.BUILT_IN_ISSUE_REPOSITORY_ENV to "Zingo21/DrinkWater"))
        // compose.yaml passes an empty value when .env has none.
        assertEquals(
            "Zingo21/DrinkWater",
            repository("FEEDBACK_GITHUB_REPO" to "", AdminConfig.BUILT_IN_ISSUE_REPOSITORY_ENV to "Zingo21/DrinkWater"),
        )
        assertEquals("me/fork", repository("FEEDBACK_GITHUB_REPO" to " me/fork ", AdminConfig.BUILT_IN_ISSUE_REPOSITORY_ENV to "Zingo21/DrinkWater"))
        assertFailsWith<IllegalArgumentException> { repository("FEEDBACK_GITHUB_REPO" to "evil.example/../x?y") }
        assertFailsWith<IllegalArgumentException> { repository("FEEDBACK_GITHUB_REPO" to "https://github.com/a/b") }
    }

    private companion object {
        const val ADMIN = "admin@example.com"
    }
}
