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
import ru.investnavigator.backend.auth.full.CurrentOwner

/**
 * Mount at the application root and resolve the authenticated owner for each lookup.
 * Error responses use the application's request ID and normal contract error mapping.
 */
fun Route.installMarketRoutes(
    service: MarketService,
    requireOwner: suspend (ApplicationCall) -> CurrentOwner,
    respondError: suspend (ApplicationCall, HttpStatusCode, String) -> Unit
) {
    get("/v1/markets") {
        val demo = requireOwner(call).syntheticDataset
        call.respond(withContext(Dispatchers.IO) { service.markets(demo) })
    }
    get("/v1/instruments") {
        val demo = requireOwner(call).syntheticDataset
        call.respond(withContext(Dispatchers.IO) { service.instruments(demo) })
    }
    route("/v1/instruments/{instrumentId}") {
        get {
            val demo = requireOwner(call).syntheticDataset
            val id = call.marketInstrumentId(respondError) ?: return@get
            val instrument = withContext(Dispatchers.IO) {
                service.instrument(demo, id)?.copy(quantityIncrement = service.quantityIncrement(demo, id)?.text())
            }
            if (instrument == null) respondError(call, HttpStatusCode.NotFound, "not_found")
            else call.respond(instrument)
        }
        get("/quote") {
            val demo = requireOwner(call).syntheticDataset
            val id = call.marketInstrumentId(respondError) ?: return@get
            val quote = withContext(Dispatchers.IO) { service.quote(demo, id) }
            if (quote == null) respondError(call, HttpStatusCode.NotFound, "not_found")
            else call.respond(quote)
        }
        get("/order-book") {
            val owner = requireOwner(call)
            val id = call.marketInstrumentId(respondError) ?: return@get
            val requested = call.request.queryParameters.getAll("limit")
            val limit = if (requested == null) DEFAULT_ORDER_BOOK_LIMIT else requested.singleOrNull()?.toIntOrNull()
            if (limit == null || limit !in 1..MAX_ORDER_BOOK_LEVELS) {
                respondError(call, HttpStatusCode.BadRequest, "invalid_request")
                return@get
            }
            val book = withContext(Dispatchers.IO) { service.orderBook(owner.demo, owner.syntheticDataset, id, limit) }
            if (book == null) respondError(call, HttpStatusCode.NotFound, "not_found")
            else call.respond(book)
        }
        get("/candles") {
            val demo = requireOwner(call).syntheticDataset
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
