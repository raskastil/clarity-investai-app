package ru.investnavigator.backend.market.full

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import ru.investnavigator.api.models.Candle
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.InstrumentKind
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException

internal data class MoexListing(val board: String, val symbol: String, val name: String) {
    val instrument = Instrument("MOEX:$board:$symbol", symbol, name, "MOEX", InstrumentKind.STOCK, "RUB")
}

internal val moexListings = listOf(
    MoexListing("TQBR", "SBER", "Сбербанк"),
    MoexListing("TQBR", "LKOH", "Лукойл"),
    MoexListing("TQBR", "VTBR", "ВТБ")
)

internal data class MoexPrice(val price: BigDecimal, val previousClose: BigDecimal?)

private data class BoardData(
    val increment: BigDecimal,
    val price: Observation<MoexPrice>?
)

internal class MoexMarket(
    private val config: MarketConfig,
    private val http: MarketHttp,
    private val clock: Clock
) {
    private val boardData = ProviderCache<MoexListing, BoardData>(clock, Duration.ofSeconds(45), Duration.ofHours(12))
    private val history = ProviderCache<MoexListing, List<Candle>>(clock, Duration.ofMinutes(15), Duration.ofDays(7))

    fun increment(listing: MoexListing): BigDecimal? =
        board(listing).observation?.value?.increment

    fun quote(listing: MoexListing): ProviderResult<MoexPrice> {
        if (!config.moexQuotesEnabled) return ProviderResult()
        val snapshot = board(listing)
        return ProviderResult(snapshot.observation?.value?.price, snapshot.failure)
    }

    fun candles(listing: MoexListing): ProviderResult<List<Candle>> {
        if (!config.moexHistoryEnabled) return ProviderResult()
        return history.get(listing) {
            val snapshot = board(listing)
            if (snapshot.failure) throw InvalidMarketData()
            if (snapshot.observation == null) return@get null
            loadHistory(listing)
        }
    }

    private fun board(listing: MoexListing): ProviderResult<BoardData> {
        if (!config.moexQuotesEnabled && !config.moexHistoryEnabled) return ProviderResult()
        return boardData.get(listing) {
            val blocks = if (config.moexQuotesEnabled) "securities,marketdata" else "securities"
            val response = http.json(path(listing, history = false)
                .addQueryParameter("iss.meta", "off").addQueryParameter("iss.only", blocks).build())
            val fetchedAt = clock.instant()

            val security = response.rows("securities").singleOrNull { it.matches(listing) } ?: return@get null
            if (security["CURRENCYID"].rubCode() != listing.instrument.currency) throw InvalidMarketData()
            val lotSize = security["LOTSIZE"].string()?.toLongOrNull()?.takeIf { it > 0 } ?: throw InvalidMarketData()
            val quote = if (config.moexQuotesEnabled) readQuote(listing, response, security, fetchedAt) else null
            Observation(BoardData(BigDecimal.valueOf(lotSize), quote), fetchedAt, fetchedAt)
        }
    }

    private fun readQuote(
        listing: MoexListing,
        response: JsonObject,
        security: Map<String, JsonElement>,
        fetchedAt: Instant
    ): Observation<MoexPrice>? {
        val marketData = response.rows("marketdata").singleOrNull { it.matches(listing) } ?: return null
        val price = marketData["LAST"].decimal()?.positive() ?: return null
        if (marketData["NUMTRADES"].decimal()?.signum() == 0) return null
        val timestamp = marketData["SYSTIME"].string()?.let {
            try {
                LocalDateTime.parse(it.replace(' ', 'T')).atZone(MOSCOW)
            } catch (_: DateTimeParseException) {
                null
            }
        } ?: return null
        val asOf = timestamp.toInstant()
        if (asOf > fetchedAt) return null

        val previousDate = security["PREVDATE"].date()
        val previousClose = security["PREVPRICE"].decimal()?.positive()
            ?.takeIf { previousDate != null && previousDate < timestamp.toLocalDate() }
        return Observation(MoexPrice(price, previousClose), asOf, fetchedAt)
    }

    private fun loadHistory(listing: MoexListing): Observation<List<Candle>>? {
        val through = LocalDate.now(clock.withZone(MOSCOW)).minusDays(1)
        val from = through.minusDays((config.candleLimit * 2L + 14).coerceAtMost(MAX_HISTORY_DAYS))
        val url = path(listing, history = true)
            .addQueryParameter("from", from.toString())
            .addQueryParameter("till", through.toString())
            .addQueryParameter("iss.meta", "off")
            .addQueryParameter("iss.only", "history,history.cursor")

        val collected = mutableListOf<Candle>()
        var start = 0
        repeat(MAX_PAGES) {
            val response = http.json(url.setQueryParameter("start", start.toString()).build())
            val page = response.rows("history")
            for (row in page) {
                if (!row.matches(listing)) continue
                val session = row["TRADINGSESSION"].string()
                if (session != null && session != "3") continue
                if (row["CURRENCYID"].string() != null && row["CURRENCYID"].rubCode() != listing.instrument.currency) {
                    continue
                }
                val date = row["TRADEDATE"].date()?.takeIf { it in from..through } ?: continue
                candle(date.atStartOfDay(MOSCOW).toInstant(), row["OPEN"].decimal(), row["HIGH"].decimal(),
                    row["LOW"].decimal(), row["CLOSE"].decimal(), row["VOLUME"].decimal(), true, MOSCOW)
                    ?.let(collected::add)
            }

            val cursorRows = response.rows("history.cursor", optional = true)
            if (cursorRows.isEmpty()) return historyObservation(collected)
            val cursor = cursorRows.singleOrNull() ?: throw InvalidMarketData()
            val index = cursor["INDEX"].string()?.toIntOrNull() ?: throw InvalidMarketData()
            val total = cursor["TOTAL"].string()?.toIntOrNull() ?: throw InvalidMarketData()
            val pageSize = cursor["PAGESIZE"].string()?.toIntOrNull() ?: throw InvalidMarketData()
            if (index != start || index < 0 || total < index || pageSize !in 1..1_000) throw InvalidMarketData()
            if (pageSize >= total - start) return historyObservation(collected)
            if (page.isEmpty()) throw InvalidMarketData()
            start += pageSize
        }
        throw InvalidMarketData()
    }

    private fun historyObservation(candles: List<Candle>): Observation<List<Candle>>? {
        val bounded = candles.normalize(config.candleLimit)
        val latest = bounded.lastOrNull() ?: return null
        return Observation(bounded, latest.timestamp.toInstant(), clock.instant())
    }

    private fun path(listing: MoexListing, history: Boolean): HttpUrl.Builder = ROOT.newBuilder().apply {
        if (history) addPathSegment("history")
        addPathSegments("engines/stock/markets/shares/boards")
        addPathSegment(listing.board).addPathSegment("securities").addPathSegment("${listing.symbol}.json")
    }

    private companion object {
        val ROOT = "https://iss.moex.com/iss/".toHttpUrl()
        const val MAX_PAGES = 8
        const val MAX_HISTORY_DAYS = 370L
    }
}

private fun Map<String, JsonElement>.matches(listing: MoexListing): Boolean =
    get("BOARDID").string() == listing.board && get("SECID").string() == listing.symbol

private fun JsonElement?.rubCode(): String? = when (val code = string()) {
    "SUR", "RUR" -> "RUB"
    else -> code
}

private fun JsonElement?.date(): LocalDate? = string()?.let {
    try {
        LocalDate.parse(it)
    } catch (_: DateTimeParseException) {
        null
    }
}

private fun JsonObject.rows(block: String, optional: Boolean = false): List<Map<String, JsonElement>> {
    val entry = get(block)
    if (entry == null && optional) return emptyList()
    val table = entry?.takeIf { it.isJsonObject }?.asJsonObject ?: throw InvalidMarketData()
    val columns = table.get("columns")?.takeIf { it.isJsonArray }?.asJsonArray ?: throw InvalidMarketData()
    val names = columns.map { it.string() ?: throw InvalidMarketData() }
    if (names.size != names.toSet().size) throw InvalidMarketData()
    val data = table.get("data")?.takeIf { it.isJsonArray }?.asJsonArray ?: throw InvalidMarketData()
    return data.map { entry ->
        val row = entry.takeIf { it.isJsonArray }?.asJsonArray ?: throw InvalidMarketData()
        if (row.size() != names.size) throw InvalidMarketData()
        names.zip(row).toMap()
    }
}
