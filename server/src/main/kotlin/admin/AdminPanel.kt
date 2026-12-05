package admin

import auth.temporaryPassword
import config.AdminConfig
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.html.respondHtml
import io.ktor.server.netty.Netty
import io.ktor.server.response.header
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.html.BODY
import kotlinx.html.ButtonType
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.TR
import kotlinx.html.a
import kotlinx.html.body
import kotlinx.html.button
import kotlinx.html.code
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.head
import kotlinx.html.meta
import kotlinx.html.p
import kotlinx.html.span
import kotlinx.html.strong
import kotlinx.html.style
import kotlinx.html.table
import kotlinx.html.tbody
import kotlinx.html.td
import kotlinx.html.th
import kotlinx.html.thead
import kotlinx.html.title
import kotlinx.html.tr
import kotlinx.html.unsafe
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import org.slf4j.LoggerFactory
import services.AdminService
import services.FeedbackEntry
import services.FeedbackService
import services.NotificationService
import services.UserService
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Set by `tailscale serve` for people in the tailnet; spoofed copies are removed before it proxies the request. */
private const val TAILSCALE_LOGIN = "Tailscale-User-Login"

/** Set by Tailscale on requests that come in from the internet through Funnel. */
private const val TAILSCALE_FUNNEL = "Tailscale-Funnel-Request"

private val log = LoggerFactory.getLogger("admin")
private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

/**
 * The admin panel: a separate server that only the machine itself can reach, and `tailscale serve` makes
 * reachable inside the tailnet. It has no login of its own: Tailscale says who is asking, and only [AdminConfig.allowedLogins]
 * get in.
 */
fun Application.adminModule(
    config: AdminConfig,
    admin: AdminService,
    users: UserService,
    notifications: NotificationService,
    feedback: FeedbackService,
) {
    install(TailscaleAccess) {
        allowedLogins = config.allowedLogins
    }

    routing {
        get("/") {
            val overview = admin.overview()
            val all = admin.users()
            val newFeedback = feedback.newCount()
            call.respondHtml {
                page("DrinkWater admin") {
                    h1 { +"DrinkWater admin" }
                    call.request.queryParameters["deleted"]?.let { p("notice") { +"Deleted $it." } }
                    div("stats") {
                        stat(overview.users, "users")
                        stat(overview.activeLast7Days, "active last 7 days")
                        stat(overview.drinksLast24Hours, "drinks last 24 hours")
                        stat(overview.mlLast24Hours, "ml last 24 hours")
                    }
                    p {
                        a("/feedback") { +"Feedback" }
                        +if (newFeedback == 0) " · nothing new" else " · $newFeedback new"
                    }
                    h2 { +"Users" }
                    table {
                        thead {
                            tr {
                                th { +"Username" }
                                th { +"Joined" }
                                th { +"Last drink" }
                                th { +"Drinks, 7 days" }
                                th { +"Friends" }
                                th { }
                            }
                        }
                        tbody {
                            all.forEach { user ->
                                tr {
                                    td { strong { +user.username } }
                                    labelled("Joined", formatTime(user.createdAt))
                                    labelled("Last drink", user.lastDrinkAt?.let(::formatTime) ?: "never")
                                    labelled("Drinks, 7 days", user.drinksLast7Days.toString())
                                    labelled("Friends", user.friends.toString())
                                    td("actions") {
                                        a("/users/${user.id}/reset-password") { +"Reset password" }
                                        +" · "
                                        a("/users/${user.id}/delete", classes = "danger") { +"Delete" }
                                    }
                                }
                            }
                        }
                    }
                    if (all.isEmpty()) p { +"Nobody has signed up yet." }
                    p("whoami") { +"Signed in through Tailscale as ${call.adminLogin}." }
                }
            }
        }

        get("/feedback") {
            val (open, done) = feedback.all().partition { !it.done }
            call.respondHtml {
                page("Feedback") {
                    p { a("/") { +"← Users" } }
                    h1 { +"Feedback" }
                    if (open.isEmpty()) p { +"Nothing new. Ideas and problems sent from the app show up here." }
                    if (open.isNotEmpty() && config.issueRepository != null) {
                        p("hint") {
                            +"Create issue opens a new issue in ${config.issueRepository}, filled in for you to check: it is public, so the sender's name is left out."
                        }
                    }
                    open.forEach { feedbackCard(it, config.issueRepository) }
                    if (done.isNotEmpty()) {
                        h2 { +"Done" }
                        done.forEach { feedbackCard(it, config.issueRepository) }
                    }
                }
            }
        }

        post("/feedback/{id}/done") { call.changeFeedback { feedback.setDone(it, done = true) } }
        post("/feedback/{id}/reopen") { call.changeFeedback { feedback.setDone(it, done = false) } }
        post("/feedback/{id}/delete") {
            call.changeFeedback { id ->
                feedback.delete(id).also { if (it) log.info("{} deleted feedback {}", call.adminLogin, id) }
            }
        }

        get("/users/{id}/reset-password") {
            val user = users.findById(call.userId()) ?: return@get call.notFound()
            call.respondHtml {
                page("Reset password") {
                    h1 { +"Reset ${user.username}'s password?" }
                    p { +"They get a new, random password and are logged out on all their devices." }
                    form("/users/${user.id}/reset-password", method = FormMethod.post) {
                        button(type = ButtonType.submit) { +"Reset password" }
                        +" "
                        a("/") { +"Cancel" }
                    }
                }
            }
        }

        post("/users/{id}/reset-password") {
            val user = users.findById(call.userId()) ?: return@post call.notFound()
            val password = temporaryPassword()
            users.resetPassword(user.username, password)
            log.info("{} reset the password of {}", call.adminLogin, user.username)
            call.respondHtml {
                page("Password reset") {
                    h1 { +"New password for ${user.username}" }
                    p { code("password") { +password } }
                    p { +"Send it to them. They can pick their own under the account menu once they have logged in." }
                    p { +"It isn't shown again." }
                    a("/") { +"Back to users" }
                }
            }
        }

        get("/users/{id}/delete") {
            val user = users.findById(call.userId()) ?: return@get call.notFound()
            call.respondHtml {
                page("Delete user") {
                    h1 { +"Delete ${user.username}?" }
                    p { +"This deletes their account, drink history and friendships. It can't be undone." }
                    form("/users/${user.id}/delete", method = FormMethod.post) {
                        button(type = ButtonType.submit, classes = "danger") { +"Delete ${user.username}" }
                        +" "
                        a("/") { +"Cancel" }
                    }
                }
            }
        }

        post("/users/{id}/delete") {
            val user = users.findById(call.userId()) ?: return@post call.notFound()
            users.deleteUser(user.id)
            notifications.disconnect(user.id)
            log.info("{} deleted the user {}", call.adminLogin, user.username)
            call.respondRedirect("/?deleted=${user.username}")
        }
    }
}

class TailscaleAccessConfig {
    var allowedLogins: Set<String> = emptySet()
}

/**
 * Lets in only people in the tailnet named in [TailscaleAccessConfig.allowedLogins]. It also refuses changes
 * (POST) that don't come from the panel's own pages: the browser of someone signed in would otherwise send
 * a form from any other site too, since being in the tailnet is all it takes.
 */
private val TailscaleAccess = createApplicationPlugin("TailscaleAccess", ::TailscaleAccessConfig) {
    val allowed = pluginConfig.allowedLogins
    onCall { call ->
        with(call.response) {
            header("Cache-Control", "no-store")
            header("X-Frame-Options", "DENY")
            header("Referrer-Policy", "no-referrer")
            header(
                "Content-Security-Policy",
                "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'",
            )
        }
        val login = call.request.headers[TAILSCALE_LOGIN]
        val refusal = when {
            call.request.headers[TAILSCALE_FUNNEL] != null -> "The admin panel is not available from the internet."
            login == null -> "Open the admin panel through Tailscale (tailscale serve)."
            login !in allowed -> "$login may not use the admin panel."
            call.request.local.method == HttpMethod.Post && call.request.headers["Sec-Fetch-Site"] != "same-origin" ->
                "Changes can only be made from the admin panel's own pages."
            else -> null
        }
        if (refusal != null) {
            log.warn("Refused {} {} for {}: {}", call.request.local.method.value, call.request.local.uri, login, refusal)
            call.respondHtml(HttpStatusCode.Forbidden) {
                page("Not allowed") {
                    h1 { +"Not allowed" }
                    p { +refusal }
                }
            }
        }
    }
}

private val ApplicationCall.adminLogin: String get() = request.headers[TAILSCALE_LOGIN].orEmpty()

private fun RoutingCall.userId(): Int = parameters["id"]?.toIntOrNull() ?: -1

/** Runs [change] on the feedback in the path, then goes back to the list; 404 if there is no such feedback. */
private suspend fun RoutingCall.changeFeedback(change: suspend (id: Int) -> Boolean) {
    val id = parameters["id"]?.toIntOrNull()
    if (id == null || !change(id)) {
        respondHtml(HttpStatusCode.NotFound) {
            page("Not found") {
                h1 { +"No such feedback" }
                a("/feedback") { +"Back to feedback" }
            }
        }
        return
    }
    respondRedirect("/feedback")
}

private fun FlowContent.feedbackCard(entry: FeedbackEntry, issueRepository: String?) {
    div(if (entry.done) "feedback done" else "feedback") {
        p("meta") {
            strong { +entry.username }
            +" · ${formatTime(entry.createdAt)} · ${entry.source()}"
        }
        // kotlinx.html escapes it; the CSS keeps the writer's line breaks.
        p("text") { +entry.text }
        div("actions") {
            if (issueRepository != null) {
                a(githubIssueUrl(issueRepository, entry), target = "_blank", classes = "button") {
                    attributes["rel"] = "noopener noreferrer"
                    +"Create issue"
                }
            }
            if (entry.done) {
                postButton("/feedback/${entry.id}/reopen", "Mark as new")
            } else {
                postButton("/feedback/${entry.id}/done", "Mark as done")
            }
            postButton("/feedback/${entry.id}/delete", "Delete", danger = true)
        }
    }
}

/**
 * GitHub's page for a new issue in [repository], filled in with [entry]: its first line as the title and all of it as
 * the body, with the app it came from. Without the sender's name, since the issue is public.
 */
internal fun githubIssueUrl(repository: String, entry: FeedbackEntry): String {
    val firstLine = entry.text.lineSequence().first().trim()
    val title = if (firstLine.length <= ISSUE_TITLE_LENGTH) firstLine else shortened(firstLine)
    val body = "${entry.text}\n\n---\nSent from the ${entry.source()} with Suggest an idea."
    return "https://github.com/$repository/issues/new?title=${title.urlEncoded()}&body=${body.urlEncoded()}"
}

private const val ISSUE_TITLE_LENGTH = 80

/** [line] cut to fit [ISSUE_TITLE_LENGTH] with an ellipsis, between words unless one word takes most of it. */
private fun shortened(line: String): String {
    val cut = line.take(ISSUE_TITLE_LENGTH)
    val atWord = cut.substringBeforeLast(' ', missingDelimiterValue = "").trimEnd()
    return (if (atWord.length >= ISSUE_TITLE_LENGTH / 2) atWord else cut.dropLast(1)) + "…"
}

// Spaces as %20 rather than URLEncoder's +, which only form decoding reads as a space.
private fun String.urlEncoded(): String = URLEncoder.encode(this, Charsets.UTF_8).replace("+", "%20")

/** Which app it came from: the web app is part of the server, so its version is the server's. */
internal fun FeedbackEntry.source(): String = when (platform) {
    DevicePlatform.ANDROID -> "Android app ${appVersion ?: ""}".trim()
    DevicePlatform.IOS -> "iOS app ${appVersion ?: ""}".trim()
    DevicePlatform.WEB -> "web app $serverVersion"
    null -> "server $serverVersion"
}

private fun FlowContent.postButton(action: String, label: String, danger: Boolean = false) {
    form(action, method = FormMethod.post) {
        button(type = ButtonType.submit, classes = if (danger) "danger secondary" else "secondary") { +label }
    }
}

private suspend fun RoutingCall.notFound() {
    respondHtml(HttpStatusCode.NotFound) {
        page("Not found") {
            h1 { +"No such user" }
            a("/") { +"Back to users" }
        }
    }
}

/** A cell that names its column, which narrow screens show in front of it since they hide the header row. */
private fun TR.labelled(label: String, value: String) {
    td {
        attributes["data-label"] = label
        +value
    }
}

private fun formatTime(epochMillis: Long): String = timeFormat.format(Instant.ofEpochMilli(epochMillis))

private fun FlowContent.stat(value: Int, label: String) {
    div("stat") {
        span("value") { +value.toString() }
        span("label") { +label }
    }
}

private fun kotlinx.html.HTML.page(title: String, content: BODY.() -> Unit) {
    head {
        meta(charset = "utf-8")
        meta(name = "viewport", content = "width=device-width, initial-scale=1")
        title { +title }
        style {
            unsafe {
                +"""
                /* The app's palette (Theme.kt), light or dark after the device's setting like the app's default. */
                :root {
                    color-scheme: light dark;
                    --background: #EEF3F5; --surface: #FFFFFF; --text: #0F2E3A; --muted: #5A6F78; --line: #D5E0E5;
                    --water: #1A73C9; --on-water: #FFFFFF; --danger: #C0303C; --on-danger: #FFFFFF;
                    --notice: #DDF1E2; --shallow: #D3E7F6;
                }
                @media (prefers-color-scheme: dark) {
                    :root {
                        --background: #0B1A22; --surface: #132630; --text: #DCEAF0; --muted: #9DB0B8; --line: #1F3A48;
                        --water: #5AB0F5; --on-water: #04233A; --danger: #FF8A8F; --on-danger: #3A0A0E;
                        --notice: #173A2A; --shallow: #1C3A4C;
                    }
                }
                html { background: var(--background); }
                body {
                    font: 16px -apple-system, system-ui, sans-serif; margin: 0 auto; padding: 16px; max-width: 960px;
                    color: var(--text); background: var(--background);
                }
                h1 { font-size: 24px; }
                .stats { display: flex; flex-wrap: wrap; gap: 12px; }
                .stat { background: var(--surface); border: 1px solid var(--line); border-radius: 8px; padding: 12px 16px; min-width: 120px; }
                .stat .value { display: block; font-size: 28px; font-weight: 600; }
                .stat .label { color: var(--muted); font-size: 14px; }
                table { border-collapse: collapse; width: 100%; }
                th, td { text-align: left; padding: 8px; border-bottom: 1px solid var(--line); white-space: nowrap; }
                th { color: var(--muted); font-weight: 600; }
                @media (max-width: 640px) {
                    thead { display: none; }
                    tr { display: block; padding: 12px 0; border-bottom: 1px solid var(--line); }
                    td { display: block; padding: 2px 0; border: none; }
                    td[data-label]::before { content: attr(data-label) ": "; color: var(--muted); }
                    td.actions { padding-top: 8px; }
                }
                a { color: var(--water); }
                .danger { color: var(--danger); }
                button { font: inherit; padding: 8px 16px; border-radius: 6px; border: 1px solid var(--water); background: var(--water); color: var(--on-water); }
                button.danger { background: var(--danger); border-color: var(--danger); color: var(--on-danger); }
                .notice { background: var(--notice); padding: 8px 12px; border-radius: 6px; }
                .password { font-size: 24px; background: var(--shallow); padding: 4px 8px; border-radius: 4px; }
                .whoami { color: var(--muted); font-size: 14px; margin-top: 24px; }
                .feedback { background: var(--surface); border: 1px solid var(--line); border-radius: 8px; padding: 12px 16px; margin-bottom: 12px; }
                .feedback.done { opacity: 0.6; }
                .feedback .meta { color: var(--muted); font-size: 14px; margin: 0; }
                .feedback .meta strong { color: var(--text); }
                .feedback .text { white-space: pre-wrap; overflow-wrap: anywhere; margin: 8px 0 12px; }
                .feedback .actions { display: flex; flex-wrap: wrap; gap: 8px; }
                .feedback .actions a, .feedback .actions button { white-space: nowrap; }
                .feedback form { margin: 0; }
                button.secondary { background: transparent; color: var(--water); padding: 4px 12px; }
                a.button { padding: 4px 12px; border-radius: 6px; border: 1px solid var(--water); text-decoration: none; }
                .hint { color: var(--muted); font-size: 14px; }
                button.danger.secondary { background: transparent; color: var(--danger); border-color: var(--danger); }
                """.trimIndent()
            }
        }
    }
    body { content() }
}

/** Runs the admin panel next to the app, on [AdminConfig.host]. It starts and stops with the app. */
fun Application.startAdminPanel(
    config: AdminConfig,
    admin: AdminService,
    users: UserService,
    notifications: NotificationService,
    feedback: FeedbackService,
) {
    val panel = embeddedServer(Netty, port = config.port, host = config.host) {
        adminModule(config, admin, users, notifications, feedback)
    }
    monitor.subscribe(ApplicationStarted) { panel.start() }
    monitor.subscribe(ApplicationStopping) { panel.stop() }
}
