package ru.investnavigator.backend.auth

import com.google.gson.JsonObject
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import ru.investnavigator.api.models.Capabilities
import ru.investnavigator.api.models.ExperienceMode
import ru.investnavigator.api.models.SourceKind
import ru.investnavigator.backend.invalidRequest
import ru.investnavigator.backend.planned
import ru.investnavigator.backend.text

internal fun Route.profileRoutes(sessions: SessionStore) {
    route("/demo") {
        post("/sessions") {
            val payload = call.receive<JsonObject>()
            val mode = ExperienceMode.decode(payload.text("mode")) ?: invalidRequest()
            call.respond(HttpStatusCode.Created, sessions.create(mode))
        }
        post("/reset") {
            sessions.reset(sessions.owner(call).id)
            call.respond(HttpStatusCode.NoContent)
        }
    }

    get("/capabilities") {
        call.respond(Capabilities(demo = true, accounts = false, portfolioWrites = false, dataSource = SourceKind.SYNTHETIC))
    }

    route("/me") {
        get { call.respond(sessions.owner(call)) }
        patch {
            sessions.owner(call)
            planned()
        }
        for (path in listOf("/onboarding", "/risk-profile")) {
            get(path) {
                sessions.owner(call)
                planned()
            }
            put(path) {
                sessions.owner(call)
                planned()
            }
        }
    }

    route("/auth") {
        for (path in listOf("/register", "/verify-email", "/resend-verification", "/login", "/refresh", "/password/forgot", "/password/reset")) {
            post(path) { planned() }
        }
        post("/logout") {
            sessions.owner(call)
            planned()
        }
    }
}
