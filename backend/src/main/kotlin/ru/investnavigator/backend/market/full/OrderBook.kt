package ru.investnavigator.backend.market.full

import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.OrderBookFreshness
import ru.investnavigator.api.models.OrderBookLevel
import ru.investnavigator.api.models.OrderBookSnapshot
import ru.investnavigator.api.models.OrderBookSource
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

internal const val DEFAULT_ORDER_BOOK_LIMIT = 10
internal const val MAX_ORDER_BOOK_LEVELS = 20
internal const val DEMO_ORDER_BOOK_INSTRUMENT = "MOEX:TQBR:SBER"

internal data class BookLevel(val price: BigDecimal, val quantity: BigDecimal) {
    fun wire() = OrderBookLevel(price.text(), quantity.text())
}

internal data class BookLevels(val bids: List<BookLevel>, val asks: List<BookLevel>) {
    fun snapshot(
        instrument: Instrument,
        base: String,
        source: OrderBookSource,
        observedAt: Instant,
        freshness: OrderBookFreshness,
        limit: Int
    ) = OrderBookSnapshot(
        symbol = instrument.symbol,
        venue = instrument.marketId,
        baseAsset = base,
        quoteAsset = instrument.currency,
        source = source,
        observedAt = observedAt.atOffset(ZoneOffset.UTC),
        freshness = freshness,
        bids = bids.take(limit).map(BookLevel::wire),
        asks = asks.take(limit).map(BookLevel::wire),
        spread = asks.first().price.subtract(bids.first().price).text(),
    )
}

internal fun demoOrderBook(instrument: Instrument, now: Instant, limit: Int): OrderBookSnapshot {
    val tick = Math.floorDiv(now.epochSecond, 5L)
    val phase = Math.floorMod(tick, 13L).toInt()
    val center = 26_000 + (phase - 6) * 2
    val halfSpread = 1 + phase % 3
    val bids = (0 until limit).map { level ->
        BookLevel(BigDecimal.valueOf((center - halfSpread - level).toLong(), 2),
            BigDecimal.valueOf(10L * (8 + (phase * 7 + level * 3) % 19)))
    }
    val asks = (0 until limit).map { level ->
        BookLevel(BigDecimal.valueOf((center + halfSpread + level).toLong(), 2),
            BigDecimal.valueOf(10L * (5 + (phase * 5 + level * 7) % 17)))
    }
    return BookLevels(bids, asks).snapshot(instrument, instrument.symbol, OrderBookSource.DEMO_SYNTHETIC,
        Instant.ofEpochSecond(tick * 5), OrderBookFreshness.FRESH, limit)
}

internal fun bookFreshness(result: ProviderResult<BookLevels>, observedAt: Instant, now: Instant): OrderBookFreshness =
    when {
        result.failure || now > observedAt.plus(Duration.ofSeconds(15)) -> OrderBookFreshness.STALE
        now > observedAt.plus(Duration.ofSeconds(5)) -> OrderBookFreshness.DELAYED
        else -> OrderBookFreshness.FRESH
    }
