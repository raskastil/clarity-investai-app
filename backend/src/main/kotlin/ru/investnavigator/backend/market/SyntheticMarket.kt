package ru.investnavigator.backend.market

import ru.investnavigator.api.models.Candle
import ru.investnavigator.api.models.CandleInterval
import ru.investnavigator.api.models.CandleSeries
import ru.investnavigator.api.models.ChangePeriod
import ru.investnavigator.api.models.DataSource
import ru.investnavigator.api.models.FreshnessStatus
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.InstrumentKind
import ru.investnavigator.api.models.Market
import ru.investnavigator.api.models.MarketCapabilities
import ru.investnavigator.api.models.Money
import ru.investnavigator.api.models.Quote
import ru.investnavigator.api.models.SourceKind
import ru.investnavigator.backend.Database
import ru.investnavigator.backend.notFound
import ru.investnavigator.backend.rows
import ru.investnavigator.backend.utc
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Connection
import java.sql.ResultSet
import java.time.LocalDate

internal const val sberId = "MOEX:TQBR:SBER"
internal const val rub = "RUB"

internal class SyntheticMarket(private val database: Database) {
    suspend fun listMarkets(): List<Market> = database.read { connection ->
        connection.rows(
            """
            SELECT m.id, m.name,
                   EXISTS (SELECT 1 FROM instrument i JOIN synthetic_candle c ON c.instrument_id = i.id
                           WHERE i.market_id = m.id) AS has_candles,
                   EXISTS (SELECT 1 FROM instrument i WHERE i.market_id = m.id AND i.currency <> 'RUB') AS has_fx
            FROM market m ORDER BY m.id
            """.trimIndent()
        ) { row ->
            Market(row.getString("id"), row.getString("name"),
                MarketCapabilities(quotes = true, candles = row.getBoolean("has_candles"), fx = row.getBoolean("has_fx")))
        }
    }

    suspend fun listInstruments() = database.read { connection ->
        connection.rows("SELECT * FROM instrument ORDER BY market_id, symbol", map = ResultSet::toInstrument)
    }

    suspend fun instrument(id: String) = database.read { connection ->
        connection.rows("SELECT * FROM instrument WHERE id = ?", id, map = ResultSet::toInstrument).singleOrNull()
            ?: notFound()
    }

    suspend fun quote(id: String) = database.read { it.loadSyntheticQuote(id) }

    suspend fun candles(id: String, interval: CandleInterval): CandleSeries = database.read { connection ->
        val currency = connection.rows("SELECT currency FROM instrument WHERE id = ?", id) { it.getString(1) }
            .singleOrNull() ?: notFound()
        val candles = connection.rows(
            "SELECT * FROM synthetic_candle WHERE instrument_id = ? ORDER BY observed_at", id
        ) { row ->
            Candle(
                timestamp = row.utc("observed_at"),
                open = row.getBigDecimal("open").decimal(),
                high = row.getBigDecimal("high").decimal(),
                low = row.getBigDecimal("low").decimal(),
                close = row.getBigDecimal("close").decimal(),
                volume = row.getBigDecimal("volume").decimal(),
                complete = true,
                sessionDate = row.getObject("session_date", LocalDate::class.java)
            )
        }
        if (candles.isEmpty()) notFound()
        CandleSeries(id, interval, currency, connection.syntheticSource(), candles)
    }
}

internal fun Connection.loadSyntheticQuote(id: String): Quote {
    val source = syntheticSource()
    return rows("SELECT * FROM instrument WHERE id = ?", id) { row ->
        val price = row.getBigDecimal("price")
        val previous = row.getBigDecimal("previous_close")
        val currency = row.getString("currency")
        Quote(
            instrumentId = id,
            source = source,
            price = price.money(currency),
            previousClose = previous.money(currency),
            changePercent = price.subtract(previous).percentOf(previous),
            changePeriod = ChangePeriod.valueOf(row.getString("change_period"))
        )
    }.singleOrNull() ?: notFound()
}

internal fun Connection.syntheticSource(): DataSource =
    rows("SELECT observed_at FROM synthetic_snapshot WHERE singleton") { row ->
        val timestamp = row.utc("observed_at")
        DataSource(SourceKind.SYNTHETIC, "Учебные данные ИнвестНавигатора", timestamp,
            fetchedAt = timestamp, freshness = FreshnessStatus.SNAPSHOT)
    }.single()

internal fun ResultSet.toInstrument() =
    Instrument(
        id = getString("id"),
        symbol = getString("symbol"),
        name = getString("name"),
        marketId = getString("market_id"),
        kind = InstrumentKind.valueOf(getString("kind")),
        currency = getString("currency")
    )

internal fun BigDecimal.decimal(): String = stripTrailingZeros().toPlainString()
internal fun BigDecimal.money(currency: String = rub): Money =
    Money(setScale(2, RoundingMode.HALF_UP).toPlainString(), currency)

internal fun BigDecimal.percentOf(base: BigDecimal, scale: Int = 2): String =
    if (base.signum() == 0) BigDecimal.ZERO.setScale(scale).toPlainString()
    else movePointRight(2).divide(base, scale, RoundingMode.HALF_UP).toPlainString()
