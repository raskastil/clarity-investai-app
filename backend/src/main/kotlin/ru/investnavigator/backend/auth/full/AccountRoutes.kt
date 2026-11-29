package ru.investnavigator.backend.auth.full

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.application
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import ru.investnavigator.api.models.Error
import ru.investnavigator.api.models.ExperienceMode
import ru.investnavigator.backend.portfolio.full.parseTrade
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID

fun Route.accountRoutes(feature: AccountsFeature) {
    application.monitor.subscribe(ApplicationStopped) { feature.close() }
    route("/v1") {
        route("/auth") {
            post("/register") {
                call.accountResponse(HttpStatusCode.Accepted) {
                    val body = call.jsonBody()
                    feature.register(body.email(), newPassword(body.string("password", 256)))
                }
            }
            post("/verify-email") {
                call.accountResponse(HttpStatusCode.NoContent) {
                    feature.accounts.verify(call.jsonBody().string("token", 128))
                }
            }
            post("/resend-verification") {
                call.accountResponse(HttpStatusCode.Accepted) {
                    feature.deliver(call.jsonBody().email(), AccountEmailPurpose.VERIFY)
                }
            }
            post("/login") {
                call.accountResponse {
                    val body = call.jsonBody()
                    feature.accounts.login(body.email(), body.string("password", 256))
                }
            }
            post("/refresh") {
                call.accountResponse {
                    feature.accounts.refresh(call.jsonBody().string("refreshToken", 128))
                }
            }
            post("/logout") {
                call.accountResponse(HttpStatusCode.NoContent) {
                    val owner = feature.requireOwner(call)
                    feature.accounts.logout(owner, call.jsonBody().string("refreshToken", 128))
                }
            }
            post("/password/forgot") {
                call.accountResponse(HttpStatusCode.Accepted) {
                    feature.deliver(call.jsonBody().email(), AccountEmailPurpose.RESET)
                }
            }
            post("/password/reset") {
                call.accountResponse(HttpStatusCode.NoContent) {
                    val body = call.jsonBody()
                    feature.accounts.resetPassword(body.string("token", 128), newPassword(body.string("newPassword", 256)))
                }
            }
        }
        post("/demo/sessions") {
            call.accountResponse(HttpStatusCode.Created) {
                feature.demo(parseEnum<ExperienceMode>(call.jsonBody().string("mode", 12)))
            }
        }
        post("/demo/reset") {
            call.accountResponse(HttpStatusCode.NoContent) { feature.portfolio.reset(feature.requireOwner(call)) }
        }
        get("/capabilities") {
            call.accountResponse { feature.capabilities() }
        }
        route("/me") {
            get {
                call.accountResponse { feature.profiles.read(feature.requireOwner(call)) }
            }
            patch {
                call.accountResponse { feature.profiles.patch(feature.requireOwner(call), call.jsonBody()) }
            }
            get("/onboarding") {
                call.accountResponse { feature.profiles.onboarding(feature.requireOwner(call)) }
            }
            put("/onboarding") {
                call.accountResponse { feature.profiles.saveOnboarding(feature.requireOwner(call), call.jsonBody()) }
            }
            get("/risk-profile") {
                call.accountResponse { feature.profiles.risk(feature.requireOwner(call)) }
            }
            put("/risk-profile") {
                call.accountResponse { feature.profiles.saveRisk(feature.requireOwner(call), call.jsonBody()) }
            }
        }
        route("/portfolio") {
            get("/overview") {
                call.accountResponse { feature.portfolio.overview(feature.requireOwner(call)) }
            }
            get("/positions") {
                call.accountResponse { feature.portfolio.positions(feature.requireOwner(call)) }
            }
            get("/transactions") {
                call.accountResponse { feature.portfolio.transactions(feature.requireOwner(call)) }
            }
            post("/transactions") {
                call.accountResponse(HttpStatusCode.Created) {
                    val owner = feature.requireOwner(call)
                    feature.portfolio.create(owner, parseTrade(call.jsonBody()))
                }
            }
        }
    }
}

private suspend fun ApplicationCall.accountResponse(
    status: HttpStatusCode = HttpStatusCode.OK,
    action: suspend () -> Any,
) {
    val idHeader = "X-Request-ID"
    val requestId = response.headers[idHeader]?.takeIf { parseUuid(it) != null } ?: run {
        val incoming = request.headers[idHeader]?.takeIf { parseUuid(it) != null }
        (incoming ?: UUID.randomUUID().toString()).also { response.header(idHeader, it) }
    }
    if (response.headers[HttpHeaders.CacheControl] == null) response.header(HttpHeaders.CacheControl, "no-store")
    try {
        val result = withContext(Dispatchers.IO) { action() }
        if (result == Unit) respond(status) else respondText(accountJson.toJson(result), ContentType.Application.Json, status)
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: AccountFault) {
        sendError(failure.status, failure.code, requireNotNull(failure.message), requestId)
    } catch (_: Exception) {
        sendError(HttpStatusCode.InternalServerError, "internal_error", "Не удалось выполнить запрос.", requestId)
    }
}

private suspend fun ApplicationCall.sendError(status: HttpStatusCode, code: String, message: String, requestId: String) {
    val error = Error(code, message, UUID.fromString(requestId))
    val body = accountJson.toJsonTree(error).asJsonObject.apply { addProperty("requestId", requestId) }
    respondText(accountJson.toJson(body), ContentType.Application.Json, status)
}

private suspend fun ApplicationCall.jsonBody(): JsonObject {
    val limit = 16_384
    val bytes = receiveChannel().readRemaining(limit + 1L).readByteArray()
    if (bytes.size > limit) invalid("Превышен допустимый размер запроса.")
    return try {
        val body = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        JsonReader(body.reader()).use { reader ->
            reader.strictness = Strictness.STRICT
            val parsed = JsonParser.parseReader(reader)
            if (!parsed.isJsonObject || reader.peek() != JsonToken.END_DOCUMENT) invalid()
            parsed.asJsonObject
        }
    } catch (_: JsonParseException) {
        invalid()
    } catch (_: IOException) {
        invalid()
    }
}

private fun JsonObject.email() = normalizeEmail(string("email", 254))
