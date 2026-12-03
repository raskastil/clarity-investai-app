package ru.investnavigator.backend.market.full

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import ru.investnavigator.api.models.Candle
import ru.investnavigator.api.models.CandleInterval
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.InstrumentKind
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.TreeMap

internal data class KrakenPair(
    val base: String,
    val requestSymbol: String,
    val baseAliases: Set<String>,
    val name: String
) {
    val instrument = Instrument("KRAKEN:$base:USD", "$base/USD", name, "KRAKEN", InstrumentKind.CRYPTO, "USD")
}

internal val krakenPairs = listOf(
    KrakenPair("BTC", "XBTUSD", setOf("BTC", "XBT", "XXBT"), "Биткоин"),
    KrakenPair("ETH", "ETHUSD", setOf("ETH", "XETH"), "Эфир")
)

private data class PairMetadata(val responseKey: String, val increment: BigDecimal)

internal class KrakenMarket(
    private val http: MarketHttp,
    private val clock: Clock,
    private val candleLimit: Int
) {
    private val pairs = ProviderCache<Unit, Map<KrakenPair, PairMetadata>>(clock, Duration.ofHours(6), Duration.ofDays(7))
    private val tickers = ProviderCache<KrakenPair, BigDecimal>(clock, Duration.ofSeconds(20), Duration.ofHours(1))
    private val series = ProviderCache<Pair<KrakenPair, CandleInterval>, List<Candle>>(
        clock, Duration.ofSeconds(60), Duration.ofDays(1)
    )
    private val orderBooks = ProviderCache<KrakenPair, BookLevels>(clock, Duration.ofSeconds(10), Duration.ofSeconds(60))

    fun increment(pair: KrakenPair): BigDecimal? = metadata().observation?.value?.get(pair)?.increment

    fun ticker(pair: KrakenPair): ProviderResult<BigDecimal> = tickers.get(pair) {
        val pairResult = metadata()
        val pairMetadata = pairResult.observation?.value?.get(pair)
        if (pairMetadata == null && pairResult.failure) throw InvalidMarketData()
        if (pairMetadata == null) return@get null

        val response = result("Ticker", "pair" to pair.requestSymbol)
        val now = clock.instant()
        val entry = response.get(pairMetadata.responseKey) ?: return@get null
        val ticker = entry.takeIf { it.isJsonObject }?.asJsonObject ?: throw InvalidMarketData()
        val price = ticker.get("c").array()?.firstOrNull().decimal()?.positive() ?: return@get null
        // The ticker does not carry a provider trade timestamp. Use the receipt time explicitly.
        Observation(price, now, now)
    }

    fun candles(pair: KrakenPair, interval: CandleInterval): ProviderResult<List<Candle>> = series.get(pair to interval) {
        val pairResult = metadata()
        val pairMetadata = pairResult.observation?.value?.get(pair)
        if (pairMetadata == null && pairResult.failure) throw InvalidMarketData()
        if (pairMetadata == null) return@get null

        val response = result("OHLC", "pair" to pair.requestSymbol, "interval" to interval.minutes.toString())
        val now = clock.instant()
        val entry = response.get(pairMetadata.responseKey) ?: return@get null
        val rows = entry.array() ?: throw InvalidMarketData()
        if (rows.isEmpty) return@get null
        if (rows.size() > MAX_PROVIDER_ROWS) throw InvalidMarketData()

        val period = Duration.ofMinutes(interval.minutes.toLong())
        val unfinished = rows.lastOrNull().array()?.firstOrNull()?.string()?.toLongOrNull()
            ?: throw InvalidMarketData()
        val candles = rows.mapNotNull { element ->
            val row = element.array() ?: return@mapNotNull null
            if (row.size() != 8) return@mapNotNull null
            val epoch = row[0].string()?.toLongOrNull()?.takeIf { it in 0..now.epochSecond }
                ?: return@mapNotNull null
            if (epoch % period.seconds != 0L) return@mapNotNull null
            val start = Instant.ofEpochSecond(epoch)
            candle(start, row[1].decimal(), row[2].decimal(), row[3].decimal(), row[4].decimal(),
                row[6].decimal(), epoch != unfinished && start.plus(period) <= now, ZoneOffset.UTC)
        }.normalize(candleLimit)
        val latest = candles.lastOrNull() ?: throw InvalidMarketData()
        Observation(candles, latest.timestamp.toInstant(), now)
    }

    fun orderBook(pair: KrakenPair): ProviderResult<BookLevels> = orderBooks.get(pair) {
        val key = metadata().observation?.value?.get(pair)?.responseKey ?: throw InvalidMarketData()
        val response = result("Depth", "pair" to pair.requestSymbol, "count" to MAX_ORDER_BOOK_LEVELS.toString())
        val observedAt = clock.instant()
        val book = response.get(key)?.takeIf { response.size() == 1 && it.isJsonObject }?.asJsonObject
            ?: throw InvalidMarketData()
        val bids = bookLevels(book.get("bids"), reverseOrder())
        val asks = bookLevels(book.get("asks"), naturalOrder())
        if (bids.first().price > asks.first().price) throw InvalidMarketData()
        Observation(BookLevels(bids, asks), observedAt, observedAt)
    }

    private fun bookLevels(value: JsonElement?, order: Comparator<BigDecimal>): List<BookLevel> {
        val rows = value.array()?.takeIf { it.size() in 1..MAX_PROVIDER_BOOK_LEVELS } ?: throw InvalidMarketData()
        // Kraken already aggregates by price. Repeated identical levels retain their original quantity.
        val levels = TreeMap<BigDecimal, BigDecimal>(order)
        for (element in rows) {
            val row = element.array()?.takeIf { it.size() == 3 } ?: throw InvalidMarketData()
            val price = row[0].decimal()?.positive() ?: throw InvalidMarketData()
            val quantity = row[1].decimal()?.positive() ?: throw InvalidMarketData()
            val previous = levels.putIfAbsent(price, quantity)
            if (previous != null && previous.compareTo(quantity) != 0) throw InvalidMarketData()
        }
        return levels.entries.take(MAX_ORDER_BOOK_LEVELS).map { (price, quantity) -> BookLevel(price, quantity) }
    }

    private fun metadata(): ProviderResult<Map<KrakenPair, PairMetadata>> = pairs.get(Unit) {
        val response = result("AssetPairs", "pair" to krakenPairs.joinToString(",") { it.requestSymbol })
        val fetchedAt = clock.instant()
        val verified = krakenPairs.mapNotNull { candidate ->
            response.entrySet().mapNotNull responsePair@{ (key, element) ->
                val data = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@responsePair null
                val wsBase = data.get("wsname").string()?.substringBefore('/')
                if (data.get("altname").string() != candidate.requestSymbol ||
                    wsBase !in candidate.baseAliases || data.get("wsname").string()?.substringAfter('/') != "USD" ||
                    data.get("base").string() !in candidate.baseAliases ||
                    data.get("quote").string() !in USD_ALIASES
                ) return@responsePair null

                val digits = data.get("lot_decimals").string()?.toIntOrNull()?.takeIf { it in 0..12 }
                    ?: return@responsePair null
                val multiplier = data.get("lot_multiplier").string()?.toIntOrNull()?.takeIf { it > 0 }
                    ?: return@responsePair null
                PairMetadata(key, BigDecimal.valueOf(multiplier.toLong()).movePointLeft(digits))
            }.singleOrNull()?.let { candidate to it }
        }.toMap()

        if (verified.isEmpty() && response.size() > 0) throw InvalidMarketData()
        Observation(verified, fetchedAt, fetchedAt)
    }

    private fun result(path: String, vararg parameters: Pair<String, String>): JsonObject {
        val url = ROOT.newBuilder().addPathSegment(path)
        parameters.forEach { (key, value) -> url.addQueryParameter(key, value) }
        val response = http.json(url.build())
        val errors = response.get("error").array() ?: throw InvalidMarketData()
        if (!errors.isEmpty) throw InvalidMarketData()
        return response.get("result")?.takeIf { it.isJsonObject }?.asJsonObject ?: throw InvalidMarketData()
    }

    private companion object {
        val ROOT = "https://api.kraken.com/0/public/".toHttpUrl()
        val USD_ALIASES = setOf("USD", "ZUSD")
        const val MAX_PROVIDER_ROWS = 721
        const val MAX_PROVIDER_BOOK_LEVELS = 500
    }
}

private fun JsonElement?.array(): JsonArray? =
    this?.takeIf { it.isJsonArray }?.asJsonArray
