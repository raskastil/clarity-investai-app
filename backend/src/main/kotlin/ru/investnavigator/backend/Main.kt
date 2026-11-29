package ru.investnavigator.backend

import com.google.gson.JsonParseException
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.gson.GsonConverter
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import ru.investnavigator.api.infrastructure.Serializer
import ru.investnavigator.api.models.Health
import ru.investnavigator.backend.assistant.assistantRoutes
import ru.investnavigator.backend.auth.SessionStore
import ru.investnavigator.backend.auth.profileRoutes
import ru.investnavigator.backend.market.SyntheticMarket
import ru.investnavigator.backend.market.marketRoutes
import ru.investnavigator.backend.portfolio.portfolioRoutes
import java.sql.SQLException
import java.util.UUID

fun main() {
    val host = System.getenv("INVEST_HOST") ?: "127.0.0.1"
    val port = (System.getenv("INVEST_PORT") ?: "8080").toInt()
    val jdbcUrl = System.getenv("INVEST_JDBC_URL") ?: "jdbc:postgresql://127.0.0.1:5432/invest"
    val user = System.getenv("INVEST_DB_USER") ?: "invest"
    val password = System.getenv("INVEST_DB_PASSWORD") ?: "invest-local-only"

    Database(jdbcUrl, user, password).use { database ->
        embeddedServer(Netty, host = host, port = port) { investApp(database) }.start(wait = true)
    }
}

internal fun Application.investApp(database: Database) {
    val market = SyntheticMarket(database)
    val sessions = SessionStore(database)
    val contract = asset("openapi.yaml")
    val docs = asset("api-docs.html")
    val swaggerCss = asset("META-INF/resources/webjars/swagger-ui/5.20.0/swagger-ui.css")
    val swaggerJs = asset("META-INF/resources/webjars/swagger-ui/5.20.0/swagger-ui-bundle.js")

    intercept(ApplicationCallPipeline.Plugins) {
        val requestId = parseUuid(call.request.headers[requestIdHeader]) ?: UUID.randomUUID()
        call.attributes.put(requestIdKey, requestId)
        call.response.header(requestIdHeader, requestId.toString())
        if (call.request.path().startsWith("/v1/")) {
            call.response.header(HttpHeaders.CacheControl, "no-store")
        }
    }

    install(ContentNegotiation) { register(ContentType.Application.Json, GsonConverter(Serializer.gson)) }
    install(StatusPages) {
        exception<ApiFailure> { call, error ->
            if (error.status == HttpStatusCode.Unauthorized) {
                call.response.header(HttpHeaders.WWWAuthenticate, "Bearer")
            }
            call.sendError(error.status, error.code, error.message)
        }
        exception<BadRequestException> { call, _ ->
            call.sendError(HttpStatusCode.BadRequest, "invalid_request", "Проверьте данные запроса.")
        }
        exception<ContentTransformationException> { call, _ ->
            call.sendError(HttpStatusCode.BadRequest, "invalid_request", "Проверьте данные запроса.")
        }
        exception<JsonParseException> { call, _ ->
            call.sendError(HttpStatusCode.BadRequest, "invalid_request", "Проверьте данные запроса.")
        }
        exception<Exception> { call, error ->
            if (error is CancellationException) throw error
            this@investApp.environment.log.error("Request failed: {}", call.attributes[requestIdKey], error)
            call.sendError(HttpStatusCode.InternalServerError, "internal_error", "Не удалось выполнить запрос.")
        }
    }

    routing {
        get("/health/live") { call.respond(Health(Health.Status.ok)) }
        get("/health/ready") {
            val ready = try {
                database.read { connection ->
                    connection.rows(
                        "SELECT 1 FROM synthetic_snapshot WHERE singleton AND EXISTS (SELECT 1 FROM demo_position_seed)"
                    ) { it.getInt(1) }.singleOrNull() == 1
                }
            } catch (_: SQLException) {
                false
            }
            if (ready) call.respond(Health(Health.Status.ok))
            else call.sendError(HttpStatusCode.ServiceUnavailable, "unavailable", "База данных не готова.")
        }
        get("/openapi.yaml") { call.respondBytes(contract, ContentType.parse("application/yaml")) }
        get("/docs") { call.respondBytes(docs, ContentType.parse("text/html; charset=utf-8")) }
        get("/docs/assets/swagger-ui.css") { call.respondBytes(swaggerCss, ContentType.Text.CSS) }
        get("/docs/assets/swagger-ui-bundle.js") {
            call.respondBytes(swaggerJs, ContentType.parse("application/javascript"))
        }
        route("/v1") {
            profileRoutes(sessions)
            marketRoutes(sessions, market)
            portfolioRoutes(sessions, database)
            assistantRoutes(sessions, database)
        }
    }
}

private fun Application.asset(path: String): ByteArray =
    checkNotNull(javaClass.classLoader.getResourceAsStream(path)) { "Missing resource $path" }.use { it.readBytes() }
