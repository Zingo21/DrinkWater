package org.erbeenjoyers.drinkwater.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * WebSocket subprotocol of `/notifications`. Browsers can't send an Authorization header when they open
 * a WebSocket, so clients also offer the subprotocols `drinkwater, <token>`, which browsers do allow.
 */
const val NOTIFICATIONS_PROTOCOL = "drinkwater"

/** Messages the server pushes over the `/notifications` WebSocket, encoded as JSON. */
@Serializable
sealed interface Notification {
    /** [logId] is the drink's log, which friends can toast ([Cheers]); null from servers before that. */
    @Serializable
    @SerialName("friend_drank")
    data class FriendDrank(
        val friend: UserDto,
        val drink: DrinkDto,
        val timestamp: Long,
        val amountMl: Int = DEFAULT_AMOUNT_ML,
        val logId: Int? = null,
    ) : Notification

    /** Sent when a friend's total for the day passes their daily goal of [goalMl]. */
    @Serializable
    @SerialName("friend_reached_goal")
    data class FriendReachedGoal(val friend: UserDto, val goalMl: Int) : Notification

    /** [friend] wants to remind you to drink. */
    @Serializable
    @SerialName("nudge")
    data class Nudge(val friend: UserDto) : Notification

    /** [friend] toasted your [amountMl] ml of [drink], see [FriendDrank.logId]. Older apps skip it. */
    @Serializable
    @SerialName("cheers")
    data class Cheers(val friend: UserDto, val drink: DrinkDto, val amountMl: Int) : Notification

    @Serializable
    @SerialName("friend_request")
    data class FriendRequestReceived(val request: FriendRequestDto) : Notification

    @Serializable
    @SerialName("friend_request_accepted")
    data class FriendRequestAccepted(val friend: UserDto) : Notification

    /** [friend] reached their goal [days] days in a row, one of the [STREAK_MILESTONES]. Older apps skip it. */
    @Serializable
    @SerialName("friend_streak")
    data class FriendStreak(val friend: UserDto, val days: Int) : Notification

    /** [friend] opened your invite link and is now your friend. Older apps skip it, see `notifications()`. */
    @Serializable
    @SerialName("invite_accepted")
    data class InviteAccepted(val friend: UserDto) : Notification
}

/** What a device can choose not to be told about, see [NotificationChoices]. [Friends] always comes. */
enum class NotificationKind { FriendDrinks, FriendGoals, Nudges, Friends }

val Notification.kind: NotificationKind
    get() = when (this) {
        is Notification.FriendDrank -> NotificationKind.FriendDrinks
        is Notification.FriendReachedGoal, is Notification.FriendStreak -> NotificationKind.FriendGoals
        // Both are a friend turning to you, and come or not together.
        is Notification.Nudge, is Notification.Cheers -> NotificationKind.Nudges
        is Notification.FriendRequestReceived, is Notification.FriendRequestAccepted, is Notification.InviteAccepted ->
            NotificationKind.Friends
    }

/**
 * Which notifications a device wants, all of them unless the user turned some off: what friends drink, when they
 * reach their goal or a badge, nudges and cheers, and the summary of the week. Friend requests always come.
 */
data class NotificationChoices(
    val friendDrinks: Boolean = true,
    val friendGoals: Boolean = true,
    val nudges: Boolean = true,
    val weeklySummary: Boolean = true,
) {
    fun wants(kind: NotificationKind): Boolean = when (kind) {
        NotificationKind.FriendDrinks -> friendDrinks
        NotificationKind.FriendGoals -> friendGoals
        NotificationKind.Nudges -> nudges
        NotificationKind.Friends -> true
    }
}

/** A one-line description of [this] in [language], used in the app's feed and as the text of push notifications. */
fun Notification.describe(language: Language = Language.English): String = when (language) {
    Language.English -> when (this) {
        is Notification.FriendDrank -> "Cheers! ${friend.username} drank $amountMl ml ${drinkName(drink.name, language)}"
        is Notification.FriendReachedGoal -> "${friend.username} reached their daily goal of $goalMl ml"
        is Notification.FriendStreak -> "${friend.username} has reached their goal $days days in a row"
        is Notification.FriendRequestReceived -> "${request.from.username} sent you a friend request"
        is Notification.FriendRequestAccepted -> "${friend.username} accepted your friend request"
        is Notification.InviteAccepted -> "${friend.username} used your invite and is now your friend"
        is Notification.Nudge -> "${friend.username} nudged you: time for a drink of water"
        is Notification.Cheers -> "${friend.username} raised a glass to your $amountMl ml of ${drinkName(drink.name, language)}"
    }
    Language.Swedish -> when (this) {
        is Notification.FriendDrank -> "Skål! ${friend.username} drack $amountMl ml ${drinkName(drink.name, language)}"
        is Notification.FriendReachedGoal -> "${friend.username} nådde sitt dagsmål på $goalMl ml"
        is Notification.FriendStreak -> "${friend.username} har nått sitt mål $days dagar i rad"
        is Notification.FriendRequestReceived -> "${request.from.username} skickade en vänförfrågan till dig"
        is Notification.FriendRequestAccepted -> "${friend.username} tackade ja till din vänförfrågan"
        is Notification.InviteAccepted -> "${friend.username} använde din inbjudan och är nu din vän"
        is Notification.Nudge -> "${friend.username} puffade på dig: dags för ett glas vatten"
        is Notification.Cheers -> "${friend.username} skålar för dina $amountMl ml ${drinkName(drink.name, language)}"
    }
}
