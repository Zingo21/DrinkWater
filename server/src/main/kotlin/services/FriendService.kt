package services

import database.Db
import database.FriendshipStatus
import database.Friendships
import database.Users
import io.ktor.http.HttpStatusCode
import org.erbeenjoyers.drinkwater.api.FriendRequestCreateResponse
import org.erbeenjoyers.drinkwater.api.FriendRequestDto
import org.erbeenjoyers.drinkwater.api.FriendRequestResult
import org.erbeenjoyers.drinkwater.api.FriendRequestsResponse
import org.erbeenjoyers.drinkwater.api.Notification
import org.erbeenjoyers.drinkwater.api.UserDto
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

const val NUDGE_COOLDOWN_MS = 5 * 60 * 1000L

/**
 * How often one user's friend requests to the same person notify them. Anyone can send anyone a request, and cancel
 * it, so without this a stranger could send, cancel and send again to fill someone's phone with notifications.
 */
const val FRIEND_REQUEST_NOTIFY_COOLDOWN_MS = 60 * 60 * 1000L

/** What [FriendService.newInviteCode] makes; anything else can't be an invite. */
private val INVITE_CODE = Regex("^[A-Za-z0-9_-]{22}$")

class FriendService(
    private val db: Db,
    private val users: UserService,
    private val notifications: NotificationService,
) {
    private val random = SecureRandom()
    private val nudges = PairCooldown(NUDGE_COOLDOWN_MS)
    private val requestNotifications = PairCooldown(FRIEND_REQUEST_NOTIFY_COOLDOWN_MS)

    /**
     * Sends a friend request to [username]. If that user has already sent a request
     * to [fromUserId], it is accepted instead, so both users end up as friends.
     * The request is always made, but notifies them at most once per [FRIEND_REQUEST_NOTIFY_COOLDOWN_MS].
     */
    suspend fun sendRequest(fromUserId: Int, username: String): FriendRequestCreateResponse {
        val target = users.findByUsername(username)
            ?: throw ApiException(HttpStatusCode.NotFound, "User not found", swedish = "Användaren finns inte")
        if (target.id == fromUserId) {
            throw ApiException(HttpStatusCode.BadRequest, "You can't add yourself as a friend", swedish = "Du kan inte lägga till dig själv som vän")
        }

        val response = db.query {
            val existing = Friendships.selectAll().where { between(fromUserId, target.id) }.singleOrNull()
            when {
                existing == null -> {
                    val id = Friendships.insert {
                        it[requesterId] = fromUserId
                        it[addresseeId] = target.id
                        it[status] = FriendshipStatus.PENDING
                        it[createdAt] = System.currentTimeMillis()
                    } get Friendships.id
                    FriendRequestCreateResponse(FriendRequestResult.SENT, requestDto(id))
                }
                existing[Friendships.status] == FriendshipStatus.ACCEPTED ->
                    throw ApiException(HttpStatusCode.Conflict, "You are already friends", swedish = "Ni är redan vänner")
                existing[Friendships.requesterId] == fromUserId ->
                    throw ApiException(HttpStatusCode.Conflict, "Friend request already sent", swedish = "Vänförfrågan är redan skickad")
                else -> {
                    val id = existing[Friendships.id]
                    Friendships.update({ Friendships.id eq id }) { it[status] = FriendshipStatus.ACCEPTED }
                    FriendRequestCreateResponse(FriendRequestResult.ACCEPTED, requestDto(id))
                }
            }
        }

        when (response.result) {
            FriendRequestResult.SENT ->
                if (requestNotifications.tryStart(fromUserId to target.id)) {
                    notifications.send(target.id, Notification.FriendRequestReceived(response.request))
                }
            FriendRequestResult.ACCEPTED ->
                notifications.send(target.id, Notification.FriendRequestAccepted(response.request.to))
        }
        return response
    }

    /** [userId]'s invite code, made the first time they ask for it. */
    suspend fun invite(userId: Int): String = db.query {
        // Only fills in a missing code, so two first requests at once can't hand out a code that is then replaced.
        Users.update({ (Users.id eq userId) and Users.inviteCode.isNull() }) { it[inviteCode] = newInviteCode() }
        Users.select(Users.inviteCode).where { Users.id eq userId }.single()[Users.inviteCode]!!
    }

    /** Gives [userId] a new invite code, so the links shared until now stop working. */
    suspend fun resetInvite(userId: Int): String {
        val code = newInviteCode()
        db.query { Users.update({ Users.id eq userId }) { it[inviteCode] = code } }
        return code
    }

    /**
     * Makes [userId] friends with whoever [code] is the invite of, at once: sharing the link was their consent. A
     * request between the two either way is accepted with it. Returns the inviter, also when they already were friends.
     */
    suspend fun acceptInvite(userId: Int, code: String): UserDto {
        val inviter = if (INVITE_CODE.matches(code)) {
            db.query { Users.selectAll().where { Users.inviteCode eq code }.singleOrNull()?.toUserDto() }
        } else {
            null
        }
        if (inviter == null) {
            throw ApiException(HttpStatusCode.NotFound, "This invite link doesn't work any more. Ask for a new one.", swedish = "Den här inbjudningslänken fungerar inte längre. Be om en ny.")
        }
        if (inviter.id == userId) throw ApiException(HttpStatusCode.BadRequest, "That's your own invite link. Send it to a friend.", swedish = "Det är din egen inbjudningslänk. Skicka den till en vän.")

        val becameFriends = db.query {
            val existing = Friendships.selectAll().where { between(userId, inviter.id) }.singleOrNull()
            when {
                existing == null -> {
                    Friendships.insert {
                        it[requesterId] = inviter.id
                        it[addresseeId] = userId
                        it[status] = FriendshipStatus.ACCEPTED
                        it[createdAt] = System.currentTimeMillis()
                    }
                    true
                }
                existing[Friendships.status] == FriendshipStatus.ACCEPTED -> false
                else -> {
                    Friendships.update({ Friendships.id eq existing[Friendships.id] }) { it[status] = FriendshipStatus.ACCEPTED }
                    true
                }
            }
        }
        val user = users.findById(userId)
        if (becameFriends && user != null) notifications.send(inviter.id, Notification.InviteAccepted(user))
        return inviter
    }

    /** Accepts a pending request that was sent to [userId]. */
    suspend fun acceptRequest(userId: Int, requestId: Int): UserDto {
        val request = db.query {
            val row = pendingRequest(requestId)
            if (row == null || row[Friendships.addresseeId] != userId) {
                throw ApiException(HttpStatusCode.NotFound, "Friend request not found", swedish = "Vänförfrågan finns inte")
            }
            Friendships.update({ Friendships.id eq requestId }) { it[status] = FriendshipStatus.ACCEPTED }
            requestDto(requestId)
        }
        notifications.send(request.from.id, Notification.FriendRequestAccepted(request.to))
        return request.from
    }

    /** Declines a request sent to [userId], or cancels one that [userId] sent. */
    suspend fun deleteRequest(userId: Int, requestId: Int) {
        db.query {
            val row = pendingRequest(requestId)
            if (row == null || (row[Friendships.addresseeId] != userId && row[Friendships.requesterId] != userId)) {
                throw ApiException(HttpStatusCode.NotFound, "Friend request not found", swedish = "Vänförfrågan finns inte")
            }
            Friendships.deleteWhere { id eq requestId }
        }
    }

    suspend fun pendingRequests(userId: Int): FriendRequestsResponse = db.query {
        val rows = Friendships.selectAll()
            .where {
                (Friendships.status eq FriendshipStatus.PENDING) and
                    ((Friendships.requesterId eq userId) or (Friendships.addresseeId eq userId))
            }
            .orderBy(Friendships.createdAt)
            .toList()
        val requests = requestDtos(rows)
        FriendRequestsResponse(
            incoming = requests.filter { it.to.id == userId },
            outgoing = requests.filter { it.from.id == userId },
        )
    }

    suspend fun friends(userId: Int): List<UserDto> = db.query {
        val ids = friendIdsQuery(userId)
        usersById(ids).values.sortedBy { it.username }
    }

    suspend fun friendIds(userId: Int): List<Int> = db.query { friendIdsQuery(userId) }

    suspend fun removeFriend(userId: Int, friendId: Int) {
        val deleted = db.query {
            Friendships.deleteWhere {
                (status eq FriendshipStatus.ACCEPTED) and between(userId, friendId)
            }
        }
        if (deleted == 0) throw ApiException(HttpStatusCode.NotFound, "Friend not found", swedish = "Vännen finns inte")
    }

    /**
     * Reminds [friendId] to drink. To keep it friendly, the same friend can only be nudged once
     * every [NUDGE_COOLDOWN_MS]; the cooldowns are kept in memory and start over when the server restarts.
     */
    suspend fun nudge(userId: Int, friendId: Int) {
        val areFriends = db.query {
            !Friendships.selectAll()
                .where { (Friendships.status eq FriendshipStatus.ACCEPTED) and between(userId, friendId) }
                .empty()
        }
        val user = users.findById(userId)
        if (!areFriends || user == null) throw ApiException(HttpStatusCode.NotFound, "Friend not found", swedish = "Vännen finns inte")

        if (!nudges.tryStart(userId to friendId)) {
            throw ApiException(HttpStatusCode.TooManyRequests, "You nudged them just now. Give them a few minutes.", swedish = "Du puffade nyss. Vänta några minuter.")
        }
        notifications.send(friendId, Notification.Nudge(user))
    }

    /** 128 random bits, base64url: impossible to guess, short enough for a QR code. */
    private fun newInviteCode(): String {
        val bytes = ByteArray(16).also { random.nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun between(a: Int, b: Int): Op<Boolean> =
        ((Friendships.requesterId eq a) and (Friendships.addresseeId eq b)) or
            ((Friendships.requesterId eq b) and (Friendships.addresseeId eq a))

    private fun Transaction.friendIdsQuery(userId: Int): List<Int> =
        Friendships.selectAll()
            .where {
                (Friendships.status eq FriendshipStatus.ACCEPTED) and
                    ((Friendships.requesterId eq userId) or (Friendships.addresseeId eq userId))
            }
            .map {
                if (it[Friendships.requesterId] == userId) it[Friendships.addresseeId] else it[Friendships.requesterId]
            }

    private fun Transaction.pendingRequest(requestId: Int): ResultRow? =
        Friendships.selectAll()
            .where { (Friendships.id eq requestId) and (Friendships.status eq FriendshipStatus.PENDING) }
            .singleOrNull()

    private fun Transaction.requestDto(requestId: Int): FriendRequestDto =
        requestDtos(Friendships.selectAll().where { Friendships.id eq requestId }.toList()).single()

    private fun Transaction.usersById(ids: Collection<Int>): Map<Int, UserDto> =
        if (ids.isEmpty()) emptyMap()
        else Users.selectAll().where { Users.id inList ids }.associate { it[Users.id] to it.toUserDto() }

    private fun Transaction.requestDtos(rows: List<ResultRow>): List<FriendRequestDto> {
        val usersById = usersById(rows.flatMap { listOf(it[Friendships.requesterId], it[Friendships.addresseeId]) }.toSet())
        return rows.map {
            FriendRequestDto(
                id = it[Friendships.id],
                from = usersById.getValue(it[Friendships.requesterId]),
                to = usersById.getValue(it[Friendships.addresseeId]),
                createdAt = it[Friendships.createdAt],
            )
        }
    }
}

/**
 * Lets something happen once per [periodMs] for each (from, to) pair of users. Kept in memory, so it starts over
 * when the server restarts.
 */
private class PairCooldown(private val periodMs: Long) {
    /** When each pair last went ahead. */
    private val last = ConcurrentHashMap<Pair<Int, Int>, Long>()

    /** True, and starts the cooldown, if [pair] is not cooling down. */
    fun tryStart(pair: Pair<Int, Int>, now: Long = System.currentTimeMillis()): Boolean {
        // Pairs that cooled down are only needed to say yes again, which a missing pair says too.
        if (last.size > PRUNE_ABOVE) last.values.removeIf { now - it >= periodMs }
        var allowed = false
        last.compute(pair) { _, previous ->
            allowed = previous == null || now - previous >= periodMs
            if (allowed) now else previous
        }
        return allowed
    }

    private companion object {
        const val PRUNE_ABOVE = 10_000
    }
}
