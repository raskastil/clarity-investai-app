package ru.investnavigator.backend

import com.google.gson.JsonObject
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.util.AttributeKey
import ru.investnavigator.api.models.Error
import java.util.UUID

internal val requestIdKey = AttributeKey<UUID>("InvestRequestId")
internal const val requestIdHeader = "X-Request-ID"

internal class ApiFailure(val status: HttpStatusCode, val code: String, override val message: String) :
    RuntimeException(message)

internal fun invalidRequest(): Nothing =
    throw ApiFailure(HttpStatusCode.BadRequest, "invalid_request", "Проверьте данные запроса.")

internal fun notFound(): Nothing =
    throw ApiFailure(HttpStatusCode.NotFound, "not_found", "Ресурс не найден.")

internal fun unauthorized(): Nothing =
    throw ApiFailure(HttpStatusCode.Unauthorized, "unauthorized", "Откройте учебную сессию.")

internal fun planned(): Nothing =
    throw ApiFailure(HttpStatusCode.NotImplemented, "not_implemented", "Операция запланирована.")

internal fun conflict(): Nothing =
    throw ApiFailure(HttpStatusCode.Conflict, "conflict", "Ключ уже использован для другого запроса.")

internal suspend fun ApplicationCall.sendError(status: HttpStatusCode, code: String, message: String) =
    respond(status, Error(code, message, attributes[requestIdKey]))

internal fun parseUuid(value: String?): UUID? {
    if (value?.length != 36) return null
    val id = runCatching { UUID.fromString(value) }.getOrNull()
    return id?.takeIf { it.toString().equals(value, ignoreCase = true) }
}

internal fun JsonObject.text(name: String): String? {
    val value = get(name) ?: return null
    if (value.isJsonNull) return null
    if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) invalidRequest()
    return value.asString
}
