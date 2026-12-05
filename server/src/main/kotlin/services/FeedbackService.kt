package services

import database.Db
import database.Feedback
import database.Users
import io.ktor.http.HttpStatusCode
import kotlin.time.Duration.Companion.days
import org.erbeenjoyers.drinkwater.api.DevicePlatform
import org.erbeenjoyers.drinkwater.api.FeedbackRequest
import org.erbeenjoyers.drinkwater.api.MAX_FEEDBACK_LENGTH
import org.erbeenjoyers.drinkwater.api.MAX_FEEDBACK_PER_DAY
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*

/** A message from [FeedbackService], as the admin panel shows it. */
data class FeedbackEntry(
    val id: Int,
    val username: String,
    val text: String,
    val platform: DevicePlatform?,
    val appVersion: String?,
    val serverVersion: String,
    val createdAt: Long,
    val done: Boolean,
)

/** Ideas and problems users send from the app ([FeedbackRequest]), for whoever runs the server. */
class FeedbackService(private val db: Db, private val serverVersion: String) {
    suspend fun submit(userId: Int, request: FeedbackRequest, now: Long = System.currentTimeMillis()) {
        val text = request.text.trim()
        if (text.isEmpty()) {
            throw ApiException(HttpStatusCode.BadRequest, "Write something first", swedish = "Skriv något först")
        }
        if (text.length > MAX_FEEDBACK_LENGTH) {
            throw ApiException(
                HttpStatusCode.BadRequest,
                "Keep it under $MAX_FEEDBACK_LENGTH characters",
                swedish = "Håll det under $MAX_FEEDBACK_LENGTH tecken",
            )
        }
        db.query {
            val sentToday = Feedback.selectAll()
                .where { (Feedback.userId eq userId) and (Feedback.createdAt greater now - 1.days.inWholeMilliseconds) }
                .count()
            if (sentToday >= MAX_FEEDBACK_PER_DAY) {
                throw ApiException(
                    HttpStatusCode.TooManyRequests,
                    "You have sent a lot today, try again tomorrow",
                    swedish = "Du har skickat många i dag, försök igen i morgon",
                )
            }
            Feedback.insert {
                it[Feedback.userId] = userId
                it[Feedback.text] = text
                it[platform] = request.platform
                // Only shown, so a version that is too long is cut rather than refused.
                it[appVersion] = request.appVersion?.trim()?.take(32)?.ifEmpty { null }
                it[Feedback.serverVersion] = this@FeedbackService.serverVersion.take(64)
                it[createdAt] = now
            }
        }
    }

    /** Everything sent, newest first. */
    suspend fun all(): List<FeedbackEntry> = db.query {
        (Feedback innerJoin Users).selectAll()
            .orderBy(Feedback.createdAt, SortOrder.DESC)
            .map {
                FeedbackEntry(
                    id = it[Feedback.id],
                    username = it[Users.username],
                    text = it[Feedback.text],
                    platform = it[Feedback.platform],
                    appVersion = it[Feedback.appVersion],
                    serverVersion = it[Feedback.serverVersion],
                    createdAt = it[Feedback.createdAt],
                    done = it[Feedback.done],
                )
            }
    }

    /** How many have not been marked done. */
    suspend fun newCount(): Int = db.query { Feedback.selectAll().where { Feedback.done eq false }.count().toInt() }

    /** False if there is no such message. */
    suspend fun setDone(id: Int, done: Boolean): Boolean = db.query {
        Feedback.update({ Feedback.id eq id }) { it[Feedback.done] = done } > 0
    }

    /** False if there is no such message. */
    suspend fun delete(id: Int): Boolean = db.query { Feedback.deleteWhere { Feedback.id eq id } > 0 }
}
