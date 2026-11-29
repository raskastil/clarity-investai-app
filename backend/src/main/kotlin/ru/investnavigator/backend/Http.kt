package ru.investnavigator.backend

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.util.AttributeKey
import ru.investnavigator.api.infrastructure.Serializer
import ru.investnavigator.api.models.Error
import java.util.UUID

private val requestIdKey = AttributeKey<String>("InvestRequestId")
private const val requestIdHeader = "X-Request-ID"

internal fun ApplicationCall.ensureRequestId(): String {
    attributes.getOrNull(requestIdKey)?.let { return it }
    val incoming = request.headers[requestIdHeader]
    val requestId = incoming?.takeIf { parseUuid(it) != null } ?: UUID.randomUUID().toString()
    attributes.put(requestIdKey, requestId)
    response.header(requestIdHeader, requestId)
    return requestId
}

internal suspend fun ApplicationCall.sendError(status: HttpStatusCode, code: String, message: String) {
    if (status == HttpStatusCode.Unauthorized) response.header(HttpHeaders.WWWAuthenticate, "Bearer")
    val requestId = ensureRequestId()
    val error = Serializer.gson.toJsonTree(Error(code, message, UUID.fromString(requestId))).asJsonObject
    error.addProperty("requestId", requestId)
    respondText(Serializer.gson.toJson(error), ContentType.Application.Json, status)
}

internal fun parseUuid(value: String?): UUID? {
    if (value?.length != 36) return null
    val id = runCatching { UUID.fromString(value) }.getOrNull()
    return id?.takeIf { it.toString().equals(value, ignoreCase = true) }
}
