package ru.investnavigator.backend.assistant

import com.google.gson.JsonObject
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import ru.investnavigator.api.models.ExperienceMode
import ru.investnavigator.backend.ApiFailure
import ru.investnavigator.backend.Database
import ru.investnavigator.backend.auth.SessionStore
import ru.investnavigator.backend.invalidRequest
import ru.investnavigator.backend.market.instrumentId
import ru.investnavigator.backend.parseUuid
import ru.investnavigator.backend.planned
import ru.investnavigator.backend.text

internal fun Route.assistantRoutes(sessions: SessionStore, database: Database) {
    val assistant = AssistantStore(database)
    route("/chat/conversations") {
        get {
            sessions.owner(call)
            planned()
        }
        post {
            sessions.owner(call)
            planned()
        }
        route("/{conversationId}/messages") {
            get {
                val owner = sessions.owner(call)
                val conversation = parseUuid(call.parameters["conversationId"]) ?: invalidRequest()
                call.respond(assistant.messages(owner.id, conversation))
            }
            post {
                val owner = sessions.owner(call)
                val conversation = parseUuid(call.parameters["conversationId"]) ?: invalidRequest()
                val payload = call.receive<JsonObject>()
                val messageId = parseUuid(payload.text("id")) ?: invalidRequest()
                val question = payload.text("text")?.trim()?.takeIf { it.isNotEmpty() && it.codePointCount(0, it.length) <= 600 }
                    ?: invalidRequest()
                val preferredMode = payload.text("mode")
                val mode = if (preferredMode == null) owner.mode else ExperienceMode.decode(preferredMode) ?: invalidRequest()
                val instrument = instrumentId(payload.instrumentContext())
                call.respond(HttpStatusCode.Created, assistant.answer(owner, conversation, messageId, instrument, question, mode))
            }
        }
    }
}

private fun JsonObject.instrumentContext(): String? {
    val directId = text("instrumentId")
    val value = get("context")?.takeUnless { it.isJsonNull } ?: return directId
    if (!value.isJsonObject) invalidRequest()
    val context = value.asJsonObject
    return when (context.text("kind")) {
        "PORTFOLIO" -> throw ApiFailure(HttpStatusCode.UnprocessableEntity, "unsupported_context", "Учебный ответ доступен для SBER.")
        "INSTRUMENT" -> {
            val contextId = context.text("instrumentId") ?: invalidRequest()
            if (directId != null && directId != contextId) invalidRequest()
            contextId
        }
        else -> invalidRequest()
    }
}
