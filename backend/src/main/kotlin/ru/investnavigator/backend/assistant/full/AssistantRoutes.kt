package ru.investnavigator.backend.assistant.full

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import ru.investnavigator.backend.ensureRequestId
import ru.investnavigator.backend.sendError
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

fun Route.assistantRoutes(
    service: AssistantService,
    requireOwner: suspend (ApplicationCall) -> AssistantOwner,
    respondError: suspend (ApplicationCall, AssistantException) -> Unit = ::respondAssistantError,
) {
    route("/v1/chat/conversations") {
        get {
            call.assistantRequest(requireOwner, respondError) { owner ->
                respondAssistant(service.conversations(owner))
            }
        }
        post {
            call.assistantRequest(requireOwner, respondError) { owner ->
                val json = body()
                val request = AssistantConversationRequest(
                    id = json.string("id", required = true).uuid(),
                    context = json.context() ?: invalidAssistantRequest(),
                    title = json.string("title"),
                )
                respondAssistant(service.create(owner, request), HttpStatusCode.Created)
            }
        }
        route("/{conversationId}/messages") {
            get {
                call.assistantRequest(requireOwner, respondError) { owner ->
                    respondAssistant(service.history(owner, parameters["conversationId"].uuid()))
                }
            }
            post {
                call.assistantRequest(requireOwner, respondError) { owner ->
                    val id = parameters["conversationId"].uuid()
                    val json = body()
                    val request = AssistantMessageRequest(
                        id = json.string("id", required = true).uuid(),
                        text = json.string("text", required = true) ?: invalidAssistantRequest(),
                        instrumentId = json.string("instrumentId"),
                        context = json.context(),
                        mode = json.string("mode")?.let { parseEnum<AssistantMode>(it) },
                        chartRange = json.string("chartRange")?.let { parseEnum<AssistantChartRange>(it) },
                        sessionDate = json.string("sessionDate")?.sessionDate(),
                    )
                    respondAssistant(service.send(owner, id, request), HttpStatusCode.Created)
                }
            }
        }
    }
}

private val routeGson = GsonBuilder().setStrictness(Strictness.STRICT).create()
private val canonicalUuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
private val isoDate = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
private const val MAX_BODY_BYTES = 4_096

private suspend fun ApplicationCall.assistantRequest(
    requireOwner: suspend (ApplicationCall) -> AssistantOwner,
    respondError: suspend (ApplicationCall, AssistantException) -> Unit,
    action: suspend ApplicationCall.(AssistantOwner) -> Unit,
) {
    ensureRequestId()
    try {
        val owner = requireOwner(this)
        if (request.queryParameters.names().isNotEmpty()) invalidAssistantRequest()
        action(owner)
    } catch (failure: AssistantException) {
        respondError(this, failure)
    }
}

private suspend fun ApplicationCall.body(): JsonObject {
    val packet = withTimeoutOrNull(1_500) { receiveChannel().readRemaining(MAX_BODY_BYTES + 1L) }
        ?: invalidAssistantRequest()
    val bytes = packet.readByteArray()
    if (bytes.size > MAX_BODY_BYTES) invalidAssistantRequest()
    val text = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        invalidAssistantRequest()
    }
    return try {
        routeGson.fromJson(text, JsonObject::class.java) ?: invalidAssistantRequest()
    } catch (_: JsonParseException) {
        invalidAssistantRequest()
    }
}

private fun JsonObject.string(name: String, required: Boolean = false): String? {
    val field = get(name)?.takeUnless(JsonElement::isJsonNull)
    if (field == null) {
        if (required) invalidAssistantRequest()
        return null
    }
    if (!field.isJsonPrimitive || !field.asJsonPrimitive.isString) invalidAssistantRequest()
    return field.asString
}

private fun JsonObject.context(): AssistantContext? {
    val field = get("context")?.takeUnless(JsonElement::isJsonNull) ?: return null
    if (!field.isJsonObject) invalidAssistantRequest()
    val context = field.asJsonObject
    val kind = context.string("kind", required = true) ?: invalidAssistantRequest()
    return AssistantContext(parseEnum(kind), context.string("instrumentId"))
}

private inline fun <reified T : Enum<T>> parseEnum(value: String): T =
    enumValues<T>().firstOrNull { it.name == value } ?: invalidAssistantRequest()

private fun String?.uuid(): UUID =
    if (this != null && canonicalUuid.matches(this)) UUID.fromString(this) else invalidAssistantRequest()

private fun String.sessionDate(): LocalDate {
    if (!isoDate.matches(this)) invalidAssistantRequest()
    return try {
        LocalDate.parse(this)
    } catch (_: DateTimeParseException) {
        invalidAssistantRequest()
    }
}

private suspend fun ApplicationCall.respondAssistant(body: Any, status: HttpStatusCode = HttpStatusCode.OK) {
    respondText(routeGson.toJson(body), ContentType.Application.Json, status)
}

private suspend fun respondAssistantError(call: ApplicationCall, failure: AssistantException) {
    call.sendError(failure.status, failure.code, failure.message)
}
