package routes

import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import org.erbeenjoyers.drinkwater.api.FeedbackRequest
import services.FeedbackService

fun Route.feedbackRoutes(feedback: FeedbackService) {
    authenticate {
        post("/me/feedback") {
            feedback.submit(call.userId, call.receive<FeedbackRequest>())
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
