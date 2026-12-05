package org.erbeenjoyers.drinkwater.api

import kotlinx.serialization.Serializable

/**
 * An idea or a problem a user sends to whoever runs the server, who reads it in the admin panel. [platform] and
 * [appVersion] say which app it came from; the web app has no version of its own, it is the server's.
 */
@Serializable
data class FeedbackRequest(
    val text: String,
    val platform: DevicePlatform? = null,
    val appVersion: String? = null,
)

/** The longest [FeedbackRequest.text], in characters. */
const val MAX_FEEDBACK_LENGTH = 2000

/** How many messages a user can send in a day, so that a stuck button or a script can't fill the database. */
const val MAX_FEEDBACK_PER_DAY = 10
