package org.erbeenjoyers.drinkwater.api

import kotlinx.serialization.Serializable

@Serializable
data class FriendRequestCreate(val username: String)

@Serializable
data class FriendRequestDto(
    val id: Int,
    val from: UserDto,
    val to: UserDto,
    val createdAt: Long,
)

@Serializable
data class FriendRequestsResponse(
    val incoming: List<FriendRequestDto>,
    val outgoing: List<FriendRequestDto>,
)

@Serializable
enum class FriendRequestResult { SENT, ACCEPTED }

@Serializable
data class FriendRequestCreateResponse(val result: FriendRequestResult, val request: FriendRequestDto)

/**
 * One row of the leaderboard: how much [user] has drunk today and their streak, measured against
 * their own daily goal. [weekMl] and [weekGoalDays] are the same for this week so far, Monday to today: what they drank
 * and on how many of those days they reached their goal.
 */
@Serializable
data class LeaderboardEntryDto(
    val user: UserDto,
    val todayMl: Int,
    val goalMl: Int,
    val streakDays: Int,
    val weekMl: Int = 0,
    val weekGoalDays: Int = 0,
)

/**
 * The logged-in user's invite. Whoever opens the link with [code] (see `inviteLink` in the app) becomes their friend
 * right away: sharing it is the consent a friend request otherwise asks for.
 */
@Serializable
data class InviteDto(val code: String)

@Serializable
data class InviteAcceptRequest(val code: String)
