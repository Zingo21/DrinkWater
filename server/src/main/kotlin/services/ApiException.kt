package services

import io.ktor.http.HttpStatusCode
import org.erbeenjoyers.drinkwater.api.Language

/**
 * Thrown by services; StatusPages turns it into an [org.erbeenjoyers.drinkwater.api.ErrorResponse] in the language the
 * request asks for (`Accept-Language`, which the apps set to theirs). [message] is the English, also for logs; give
 * [swedish] for every message the apps show. Ones only a broken client sees can stay English.
 */
class ApiException(
    val status: HttpStatusCode,
    override val message: String,
    private val swedish: String = message,
) : RuntimeException(message) {
    fun message(language: Language): String = when (language) {
        Language.English -> message
        Language.Swedish -> swedish
    }
}
