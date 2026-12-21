package org.erbeenjoyers.drinkwater

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import drinkwater.composeapp.generated.resources.*
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import org.erbeenjoyers.drinkwater.api.AuthResponse
import org.erbeenjoyers.drinkwater.api.DayTotalDto
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import org.erbeenjoyers.drinkwater.api.DrinkDto
import org.erbeenjoyers.drinkwater.api.DrinkLogEntryDto
import org.erbeenjoyers.drinkwater.api.FriendRequestDto
import org.erbeenjoyers.drinkwater.api.FriendRequestResult
import org.erbeenjoyers.drinkwater.api.LeaderboardEntryDto
import org.erbeenjoyers.drinkwater.api.Notification
import org.erbeenjoyers.drinkwater.api.NotificationChoices
import org.erbeenjoyers.drinkwater.api.ReminderSettings
import org.erbeenjoyers.drinkwater.api.STREAK_MILESTONES
import org.erbeenjoyers.drinkwater.api.StatsDto
import org.erbeenjoyers.drinkwater.api.UserDto
import org.erbeenjoyers.drinkwater.api.describe
import org.erbeenjoyers.drinkwater.api.kind
import org.erbeenjoyers.drinkwater.api.drinkName
import org.erbeenjoyers.drinkwater.client.ApiError
import org.erbeenjoyers.drinkwater.client.DrinkWaterApi
import org.erbeenjoyers.drinkwater.reminders.nextReminder
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString

/**
 * A one-off message for the snackbar, with a button labelled [actionLabel] that runs [action] when given. [long] keeps it
 * up longer, for instructions that take a while to read.
 */
class Message(val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null, val long: Boolean = false)

/** [notice] is news for the user that isn't an error, e.g. that their account was deleted. */
data class AuthState(val busy: Boolean = false, val error: String? = null, val notice: String? = null)

data class HomeState(
    val drinks: List<DrinkDto> = emptyList(),
    val loading: Boolean = false,
    val loadError: String? = null,
    /** True while a drink is being sent to the server. */
    val logging: Boolean = false,
    /** The user's drinks that couldn't be sent yet, oldest first. */
    val pending: List<PendingDrink> = emptyList(),
)

data class StatsState(
    /** Null until the stats have been fetched once. */
    val stats: StatsDto? = null,
    /** The user's latest drinks, newest first. */
    val recent: List<DrinkLogEntryDto> = emptyList(),
    val loadError: String? = null,
    /** True while a change (new goal, deleted drink) is being sent to the server. */
    val working: Boolean = false,
    /** What the history chart shows. [HistoryRange.Week] is [stats]' own days. */
    val range: HistoryRange = HistoryRange.Week,
    /** The days of a longer [range], or null while they load (and for the week). */
    val history: List<DayTotalDto>? = null,
) {
    /** The days the chart draws: the week from [stats], or the longer [history] once it is here. */
    val chartDays: List<DayTotalDto>? get() = if (range == HistoryRange.Week) stats?.days else history
}

data class FriendsState(
    /** The user and their friends, whoever has drunk the most today first. */
    val leaderboard: List<LeaderboardEntryDto> = emptyList(),
    val incoming: List<FriendRequestDto> = emptyList(),
    val outgoing: List<FriendRequestDto> = emptyList(),
    /** False until the lists have been fetched once; later refreshes keep showing the old lists. */
    val loaded: Boolean = false,
    val loadError: String? = null,
    /** True while a change (add, accept, decline, remove) is being sent to the server. */
    val working: Boolean = false,
)

/** The user's own invite, see [AppViewModel.loadInvite]. [code] is null until it has loaded. */
data class InviteState(val code: String? = null, val busy: Boolean = false, val error: String? = null)

enum class AccountDialog { ChangePassword, LogOutOthers, DeleteAccount, Feedback }

data class AccountState(
    /** The account dialog that is open, if any. */
    val dialog: AccountDialog? = null,
    /** True while the change is being sent to the server. */
    val busy: Boolean = false,
    val error: String? = null,
)

data class FeedItem(val id: Long, val notification: Notification, val receivedAt: Instant)

data class FeedState(
    /** Newest first. Only holds what arrived while the app was open. */
    val items: List<FeedItem> = emptyList(),
    val connected: Boolean = false,
    /** The friends' drinks the user raised a glass to, by log id, which takes away their Cheers button. */
    val cheered: Set<Int> = emptySet(),
)

class AppViewModel(
    private val api: DrinkWaterApi,
    private val sessions: SessionStore,
    private val reminderStore: ReminderStore,
    private val pendingDrinks: PendingDrinkStore,
    /** Null on platforms where push notifications aren't set up. */
    private val push: PushRegistration? = null,
    /** Null on platforms that can't remind the user to drink. */
    private val reminders: ReminderScheduler? = null,
    /** Which app this is, sent with feedback; null where unknown. */
    private val platform: DevicePlatform? = null,
    /** The native app's version, sent with feedback; null in the web app, which is the server's. */
    private val appVersion: String? = null,
) : ViewModel() {
    /** The logged-in user, or null while logged out. */
    var user by mutableStateOf<UserDto?>(null)
        private set
    var auth by mutableStateOf(AuthState())
        private set
    var home by mutableStateOf(HomeState())
        private set
    var stats by mutableStateOf(StatsState())
        private set
    var friends by mutableStateOf(FriendsState())
        private set
    var feed by mutableStateOf(FeedState())
        private set
    var reminderSettings by mutableStateOf(reminderStore.load())
        private set
    var notificationChoices by mutableStateOf(reminderStore.loadNotificationChoices())
        private set
    var account by mutableStateOf(AccountState())
        private set

    var invite by mutableStateOf(InviteState())
        private set

    /** True while [exportHistory] fetches the drinks. */
    var exporting by mutableStateOf(false)
        private set

    /** The version the server runs, once it has said, see [versionText]. Null if it can't be reached or is too old. */
    var serverVersion by mutableStateOf<String?>(null)
        private set

    /** Whether this device can remind the user to drink at all, by itself or through the server. */
    val canRemind: Boolean get() = reminders != null || remindersFromServer

    private val remindersFromServer: Boolean get() = push?.remindersFromServer == true

    /** Whether the server can push this device anything, such as the weekly summary. */
    val canPush: Boolean get() = push != null

    private val _messages = Channel<Message>(Channel.BUFFERED)

    /** See [launchSafely]. Declared before `init`, which already launches coroutines. */
    private val unexpectedErrors = CoroutineExceptionHandler { _, error ->
        println("DrinkWater: unexpected error\n${error.stackTraceToString()}")
        viewModelScope.launch { say(getString(Res.string.something_went_wrong)) }
    }

    /** One-off messages to show in a snackbar. */
    val messages: Flow<Message> = _messages.receiveAsFlow()

    /** Parent of every coroutine that works with the logged-in user's data, so logging out stops them all. */
    private var sessionJob = newSessionJob()
    private var listening: Job? = null
    private var nextFeedId = 0L

    /** The push token the server currently has for this device, if any. */
    private var registeredPushToken: String? = null

    /** When this session last got a fresh token, see [refreshTokenIfDue]. */
    private var lastTokenRefresh: Instant? = null

    /** An invite the app was opened with, waiting for someone to log in, see [openInvite]. */
    private var pendingInvite: String? = null

    /** Held while [sendPendingDrinks] sends, so that two calls don't send the same drinks at once. */
    private val sendingPending = Mutex()

    /** The logs of pending drinks sent in this session, by client id, so that undoing one still finds it. */
    private val sentPending = mutableMapOf<String, Int>()

    /** The next try at sending pending drinks after one didn't get through, see [retryPendingLater]. */
    private var pendingRetry: Job? = null

    init {
        // Not a session coroutine: the version shows on the login screen too.
        launchSafely {
            serverVersion = try {
                api.serverInfo().version
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                null
            }
        }
        sessions.load()?.let { session ->
            api.token = session.token
            user = session.user
            home = home.copy(pending = pendingDrinks.load().filter { it.userId == session.user.id })
            loadDrinks()
            refreshStats()
            refreshFriends()
            registerForPush()
            refreshTokenIfDue()
            sendPendingDrinks()
        }
    }

    /**
     * Someone opened an invite link (see [inviteLink]): when the app started, or, on Android, while it was open. The
     * user becomes friends with whoever sent it now, or once they have logged in.
     */
    fun openInvite(code: String) {
        pendingInvite = code
        if (user != null) {
            acceptPendingInvite()
        } else {
            launchSafely {
                inviteNotice = getString(Res.string.invite_notice)
                auth = auth.copy(notice = inviteNotice)
            }
        }
    }

    fun login(username: String, password: String) = authenticate { api.login(username.trim(), password) }

    fun register(username: String, password: String) = authenticate { api.register(username.trim(), password) }

    fun clearAuthError() {
        val notice = inviteNotice
        if (auth.error != null || auth.notice != notice) auth = auth.copy(error = null, notice = notice)
    }

    /** Stays under the login form while an invite waits for someone to log in, see [acceptPendingInvite]. */
    private var inviteNotice: String? = null

    fun logout() {
        stopPushToThisDevice()
        endSession()
    }

    fun openAccountDialog(dialog: AccountDialog) {
        account = AccountState(dialog)
    }

    fun closeAccountDialog() {
        if (!account.busy) account = AccountState()
    }

    /** Other devices are logged out; this one carries on with the new token the server sends back. */
    fun changePassword(currentPassword: String, newPassword: String) = changeAccount {
        sessions.save(api.changePassword(currentPassword, newPassword, keepDevice = registeredPushToken))
        afterOtherSessionsEnded()
        say(getString(Res.string.password_changed))
    }

    /** For a lost phone, or a password someone else knows; this device carries on with a new token. */
    fun logOutOtherDevices() = changeAccount {
        sessions.save(api.logOutOtherDevices(keepDevice = registeredPushToken))
        afterOtherSessionsEnded()
        say(getString(Res.string.others_logged_out))
    }

    /**
     * The server forgot every other device's push registration. This one's was kept if it was known, but it may
     * have been on its way still, so register again; the token is fresh, so no refresh is due for a while.
     */
    private fun afterOtherSessionsEnded() {
        lastTokenRefresh = Clock.System.now()
        registerForPush()
    }

    /** Sends an idea or a problem to whoever runs the server; the dialog keeps the text if it fails. */
    fun sendFeedback(text: String) = changeAccount {
        api.sendFeedback(text, platform, appVersion)
        say(getString(Res.string.feedback_sent))
    }

    fun deleteAccount(password: String) = changeAccount {
        api.deleteAccount(password)
        // The server has already forgotten this device's push token along with the account.
        registeredPushToken = null
        // And there is no account left to send them to.
        val userId = user?.id
        pendingDrinks.save(pendingDrinks.load().filterNot { it.userId == userId })
        endSession()
        auth = AuthState(notice = getString(Res.string.account_deleted))
    }

    private fun endSession() {
        sessionJob.cancel()
        sessionJob = newSessionJob()
        listening = null
        sessions.clear()
        api.token = null
        user = null
        lastTokenRefresh = null
        sentPending.clear()
        pendingRetry = null
        home = HomeState()
        stats = StatsState()
        friends = FriendsState()
        feed = FeedState()
        invite = InviteState()
        planReminder()
    }

    fun changeReminderSettings(settings: ReminderSettings, choices: NotificationChoices = notificationChoices) {
        reminderStore.save(settings)
        reminderSettings = settings
        val choicesChanged = choices != notificationChoices
        reminderStore.saveNotificationChoices(choices)
        notificationChoices = choices
        planReminder()
        // Without push permission yet there is no token, and the settings go along once there is one.
        if (remindersFromServer || choicesChanged) registerForPush()
    }

    /** The user turned reminders on, but this device may not show notifications, so they can't arrive. */
    fun notificationsDenied() {
        launchInSession {
            say(getString(Res.string.reminders_need_notifications))
        }
    }

    fun loadDrinks() {
        if (home.loading) return
        home = home.copy(loading = true, loadError = null)
        launchInSession {
            home = try {
                val drinks = api.drinks()
                home.copy(drinks = drinks, loading = false)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                home.copy(loading = false, loadError = e.userMessage())
            }
        }
    }

    /**
     * Logs a drink, with an undo button in the message. Without a connection to the server it is saved on the device
     * instead and sent later, see [sendPendingDrinks]; an answer from the server, such as an error, is final.
     */
    fun logDrink(drink: DrinkDto, amountMl: Int) {
        val user = user ?: return
        if (home.logging) return
        home = home.copy(logging = true)
        val name = drinkName(drink.name, appLanguage())
        val clientId = newClientId()
        val loggedAt = Clock.System.now().toEpochMilliseconds()
        launchInSession {
            try {
                val log = api.logDrink(drink.id, amountMl, timeZone(), clientId = clientId)
                val text = if (log.goalReached && log.streakDays in STREAK_MILESTONES) {
                    getString(Res.string.new_badge_message, log.streakDays)
                } else if (log.goalReached) {
                    getString(Res.string.goal_reached_message)
                } else {
                    getString(Res.string.logged_message, amountMl, name)
                }
                say(text, undo = { undoLog(log.id, amountMl, name) })
                refreshStats()
                refreshFriends()
                // The server is there, so whatever waited for it can go too.
                sendPendingDrinks()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is ApiError) {
                    if (!expireSessionIfUnauthorized(e)) say(e.userMessage())
                } else {
                    // The request may still have arrived; the client id keeps that from logging it twice.
                    savePending(pendingDrinks.load() + PendingDrink(clientId, user.id, drink.id, drink.name, amountMl, loggedAt, timeZone()))
                    say(getString(Res.string.saved_offline_message, amountMl, name), undo = { undoPending(clientId, amountMl, name) })
                    retryPendingLater()
                }
            } finally {
                home = home.copy(logging = false)
            }
        }
    }

    private fun undoLog(logId: Int, amountMl: Int, name: String) = changeStats {
        api.deleteDrinkLog(logId)
        getString(Res.string.removed_logged_message, amountMl, name)
    }

    /** Takes back a drink saved without a connection, or if it has been sent meanwhile, its log. */
    private fun undoPending(clientId: String, amountMl: Int, name: String) {
        val sent = sentPending[clientId]
        if (sent != null) return undoLog(sent, amountMl, name)
        savePending(pendingDrinks.load().filterNot { it.clientId == clientId })
        launchInSession { say(getString(Res.string.removed_logged_message, amountMl, name)) }
    }

    /**
     * Sends the logged-in user's drinks that were saved without a connection, oldest first, until one doesn't get
     * through. Called whenever the server is likely there again: on start and login, when the app comes back on screen,
     * after a drink got through, and when the live connection comes back.
     */
    private fun sendPendingDrinks() {
        val userId = user?.id ?: return
        if (pendingDrinks.load().none { it.userId == userId }) return
        launchInSession {
            if (!sendingPending.tryLock()) return@launchInSession
            try {
                val result = pendingDrinks.send(api, userId)
                sentPending += result.sent
                home = home.copy(pending = pendingDrinks.load().filter { it.userId == userId })
                result.unauthorized?.let { if (expireSessionIfUnauthorized(it)) return@launchInSession }
                result.refused.forEach { say(it.userMessage()) }
                if (result.stopped) retryPendingLater()
                if (result.sent.isNotEmpty()) {
                    say(getPluralString(Res.plurals.sent_pending_message, result.sent.size, result.sent.size))
                    refreshStats()
                    refreshFriends()
                }
            } finally {
                sendingPending.unlock()
            }
        }
    }

    /**
     * Tries again in a while. The other occasions for sending can all pass by while the phone is offline (the live
     * connection, say, can outlast a short loss of network), so this keeps trying for as long as drinks are waiting.
     */
    private fun retryPendingLater() {
        if (pendingRetry?.isActive == true) return
        pendingRetry = launchInSession {
            delay(PENDING_RETRY_DELAY)
            sendPendingDrinks()
        }
    }

    /** Stores [drinks] as the pending ones and shows the logged-in user's. */
    private fun savePending(drinks: List<PendingDrink>) {
        pendingDrinks.save(drinks)
        home = home.copy(pending = drinks.filter { it.userId == user?.id })
    }

    /**
     * Fetches all the user's drinks and hands them to [save] as a CSV file (see [drinksCsv]) named after today, for the
     * platform to save or share.
     */
    fun exportHistory(save: (fileName: String, csv: String) -> Unit) {
        if (exporting) return
        exporting = true
        launchInSession {
            try {
                val drinks = allDrinks()
                if (drinks.isEmpty()) {
                    say(getString(Res.string.nothing_to_export))
                    return@launchInSession
                }
                val headings = CsvHeadings(
                    getString(Res.string.csv_date),
                    getString(Res.string.csv_time),
                    getString(Res.string.csv_drink),
                    getString(Res.string.csv_amount),
                )
                val zone = TimeZone.currentSystemDefault()
                val today = Clock.System.now().toLocalDateTime(zone).date
                save("drinkwater-$today.csv", drinksCsv(drinks, headings, appLanguage(), zone))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!expireSessionIfUnauthorized(e)) say(e.userMessage())
            } finally {
                exporting = false
            }
        }
    }

    /** Every drink the user has logged, newest first, a page of history at a time. */
    private suspend fun allDrinks(): List<DrinkLogEntryDto> {
        val drinks = LinkedHashMap<Int, DrinkLogEntryDto>()
        var before: Long? = null
        while (true) {
            val page = api.drinkHistory(to = before, limit = EXPORT_PAGE_SIZE)
            // Asking up to and including the last time again, so that drinks logged in the same millisecond as it are
            // never skipped; the ones already here are left out by id, and a page with nothing new is the end.
            val added = page.count { drinks.put(it.id, it) == null }
            if (page.size < EXPORT_PAGE_SIZE || added == 0) break
            before = page.last().timestamp + 1
        }
        return drinks.values.toList()
    }

    fun refreshStats() {
        stats = stats.copy(loadError = null)
        launchInSession {
            try {
                val (current, recent) = coroutineScope {
                    val current = async { api.stats(timeZone()) }
                    val recent = async { api.drinkHistory(limit = RECENT_DRINKS) }
                    current.await() to recent.await()
                }
                stats = stats.copy(stats = current, recent = recent)
                planReminder()
                // A drink logged or removed changes the longer history too.
                if (stats.range != HistoryRange.Week) loadHistory(stats.range)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!expireSessionIfUnauthorized(e)) stats = stats.copy(loadError = e.userMessage())
            }
        }
    }

    /** Switches the history chart to [range], fetching its days if it is longer than the week. */
    fun showHistory(range: HistoryRange) {
        if (range == stats.range) return
        stats = stats.copy(range = range, history = null)
        if (range != HistoryRange.Week) loadHistory(range)
    }

    private fun loadHistory(range: HistoryRange) {
        launchInSession {
            try {
                val days = api.stats(timeZone(), days = range.days).days
                // Not if the user has moved on to another range meanwhile.
                if (stats.range == range) stats = stats.copy(history = days)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!expireSessionIfUnauthorized(e)) say(e.userMessage())
            }
        }
    }

    /** [onSaved] runs once the server has stored the goal, e.g. to close the dialog. */
    fun setDailyGoal(goalMl: Int, onSaved: () -> Unit) = changeStats {
        api.setDailyGoal(goalMl)
        onSaved()
        getString(Res.string.goal_set_message, goalMl)
    }

    fun deleteDrink(entry: DrinkLogEntryDto) = changeStats {
        api.deleteDrinkLog(entry.id)
        getString(Res.string.removed_logged_message, entry.amountMl, drinkName(entry.drink.name, appLanguage()))
    }

    fun refreshFriends() {
        friends = friends.copy(loadError = null)
        launchInSession {
            try {
                val (leaderboard, requests) = coroutineScope {
                    val leaderboard = async { api.leaderboard(timeZone()) }
                    val requests = async { api.friendRequests() }
                    leaderboard.await() to requests.await()
                }
                friends = friends.copy(
                    leaderboard = leaderboard,
                    incoming = requests.incoming,
                    outgoing = requests.outgoing,
                    loaded = true,
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!expireSessionIfUnauthorized(e)) friends = friends.copy(loadError = e.userMessage())
            }
        }
    }

    /** Fetches the user's invite code, for the invite dialog. */
    fun loadInvite() = changeInvite { api.invite().code }

    /** Replaces the invite code, so the links and QR codes shared until now stop working. */
    fun resetInvite() = changeInvite { api.resetInvite().code }

    private fun changeInvite(fetch: suspend () -> String) {
        if (invite.busy) return
        invite = invite.copy(busy = true, error = null)
        launchInSession {
            invite = try {
                InviteState(code = fetch())
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (expireSessionIfUnauthorized(e)) return@launchInSession
                invite.copy(busy = false, error = e.userMessage())
            }
        }
    }

    /** Becomes friends with whoever invited this device, now that someone is logged in. */
    private fun acceptPendingInvite() {
        val code = pendingInvite ?: return
        pendingInvite = null
        inviteNotice = null
        launchInSession {
            try {
                val friend = api.acceptInvite(code)
                say(getString(Res.string.now_friends_message, friend.username))
                refreshFriends()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!expireSessionIfUnauthorized(e)) say(e.userMessage())
            }
        }
    }

    /** [onSent] runs once the server has accepted the request, e.g. to clear the input field. */
    fun addFriend(username: String, onSent: () -> Unit) = changeFriends {
        val response = api.sendFriendRequest(username.trim())
        onSent()
        when (response.result) {
            FriendRequestResult.SENT -> getString(Res.string.request_sent_message, response.request.to.username)
            FriendRequestResult.ACCEPTED -> getString(Res.string.now_friends_message, response.request.to.username)
        }
    }

    fun acceptRequest(request: FriendRequestDto) = changeFriends {
        val friend = api.acceptFriendRequest(request.id)
        getString(Res.string.now_friends_message, friend.username)
    }

    /** Declines an incoming request or cancels an outgoing one. */
    fun deleteRequest(request: FriendRequestDto) = changeFriends {
        api.deleteFriendRequest(request.id)
        null
    }

    fun removeFriend(friend: UserDto) = changeFriends {
        api.removeFriend(friend.id)
        getString(Res.string.removed_friend_message, friend.username)
    }

    /** Reminds [friend] to drink. */
    fun nudge(friend: UserDto) = changeFriends {
        api.nudge(friend.id)
        getString(Res.string.nudged_message, friend.username)
    }

    /** Raises a glass to a friend's drink, which tells them; once per drink, see [FeedState.cheered]. */
    fun cheers(drank: Notification.FriendDrank) {
        val logId = drank.logId ?: return
        if (logId in feed.cheered) return
        feed = feed.copy(cheered = feed.cheered + logId)
        launchInSession {
            try {
                api.cheers(drank.friend.id, logId)
                say(getString(Res.string.cheered_message, drank.friend.username))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (expireSessionIfUnauthorized(e)) return@launchInSession
                // 409: done already, from another device. Anything else may work on another try.
                if (e !is ApiError || e.status != HttpStatusCode.Conflict) feed = feed.copy(cheered = feed.cheered - logId)
                say(e.userMessage())
            }
        }
    }

    /**
     * Keeps a connection for live notifications open until [stopListening] or logout, reconnecting
     * when it drops. Meant to follow the app being on screen.
     */
    fun startListening() {
        if (listening?.isActive == true) return
        // The app is back on screen, possibly on a new day, or with a connection again.
        refreshStats()
        refreshTokenIfDue()
        sendPendingDrinks()
        listening = launchInSession {
            var retryDelay = INITIAL_RETRY_DELAY
            while (true) {
                try {
                    api.notifications(onConnected = {
                        retryDelay = INITIAL_RETRY_DELAY
                        feed = feed.copy(connected = true)
                        // Catches up on anything that changed while disconnected, and notices an expired token.
                        refreshFriends()
                        sendPendingDrinks()
                    }).collect(::onNotification)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                } finally {
                    feed = feed.copy(connected = false)
                }
                delay(retryDelay)
                retryDelay = (retryDelay * 2).coerceAtMost(MAX_RETRY_DELAY)
            }
        }
    }

    fun stopListening() {
        listening?.cancel()
        listening = null
    }

    override fun onCleared() {
        api.close()
    }

    private suspend fun onNotification(notification: Notification) {
        val item = FeedItem(nextFeedId++, notification, Clock.System.now())
        feed = feed.copy(items = (listOf(item) + feed.items).take(MAX_FEED_ITEMS))
        refreshFriends()
        // In the feed all the same; the message is what the user may have turned off, like the push.
        if (!notificationChoices.wants(notification.kind)) return
        val text = notification.describe(appLanguage())
        if (notification is Notification.FriendDrank && notification.logId != null) {
            say(Message(text, getString(Res.string.cheers), { cheers(notification) }))
        } else {
            say(text)
        }
    }

    private fun authenticate(request: suspend () -> AuthResponse) {
        if (auth.busy) return
        auth = AuthState(busy = true)
        launchSafely {
            auth = try {
                val session = request()
                sessions.save(session)
                user = session.user
                home = home.copy(pending = pendingDrinks.load().filter { it.userId == session.user.id })
                lastTokenRefresh = Clock.System.now()
                loadDrinks()
                refreshStats()
                refreshFriends()
                registerForPush()
                acceptPendingInvite()
                sendPendingDrinks()
                AuthState()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                AuthState(error = e.userMessage(), notice = inviteNotice)
            }
        }
    }

    /** Runs [change], shows the message it returns and then reloads the friend lists. */
    /** Not a session coroutine, so that deleting the account can end the session it runs in. */
    private fun changeAccount(change: suspend () -> Unit) {
        if (account.busy) return
        account = account.copy(busy = true, error = null)
        launchSafely {
            try {
                change()
                account = AccountState()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                account = if (expireSessionIfUnauthorized(e)) AccountState() else account.copy(busy = false, error = e.userMessage())
            }
        }
    }

    private fun changeFriends(change: suspend () -> String?) {
        if (friends.working) return
        friends = friends.copy(working = true)
        launchInSession {
            try {
                change()?.let { say(it) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (expireSessionIfUnauthorized(e)) return@launchInSession
                say(e.userMessage())
            } finally {
                friends = friends.copy(working = false)
            }
            // Also after a failure: it usually means the lists on screen were out of date.
            refreshFriends()
        }
    }

    /** Runs [change], shows the message it returns and then reloads the stats. */
    private fun changeStats(change: suspend () -> String) {
        if (stats.working) return
        stats = stats.copy(working = true)
        launchInSession {
            try {
                say(change())
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (expireSessionIfUnauthorized(e)) return@launchInSession
                say(e.userMessage())
            } finally {
                stats = stats.copy(working = false)
            }
            refreshStats()
            refreshFriends()
        }
    }

    /** Registers for push right away, e.g. once the user has allowed notifications in the browser. */
    fun enablePush() = registerForPush(userAsked = true)

    /** The user tapped Turn on, but the browser said no. */
    fun notificationsBlocked() {
        launchInSession { say(getString(Res.string.notifications_denied), long = true) }
    }

    /**
     * Tells the server where to push this user's notifications. Done on every start because the
     * token can change; failing is fine, the app then just has no push until next time. Only when the user has just
     * asked for notifications ([userAsked]) does a browser that won't subscribe get a word about why.
     */
    private fun registerForPush(userAsked: Boolean = false) {
        val push = push ?: return
        launchInSession {
            try {
                val token = push.token() ?: return@launchInSession
                api.registerDevice(
                    token,
                    push.platform,
                    reminders = reminderSettings.takeIf { push.remindersFromServer },
                    timeZone = timeZone(),
                    choices = notificationChoices,
                    appShowsPush = push.appShowsPush,
                )
                registeredPushToken = token
            } catch (e: PushUnavailable) {
                if (userAsked) {
                    say(getString(if (e.blockedByBrave) Res.string.push_blocked_brave else Res.string.push_unavailable), long = true)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
    }

    /** So a logged-out device doesn't keep showing the previous user's notifications. Best effort. */
    private fun stopPushToThisDevice() {
        val deviceToken = registeredPushToken ?: return
        val authToken = api.token ?: return
        registeredPushToken = null
        // Not a session coroutine: it has to outlive the logout that starts it.
        launchSafely {
            try {
                api.unregisterDevice(deviceToken, authToken)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
    }

    /**
     * Tokens expire a while after they are issued, so swapping it for a fresh one whenever the app is used, at most
     * once a day, keeps a user who opens the app now and then logged in for good. A token that already expired or
     * was revoked (password changed, other devices logged out) ends the session as any 401 does.
     */
    private fun refreshTokenIfDue() {
        val last = lastTokenRefresh
        val now = Clock.System.now()
        if (user == null || (last != null && now - last < TOKEN_REFRESH_INTERVAL)) return
        lastTokenRefresh = now
        launchInSession {
            try {
                val session = api.refreshToken()
                // Unless a password change or log-out of other devices got a newer token meanwhile.
                if (api.token == session.token) sessions.save(session)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // Offline, say: try again the next time the app comes to the front.
                if (!expireSessionIfUnauthorized(e)) lastTokenRefresh = last
            }
        }
    }

    /** Moves the reminder to follow the latest drink, or removes it while logged out or turned off. */
    private fun planReminder() {
        val reminders = reminders ?: return
        if (user == null) return reminders.schedule(null)
        val today = stats.stats
        reminders.schedule(
            nextReminder(
                reminderSettings,
                now = Clock.System.now(),
                lastDrinkAt = stats.recent.firstOrNull()?.let { Instant.fromEpochMilliseconds(it.timestamp) },
                goalReached = today != null && today.todayMl >= today.goalMl,
                zone = TimeZone.currentSystemDefault(),
            ),
        )
    }

    /** The device's time zone, which decides where the server draws the line between days. */
    private fun timeZone(): String = TimeZone.currentSystemDefault().id

    private suspend fun expireSessionIfUnauthorized(e: Exception): Boolean {
        if (e !is ApiError || e.status != HttpStatusCode.Unauthorized) return false
        logout()
        auth = AuthState(error = getString(Res.string.session_expired))
        return true
    }

    /** What went wrong, for the user: the server's own words (in [appLanguage], see DrinkWaterApi), or ours. */
    private suspend fun Exception.userMessage(): String = when (this) {
        // The rate limiter answers without a message of its own.
        is ApiError if status == HttpStatusCode.TooManyRequests && message == status.description ->
            getString(Res.string.too_many_attempts)
        is ApiError -> message
        else -> getString(Res.string.server_unreachable)
    }

    private suspend fun say(text: String, undo: (() -> Unit)? = null, long: Boolean = false) {
        say(Message(text, if (undo != null) getString(Res.string.undo) else null, undo, long))
    }

    private suspend fun say(message: Message) {
        _messages.send(message)
    }

    private fun newSessionJob(): Job = SupervisorJob(viewModelScope.coroutineContext.job)

    private fun launchInSession(block: suspend () -> Unit): Job = launchSafely(sessionJob) { block() }

    /**
     * Every coroutine of the view model starts here. Each catches the failures it expects (an [ApiError], no network),
     * but anything else, say a [kotlin.Error] or a browser exception, which aren't [Exception]s, would otherwise reach
     * the platform's last resort, which in the web app stops Compose and leaves a white page. This keeps the app
     * running instead, prints the whole error with its causes for whoever opens the console, and says something
     * went wrong.
     */
    private fun launchSafely(context: CoroutineContext = EmptyCoroutineContext, block: suspend CoroutineScope.() -> Unit): Job =
        viewModelScope.launch(context + unexpectedErrors, block = block)


    private companion object {
        val INITIAL_RETRY_DELAY = 1.seconds
        val MAX_RETRY_DELAY = 30.seconds
        val PENDING_RETRY_DELAY = 30.seconds

        /** The most history the server sends at once. */
        const val EXPORT_PAGE_SIZE = 500
        const val MAX_FEED_ITEMS = 100
        const val RECENT_DRINKS = 30
        val TOKEN_REFRESH_INTERVAL = 1.days
    }
}
