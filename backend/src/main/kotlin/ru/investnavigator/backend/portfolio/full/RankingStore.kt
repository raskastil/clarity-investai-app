package ru.investnavigator.backend.portfolio.full

import ru.investnavigator.api.models.MonthlyRanking
import ru.investnavigator.backend.auth.full.CurrentOwner
import ru.investnavigator.backend.auth.full.invalid
import ru.investnavigator.backend.auth.full.query
import ru.investnavigator.backend.auth.full.transaction
import ru.investnavigator.backend.auth.full.update
import ru.investnavigator.ranking.MonthlySales
import ru.investnavigator.ranking.Participant
import ru.investnavigator.ranking.monthlyStandings
import ru.investnavigator.ranking.rankingMonth
import ru.investnavigator.ranking.rankingZone
import java.sql.Connection
import java.sql.ResultSet
import java.time.Clock
import java.util.UUID
import javax.sql.DataSource

internal class RankingStore(
    private val data: DataSource,
    private val clock: Clock,
    private val entryFrom: (ResultSet) -> LedgerEntry,
) {
    fun participate(owner: CurrentOwner, alias: String?): MonthlyRanking {
        if (owner.demo) invalid("Демо-портфель участвует только в учебном рейтинге.")
        val name = alias?.trim()
        if (name != null && !publicName.matches(name)) invalid("Введите публичный псевдоним от 2 до 24 символов.")
        data.connection.use { it.update("UPDATE demo_owner SET ranking_alias = ? WHERE id = ?", name, owner.id) }
        return read(owner)
    }

    fun read(owner: CurrentOwner): MonthlyRanking = data.transaction { db ->
        db.transactionIsolation = Connection.TRANSACTION_REPEATABLE_READ
        val month = rankingMonth(clock)
        val start = month.atDay(1).atStartOfDay(rankingZone).toInstant()
        val end = month.plusMonths(1).atDay(1).atStartOfDay(rankingZone).toInstant()
        val ownAlias = db.query("SELECT ranking_alias FROM demo_owner WHERE id = ?", owner.id) {
            check(it.next())
            it.getString(1)
        }
        val scores = mutableMapOf<UUID, MonthlySales>()
        val aliases = mutableMapOf<UUID, String>()
        // Replay only instruments sold this month. Purchases before the month still contribute to average cost.
        db.query(
            """
            WITH sold AS (
                SELECT DISTINCT s.owner_id, s.instrument_id, o.ranking_alias
                FROM portfolio_transaction s JOIN demo_owner o ON s.owner_id = o.id
                WHERE s.side = 'SELL' AND s.executed_at >= ? AND s.executed_at < ?
                  AND (o.id = ? OR (? AND o.owner_type = 'REGISTERED' AND o.ranking_alias IS NOT NULL))
            )
            SELECT t.*, i.symbol, i.name, i.kind, i.market_id, i.currency AS instrument_currency, sold.ranking_alias
            FROM sold JOIN portfolio_transaction t USING (owner_id, instrument_id)
            JOIN portfolio_ledger_instrument i ON i.id = t.instrument_id
            WHERE t.executed_at < ?
            ORDER BY t.owner_id, t.instrument_id, t.executed_at, t.executed_submicro, t.ledger_order
            """.trimIndent(),
            start, end, owner.id, !owner.demo, end,
        ) { rows ->
            var lastOwner: UUID? = null
            var holding: Holding? = null
            while (rows.next()) {
                val id = rows.getObject("owner_id", UUID::class.java)
                val entry = entryFrom(rows)
                if (id != lastOwner || holding?.instrument?.id != entry.instrument.id) holding = Holding(entry.instrument)
                lastOwner = id
                // Immutable execution FX. A missing historical conversion makes the sale ineligible.
                val fx = Conversion.forEvidence(entry.currency, "RUB", entry.tradeFx["RUB"])
                val gain = holding.apply(entry, fx)
                if (gain != null && fx != null && entry.executedAt >= start) {
                    val net = fx.apply(entry.gross - entry.fee)
                    scores.getOrPut(id, ::MonthlySales).add(fx.apply(entry.gross), net, net - gain)
                    rows.getString("ranking_alias")?.let { aliases[id] = it }
                }
            }
        }
        val peers = scores.mapNotNull { (id, sales) ->
            val total = sales.result()
            val percent = total.returnPercent ?: return@mapNotNull null
            val name = aliases[id]?.takeIf { id != owner.id } ?: return@mapNotNull null
            Participant(id.toString(), name, total.sales, percent.toBigDecimal())
        }
        monthlyStandings(month, owner.demo, owner.id, (scores[owner.id] ?: MonthlySales()).result(), ownAlias, peers)
    }

    private companion object {
        val publicName = Regex("""[\p{L}\p{N}][\p{L}\p{N} _-]{1,23}""")
    }
}
