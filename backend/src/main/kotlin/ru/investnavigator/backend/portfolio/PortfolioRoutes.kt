package ru.investnavigator.backend.portfolio

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import ru.investnavigator.backend.Database
import ru.investnavigator.backend.auth.SessionStore
import ru.investnavigator.backend.planned

internal fun Route.portfolioRoutes(sessions: SessionStore, database: Database) {
    val portfolio = PortfolioStore(database)
    route("/portfolio") {
        get("/overview") { call.respond(portfolio.overview(sessions.owner(call).id)) }
        get("/positions") { call.respond(portfolio.positions(sessions.owner(call).id)) }
        get("/transactions") { call.respond(portfolio.transactions(sessions.owner(call).id)) }
        post("/transactions") {
            sessions.owner(call)
            planned()
        }
    }
}
