package ru.investnavigator.backend.portfolio

import ru.investnavigator.api.models.Allocation
import ru.investnavigator.api.models.FxEvidence
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.InstrumentKind
import ru.investnavigator.api.models.Overview
import ru.investnavigator.api.models.PortfolioCoverage
import ru.investnavigator.api.models.PortfolioInsight
import ru.investnavigator.api.models.Position
import ru.investnavigator.api.models.TradeSide
import ru.investnavigator.api.models.Transaction
import ru.investnavigator.backend.Database
import ru.investnavigator.backend.market.decimal
import ru.investnavigator.backend.market.money
import ru.investnavigator.backend.market.percentOf
import ru.investnavigator.backend.market.rub
import ru.investnavigator.backend.market.syntheticSource
import ru.investnavigator.backend.market.toInstrument
import ru.investnavigator.backend.rows
import ru.investnavigator.backend.update
import ru.investnavigator.backend.utc
import java.math.BigDecimal
import java.sql.Connection
import java.util.UUID

internal class PortfolioStore(private val database: Database) {
    suspend fun overview(ownerId: UUID): Overview = database.transaction { connection ->
        connection.transactionIsolation = Connection.TRANSACTION_REPEATABLE_READ
        val positions = connection.getPositions(ownerId)
        val openValue = positions.sumOf(Holding::value)
        val costBasis = positions.sumOf(Holding::costBasis)
        val gain = openValue.subtract(costBasis)
        val allocation = positions.groupBy { it.instrument.kind }.map { (kind, group) ->
            Allocation(kind, group.sumOf(Holding::value).percentOf(openValue, scale = 0))
        }.sortedBy { it.kind.ordinal }
        val realized = connection.rows(
            "SELECT COALESCE(SUM(realized_gain_rub), 0) FROM portfolio_transaction WHERE owner_id = ?", ownerId
        ) { it.getBigDecimal(1) }.single()

        Overview(
            openValue = openValue.money(),
            costBasis = costBasis.money(),
            unrealizedGain = gain.money(),
            unrealizedPercent = gain.percentOf(costBasis),
            realizedGain = realized.money(),
            allocation = allocation,
            source = connection.syntheticSource(),
            coverage = PortfolioCoverage(positions.size, positions.size),
            insights = allocation.firstOrNull { it.kind == InstrumentKind.STOCK }?.let {
                listOf(PortfolioInsight("allocation", "Акции составляют ${it.percent} % учебного портфеля."))
            }
        )
    }

    suspend fun positions(ownerId: UUID): List<Position> = database.read { connection ->
        val source = connection.syntheticSource()
        connection.getPositions(ownerId).map { holding ->
            Position(
                instrument = holding.instrument,
                quantity = holding.quantity.decimal(),
                costBasis = holding.costBasis.money(),
                value = holding.value.money(),
                fxToBase = holding.fx.decimal(),
                fxEvidence = if (holding.instrument.currency == rub) null
                    else FxEvidence(holding.instrument.currency, rub, holding.fx.decimal(), source)
            )
        }
    }

    suspend fun transactions(ownerId: UUID): List<Transaction> = database.read { connection ->
        connection.rows(
            "SELECT * FROM portfolio_transaction WHERE owner_id = ? ORDER BY executed_at DESC, id", ownerId
        ) { row ->
            val currency = row.getString("currency")
            Transaction(
                id = row.getObject("id", UUID::class.java),
                instrumentId = row.getString("instrument_id"),
                side = TradeSide.valueOf(row.getString("side")),
                quantity = row.getBigDecimal("quantity").decimal(),
                unitPrice = row.getBigDecimal("unit_price").money(currency),
                fee = row.getBigDecimal("fee").money(currency),
                timestamp = row.utc("executed_at"),
                recordedAt = row.utc("recorded_at"),
                realizedGain = row.getBigDecimal("realized_gain_rub")?.money()
            )
        }
    }

    private data class Holding(
        val instrument: Instrument,
        val quantity: BigDecimal,
        val costBasis: BigDecimal,
        val value: BigDecimal,
        val fx: BigDecimal
    )

    private fun Connection.getPositions(ownerId: UUID) = rows(
        """
        SELECT i.*, p.quantity, p.cost_basis_rub FROM portfolio_position p
        JOIN instrument i ON i.id = p.instrument_id
        WHERE p.owner_id = ?
        ORDER BY CASE WHEN i.id = 'MOEX:TQBR:SBER' THEN 0 ELSE 1 END, i.kind DESC, i.symbol
        """.trimIndent(), ownerId
    ) { row ->
        val quantity = row.getBigDecimal("quantity")
        val fx = row.getBigDecimal("fx_to_rub")
        Holding(row.toInstrument(), quantity, row.getBigDecimal("cost_basis_rub"),
            quantity.multiply(row.getBigDecimal("price")).multiply(fx), fx)
    }
}

internal fun Connection.restoreSeedPortfolio(ownerId: UUID) {
    update("DELETE FROM portfolio_position WHERE owner_id = ?", ownerId)
    update("DELETE FROM portfolio_transaction WHERE owner_id = ?", ownerId)
    update(
        """
        INSERT INTO portfolio_position (owner_id, instrument_id, quantity, cost_basis_rub)
        SELECT ?, instrument_id, quantity, cost_basis_rub FROM demo_position_seed
        """.trimIndent(), ownerId
    )
    update(
        """
        INSERT INTO portfolio_transaction
            (owner_id, id, instrument_id, side, quantity, unit_price, fee, currency, executed_at, recorded_at)
        SELECT ?, s.transaction_id, s.instrument_id, 'BUY', s.quantity, s.unit_price, 0, i.currency, s.acquired_at, s.acquired_at
        FROM demo_position_seed s JOIN instrument i ON i.id = s.instrument_id
        """.trimIndent(), ownerId
    )
}
