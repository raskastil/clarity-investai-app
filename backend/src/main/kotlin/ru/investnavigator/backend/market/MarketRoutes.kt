package ru.investnavigator.backend.market

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import ru.investnavigator.api.models.CandleInterval
import ru.investnavigator.backend.auth.SessionStore
import ru.investnavigator.backend.invalidRequest

private val instrumentIdFormat = Regex("^[A-Z0-9]+:[A-Z0-9]+:[A-Z0-9]+$")

internal fun Route.marketRoutes(sessions: SessionStore, market: SyntheticMarket) {
    get("/markets") {
        sessions.owner(call)
        call.respond(market.listMarkets())
    }
    route("/instruments") {
        get {
            sessions.owner(call)
            call.respond(market.listInstruments())
        }
        route("/{instrumentId}") {
            get {
                sessions.owner(call)
                call.respond(market.instrument(instrumentId(call.parameters["instrumentId"])))
            }
            get("/quote") {
                sessions.owner(call)
                call.respond(market.quote(instrumentId(call.parameters["instrumentId"])))
            }
            get("/candles") {
                sessions.owner(call)
                val interval = call.request.queryParameters["interval"] ?: CandleInterval._1D.value
                if (interval != CandleInterval._1D.value) invalidRequest()
                call.respond(market.candles(instrumentId(call.parameters["instrumentId"]), CandleInterval._1D))
            }
        }
    }
}

internal fun instrumentId(value: String?): String =
    value?.takeIf(instrumentIdFormat::matches) ?: invalidRequest()
