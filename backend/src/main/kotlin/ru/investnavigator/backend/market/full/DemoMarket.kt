package ru.investnavigator.backend.market.full

import ru.investnavigator.api.models.Candle
import ru.investnavigator.api.models.CandleInterval
import ru.investnavigator.api.models.CandleSeries
import ru.investnavigator.api.models.ChangePeriod
import ru.investnavigator.api.models.FxEvidence
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.InstrumentKind
import ru.investnavigator.api.models.Market
import ru.investnavigator.api.models.MarketCapabilities
import ru.investnavigator.api.models.Money
import ru.investnavigator.api.models.Quote
import java.math.BigDecimal
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.sql.DataSource

internal class DemoMarket(private val dataSource: DataSource) {
    fun source() = query("SELECT observed_at FROM synthetic_snapshot WHERE singleton") { rows ->
        check(rows.next()) { "Missing synthetic snapshot" }
        demoSource(rows.instant())
    }

    fun markets(): List<Market> = query(
        """
        SELECT m.id, m.name, EXISTS (SELECT 1 FROM instrument i WHERE i.market_id = m.id) AS quotes,
            EXISTS (SELECT 1 FROM instrument i JOIN synthetic_candle c ON c.instrument_id = i.id
                    WHERE i.market_id = m.id) AS candles,
            EXISTS (SELECT 1 FROM instrument i WHERE i.market_id = m.id AND i.currency <> 'RUB') AS fx
        FROM market m ORDER BY (m.id = 'MOEX') DESC, m.id
        """.trimIndent()
    ) { rows ->
        rows.mapRows {
            Market(getString("id"), getString("name"),
                MarketCapabilities(getBoolean("quotes"), getBoolean("candles"), getBoolean("fx")))
        }
    }

    fun instruments(): List<Instrument> = query(
        """
        SELECT * FROM instrument
        ORDER BY (id = 'MOEX:TQBR:SBER') DESC, (market_id = 'MOEX') DESC, id
        """.trimIndent()
    ) { it.mapRows { instrument() } }

    fun instrument(id: String): Instrument? = query(
        "SELECT * FROM instrument WHERE id = ?", { setString(1, id) }
    ) { rows -> if (rows.next()) rows.instrument() else null }

    fun increment(id: String): BigDecimal? = demoIncrements[id]?.takeIf { instrument(id) != null }

    fun quote(id: String): Quote? = query(
        """
        SELECT i.currency, i.price, i.previous_close, i.change_period, s.observed_at
        FROM instrument i CROSS JOIN synthetic_snapshot s WHERE i.id = ?
        """.trimIndent(), { setString(1, id) }
    ) { rows ->
        if (!rows.next()) return@query null
        val currency = rows.getString("currency")
        val price = rows.getBigDecimal("price")
        val previous = rows.getBigDecimal("previous_close")
        Quote(instrumentId = id, price = Money(price.demoText(), currency),
            previousClose = Money(previous.demoText(), currency), changePercent = percent(price, previous),
            changePeriod = ChangePeriod.valueOf(rows.getString("change_period")), source = demoSource(rows.instant()))
    }

    fun candles(id: String, interval: CandleInterval): CandleSeries? = query(
        """
        SELECT i.currency, s.observed_at, c.observed_at AS candle_at, c.session_date, c.open, c.high, c.low, c.close, c.volume
        FROM instrument i CROSS JOIN synthetic_snapshot s LEFT JOIN LATERAL (
            SELECT * FROM synthetic_candle WHERE instrument_id = i.id AND ?
            ORDER BY observed_at DESC LIMIT ?
        ) c ON TRUE
        WHERE i.id = ? ORDER BY c.observed_at
        """.trimIndent(), {
            setBoolean(1, interval.minutes == 1440)
            setInt(2, DEMO_DAILY_CANDLE_LIMIT)
            setString(3, id)
        }
    ) { rows ->
        if (!rows.next()) return@query null
        val currency = rows.getString("currency")
        val observedAt = rows.instant()
        val candles = buildList {
            do {
                val at = rows.getObject("candle_at", OffsetDateTime::class.java) ?: continue
                add(Candle(timestamp = at.withOffsetSameInstant(ZoneOffset.UTC), open = rows.getBigDecimal("open").demoText(),
                    high = rows.getBigDecimal("high").demoText(), low = rows.getBigDecimal("low").demoText(),
                    close = rows.getBigDecimal("close").demoText(), volume = rows.getBigDecimal("volume").text(),
                    complete = true, sessionDate = rows.getObject("session_date", LocalDate::class.java)))
            } while (rows.next())
        }
        val source = if (candles.isEmpty()) Feed.DEMO.source(observedAt, observedAt, MarketStatus.UNAVAILABLE)
            else demoSource(observedAt)
        CandleSeries(id, interval, currency, source, candles)
    }

    fun fx(from: String, to: String, date: LocalDate): FxEvidence? = query(
        """
        SELECT s.observed_at, (
            SELECT min((acquired_at AT TIME ZONE 'UTC')::date) FROM demo_position_seed
        ) AS first_date, r.currency, r.rate_count, r.rate
        FROM synthetic_snapshot s LEFT JOIN (
            SELECT currency, count(DISTINCT fx_to_rub) AS rate_count, min(fx_to_rub) AS rate
            FROM instrument WHERE currency IN (?, ?) GROUP BY currency
        ) r ON TRUE
        """.trimIndent(), {
            setString(1, from)
            setString(2, to)
        }
    ) { rows ->
        if (!rows.next()) return@query null
        val firstDate = rows.getObject("first_date", LocalDate::class.java) ?: return@query null
        if (date < firstDate) return@query null
        val snapshot = rows.instant().atOffset(ZoneOffset.UTC)
        val effectiveAt = minOf(date, snapshot.toLocalDate()).atTime(snapshot.toLocalTime()).toInstant(ZoneOffset.UTC)
        val rubPerUnit = mutableMapOf("RUB" to BigDecimal.ONE)
        do {
            val currency = rows.getString("currency")
            if (currency != null && currency != "RUB" && rows.getLong("rate_count") == 1L) {
                rubPerUnit[currency] = rows.getBigDecimal("rate")
            }
        } while (rows.next())

        val fromRub = rubPerUnit[from] ?: return@query null
        val toRub = rubPerUnit[to] ?: return@query null
        FxEvidence(from, to, fxRate(fromRub, toRub), demoSource(effectiveAt, snapshot.toInstant()))
    }

    private fun <T> query(sql: String, bind: PreparedStatement.() -> Unit = {}, read: (ResultSet) -> T): T =
        dataSource.connection.use { connection ->
            connection.prepareStatement(sql).use { statement ->
                statement.bind()
                statement.executeQuery().use(read)
            }
        }
}

private const val DEMO_DAILY_CANDLE_LIMIT = 366

private val demoIncrements = mapOf(
    "MOEX:TQBR:SBER" to BigDecimal.TEN,
    "MOEX:TQBR:LKOH" to BigDecimal.ONE,
    "MOEX:TQBR:VTBR" to BigDecimal.ONE,
    "MOEX:TQTF:DEMOFUND" to BigDecimal.ONE,
    "DEMO:FICTIONAL:BLB" to BigDecimal.ONE,
    "DEMOCRYPTO:ETH:USD" to BigDecimal("0.00000001"),
    "DEMOCRYPTO:BTC:USD" to BigDecimal("0.00000001")
)

private fun ResultSet.instrument() = Instrument(
    getString("id"), getString("symbol"), getString("name"), getString("market_id"),
    InstrumentKind.valueOf(getString("kind")), getString("currency")
)

private fun ResultSet.instant(): Instant = getObject("observed_at", OffsetDateTime::class.java).toInstant()

private inline fun <T> ResultSet.mapRows(read: ResultSet.() -> T): List<T> = buildList {
    while (next()) add(read())
}

private fun demoSource(observedAt: Instant, fetchedAt: Instant = observedAt) =
    Feed.DEMO.source(observedAt, fetchedAt, MarketStatus.DEMO)

private fun BigDecimal.demoText(): String = stripTrailingZeros().let {
    it.setScale(maxOf(it.scale(), 2)).toPlainString()
}
