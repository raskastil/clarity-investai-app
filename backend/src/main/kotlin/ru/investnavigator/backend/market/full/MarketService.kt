package ru.investnavigator.backend.market.full

import ru.investnavigator.api.models.Candle
import ru.investnavigator.api.models.CandleInterval
import ru.investnavigator.api.models.CandleSeries
import ru.investnavigator.api.models.ChangePeriod
import ru.investnavigator.api.models.DataSource
import ru.investnavigator.api.models.FxEvidence
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.Market
import ru.investnavigator.api.models.MarketCapabilities
import ru.investnavigator.api.models.Money
import ru.investnavigator.api.models.OrderBookAvailability
import ru.investnavigator.api.models.OrderBookResponse
import ru.investnavigator.api.models.OrderBookSource
import ru.investnavigator.api.models.OrderBookUnavailableReason
import ru.investnavigator.api.models.Quote
import ru.investnavigator.api.models.QuoteUnavailableReason
import ru.investnavigator.api.models.SourceKind
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import javax.sql.DataSource as JdbcDataSource

interface MarketLookup {
    fun instrument(demo: Boolean, instrumentId: String): Instrument?
    fun quote(demo: Boolean, instrumentId: String): Quote?
    fun fx(demo: Boolean, from: String, to: String, date: LocalDate): FxEvidence?
    fun quantityIncrement(demo: Boolean, instrumentId: String): BigDecimal?
}

/** Enable external data only when the application has the applicable permission. */
data class MarketConfig(
    val moexQuotesEnabled: Boolean = false,
    val moexHistoryEnabled: Boolean = false,
    val moexQuotesDelayed: Boolean = true,
    val krakenEnabled: Boolean = false,
    val bankOfRussiaEnabled: Boolean = false,
    val candleLimit: Int = 120,
    val krakenDepthEnabled: Boolean = false
) {
    init {
        require(candleLimit in 2..720)
    }
}

data class ClosedDailyComparison(
    val previous: Candle,
    val latest: Candle,
    val changePercent: String,
    val source: DataSource
)

/** The caller selects a dataset for each request. Invoke blocking lookups on an IO dispatcher. */
class MarketService(
    demoDataSource: JdbcDataSource,
    private val config: MarketConfig = MarketConfig(),
    private val clock: Clock = Clock.systemUTC(),
    http: MarketHttp = PublicMarketHttp()
) : MarketLookup {
    private val demoMarket = DemoMarket(demoDataSource)
    private val moex = MoexMarket(config, http, clock)
    private val kraken = KrakenMarket(http, clock, config.candleLimit)
    private val cbr = BankOfRussiaFx(http, clock)
    private val moexById = moexListings.associateBy { it.instrument.id }
    private val krakenById = krakenPairs.associateBy { it.instrument.id }
    private val catalog = (moexListings.map { it.instrument } + krakenPairs.map { it.instrument })
        .associateBy { it.id }

    fun portfolioSource(synthetic: Boolean): DataSource =
        if (synthetic) demoMarket.source() else DataSource(
            kind = SourceKind.EXCHANGE,
            name = "Рыночная оценка портфеля",
            timestamp = clock.instant().atOffset(ZoneOffset.UTC),
            freshness = MarketStatus.UNAVAILABLE.wireValue,
        )

    fun markets(demo: Boolean): List<Market> = if (demo) demoMarket.markets() else listOf(
        Market("MOEX", "Московская биржа", MarketCapabilities(config.moexQuotesEnabled, config.moexHistoryEnabled, false)),
        Market("KRAKEN", "Kraken", MarketCapabilities(config.krakenEnabled, config.krakenEnabled, config.bankOfRussiaEnabled))
    )

    fun instruments(demo: Boolean): List<Instrument> =
        if (demo) demoMarket.instruments() else catalog.values.toList()

    override fun instrument(demo: Boolean, instrumentId: String): Instrument? =
        if (demo) demoMarket.instrument(instrumentId) else catalog[instrumentId]

    override fun quantityIncrement(demo: Boolean, instrumentId: String): BigDecimal? {
        if (demo) return demoMarket.increment(instrumentId)
        moexById[instrumentId]?.let { return moex.increment(it) }
        return if (config.krakenEnabled) krakenById[instrumentId]?.let(kraken::increment) else null
    }

    override fun quote(demo: Boolean, instrumentId: String): Quote? {
        if (demo) return demoMarket.quote(instrumentId)
        val listing = moexById[instrumentId]
        if (listing != null) {
            val result = moex.quote(listing)
            val now = clock.instant()
            val observation = result.observation
            val nominalStatus = if (config.moexQuotesDelayed) MarketStatus.DELAYED else MarketStatus.FRESH
            val tolerance = if (config.moexQuotesDelayed) Duration.ofHours(1) else Duration.ofMinutes(5)
            val status = if (observation != null && observation.asOf.plus(tolerance) < now) MarketStatus.STALE
                else nominalStatus
            val data = observation?.value
            return assembleQuote(listing.instrument, Feed.MOEX.source(result, now, status),
                config.moexQuotesEnabled, result.failure, data?.price, data?.previousClose)
        }

        val pair = krakenById[instrumentId] ?: return null
        val result = if (config.krakenEnabled) kraken.ticker(pair) else ProviderResult()
        val source = Feed.KRAKEN_TICKER.source(result, clock.instant(), MarketStatus.FRESH)
        return assembleQuote(pair.instrument, source, config.krakenEnabled, result.failure, result.observation?.value)
    }

    internal fun orderBook(demo: Boolean, syntheticDataset: Boolean, instrumentId: String, limit: Int): OrderBookResponse? {
        require(limit in 1..MAX_ORDER_BOOK_LEVELS)
        val instrument = instrument(demo || syntheticDataset, instrumentId) ?: return null
        if (demo) {
            if (instrumentId != DEMO_ORDER_BOOK_INSTRUMENT) {
                return unavailableBook(instrumentId, OrderBookUnavailableReason.UNSUPPORTED_INSTRUMENT)
            }
            return OrderBookResponse(instrumentId, OrderBookAvailability.AVAILABLE,
                snapshot = demoOrderBook(instrument, clock.instant(), limit))
        }
        if (instrumentId in moexById) {
            return unavailableBook(instrumentId, OrderBookUnavailableReason.SUBSCRIPTION_REQUIRED)
        }
        val pair = krakenById[instrumentId]
            ?: return unavailableBook(instrumentId, OrderBookUnavailableReason.UNSUPPORTED_INSTRUMENT)
        if (!config.krakenDepthEnabled) {
            return unavailableBook(instrumentId, OrderBookUnavailableReason.PROVIDER_DISABLED)
        }

        val result = kraken.orderBook(pair)
        val observation = result.observation
            ?: return unavailableBook(instrumentId, OrderBookUnavailableReason.PROVIDER_UNAVAILABLE)
        val status = bookFreshness(result, observation.asOf, clock.instant())
        return OrderBookResponse(instrumentId, OrderBookAvailability.AVAILABLE,
            snapshot = observation.value.snapshot(instrument, pair.base, OrderBookSource.KRAKEN_SPOT_REST,
                observation.asOf, status, limit))
    }

    fun candles(demo: Boolean, instrumentId: String, interval: CandleInterval): CandleSeries? {
        if (demo) return demoMarket.candles(instrumentId, interval)
        val instrument = catalog[instrumentId] ?: return null
        val listing = moexById[instrumentId]
        val result: ProviderResult<List<Candle>>
        val feed: Feed
        val expectedAge: Duration
        if (listing != null) {
            result = if (interval.minutes == 1440) moex.candles(listing) else ProviderResult()
            feed = Feed.MOEX
            expectedAge = Duration.ofDays(5)
        } else {
            result = if (config.krakenEnabled) kraken.candles(krakenById.getValue(instrumentId), interval)
                else ProviderResult()
            feed = Feed.KRAKEN
            expectedAge = Duration.ofMinutes(2L * interval.minutes)
        }
        val now = clock.instant()
        val observation = result.observation
        val status = if (observation != null && observation.asOf.plus(expectedAge) < now) MarketStatus.STALE
            else MarketStatus.FRESH
        return CandleSeries(instrumentId, interval, instrument.currency, feed.source(result, now, status),
            observation?.value.orEmpty())
    }

    /** Returns an explicitly dated change between two completed sessions from the same series. */
    fun closedDailyComparison(demo: Boolean, instrumentId: String): ClosedDailyComparison? {
        val series = candles(demo, instrumentId, dailyInterval) ?: return null
        val closed = series.candles.filter { it.complete == true }.takeLast(2)
        if (closed.size != 2) return null
        val (previous, latest) = closed
        return ClosedDailyComparison(previous, latest, percent(latest.close.toBigDecimal(), previous.close.toBigDecimal()),
            series.source.copy(timestamp = latest.timestamp))
    }

    override fun fx(demo: Boolean, from: String, to: String, date: LocalDate): FxEvidence? {
        if (!CURRENCY_CODE.matches(from) || !CURRENCY_CODE.matches(to)) return null
        if (demo) return demoMarket.fx(from, to, date)
        if (from == to) {
            val asOf = date.atStartOfDay(MOSCOW).toInstant()
            return FxEvidence(from, to, "1", Feed.IDENTITY.source(asOf, null, MarketStatus.FRESH))
        }
        return if (config.bankOfRussiaEnabled) cbr.rate(from, to, date) else null
    }
}

private val dailyInterval = CandleInterval.entries.first { it.value == "1D" }

private fun unavailableBook(instrumentId: String, reason: OrderBookUnavailableReason) =
    OrderBookResponse(instrumentId, OrderBookAvailability.UNAVAILABLE, unavailableReason = reason)

private fun assembleQuote(
    instrument: Instrument,
    source: DataSource,
    enabled: Boolean,
    failed: Boolean,
    price: BigDecimal?,
    previousClose: BigDecimal? = null
): Quote {
    val reason = when {
        price != null -> null
        !enabled -> QuoteUnavailableReason.UNSUPPORTED
        failed -> QuoteUnavailableReason.PROVIDER_UNAVAILABLE
        else -> QuoteUnavailableReason.NO_DATA
    }
    return Quote(
        instrumentId = instrument.id,
        price = price?.let { Money(it.text(), instrument.currency) },
        previousClose = previousClose?.let { Money(it.text(), instrument.currency) },
        changePercent = if (price != null && previousClose != null) percent(price, previousClose) else null,
        changePeriod = previousClose?.let { ChangePeriod.PREVIOUS_CLOSE },
        source = source,
        unavailableReason = reason
    )
}
