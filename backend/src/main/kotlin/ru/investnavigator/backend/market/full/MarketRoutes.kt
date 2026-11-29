package ru.investnavigator.backend.market.full

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.investnavigator.api.models.CandleInterval

/**
 * Mount at the application root. A null dataset means the resolver already sent its response.
 * Error responses use the application's request ID and normal contract error mapping.
 */
fun Route.installMarketRoutes(
    service: MarketService,
    resolveDemo: suspend (ApplicationCall) -> Boolean?,
    respondError: suspend (ApplicationCall, HttpStatusCode, String) -> Unit
) {
    get("/v1/markets") {
        val demo = resolveDemo(call) ?: return@get
        call.respond(withContext(Dispatchers.IO) { service.markets(demo) })
    }
    get("/v1/instruments") {
        val demo = resolveDemo(call) ?: return@get
        call.respond(withContext(Dispatchers.IO) { service.instruments(demo) })
    }
    route("/v1/instruments/{instrumentId}") {
        get {
            val demo = resolveDemo(call) ?: return@get
            val id = call.marketInstrumentId(respondError) ?: return@get
            val instrument = withContext(Dispatchers.IO) {
                service.instrument(demo, id)?.copy(quantityIncrement = service.quantityIncrement(demo, id)?.text())
            }
            if (instrument == null) respondError(call, HttpStatusCode.NotFound, "not_found")
            else call.respond(instrument)
        }
        get("/quote") {
            val demo = resolveDemo(call) ?: return@get
            val id = call.marketInstrumentId(respondError) ?: return@get
            val quote = withContext(Dispatchers.IO) { service.quote(demo, id) }
            if (quote == null) respondError(call, HttpStatusCode.NotFound, "not_found")
            else call.respond(quote)
        }
        get("/candles") {
            val demo = resolveDemo(call) ?: return@get
            val id = call.marketInstrumentId(respondError) ?: return@get
            val requested = call.request.queryParameters["interval"] ?: "1D"
            val interval = CandleInterval.entries.find { it.value == requested }
            if (interval == null) {
                respondError(call, HttpStatusCode.BadRequest, "invalid_request")
                return@get
            }
            val candles = withContext(Dispatchers.IO) { service.candles(demo, id, interval) }
            if (candles == null) respondError(call, HttpStatusCode.NotFound, "not_found")
            else call.respond(candles)
        }
    }
}

private val instrumentIdPattern = Regex("[A-Z0-9]+:[A-Z0-9]+:[A-Z0-9]+")

private suspend fun ApplicationCall.marketInstrumentId(
    respondError: suspend (ApplicationCall, HttpStatusCode, String) -> Unit
): String? {
    val id = parameters["instrumentId"]
    if (id != null && instrumentIdPattern.matches(id)) return id
    respondError(this, HttpStatusCode.BadRequest, "invalid_request")
    return null
}
