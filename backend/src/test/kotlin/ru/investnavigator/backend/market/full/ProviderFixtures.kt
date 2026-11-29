package ru.investnavigator.backend.market.full

import okhttp3.HttpUrl
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import javax.sql.DataSource
import org.postgresql.ds.PGSimpleDataSource

internal fun noDemoDatabase(): DataSource = PGSimpleDataSource().apply {
    setUrl("jdbc:postgresql://127.0.0.1:1/unused?connectTimeout=1")
}

internal val testTime: Instant = Instant.parse("2026-11-29T20:15:00Z")

internal class AdjustableClock(private var now: Instant = testTime) : Clock() {
    override fun instant(): Instant = now
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)

    fun advance(seconds: Long) {
        now = now.plus(Duration.ofSeconds(seconds))
    }
}

internal class FixtureHttp(private val response: (HttpUrl) -> String) : MarketHttp {
    val requests = mutableListOf<HttpUrl>()

    override fun get(url: HttpUrl): ByteArray {
        requests.add(url)
        return response(url).toByteArray(Charsets.UTF_8)
    }
}

internal val krakenMetadata = """
    {"error":[],"result":{
      "XXBTZUSD":{"altname":"XBTUSD","wsname":"XBT/USD","base":"XXBT","quote":"ZUSD","lot_decimals":8,"lot_multiplier":1},
      "XETHZUSD":{"altname":"ETHUSD","wsname":"ETH/USD","base":"XETH","quote":"ZUSD","lot_decimals":6,"lot_multiplier":1}
    }}
""".trimIndent()

internal fun krakenTicker(key: String, price: String): String =
    """{"error":[],"result":{"$key":{"c":["$price","0.12"],"o":"2","p":["3","4"],"v":["5","6"]}}}"""

internal fun krakenDaily(vararg daysAndCloses: Pair<String, String>, key: String = "XXBTZUSD"): String {
    val records = daysAndCloses.joinToString(",") { (date, close) ->
        val seconds = Instant.parse("${date}T00:00:00Z").epochSecond
        """[$seconds,"10","200","1","$close","10","1.5",42]"""
    }
    return """{"error":[],"result":{"$key":[$records],"last":123}}"""
}

internal fun moexBoard(currency: String = "SUR", board: String = "TQBR", lot: Int = 10): String = """
    {
      "securities":{"columns":["PREVPRICE","CURRENCYID","PREVDATE","BOARDID","SECID","LOTSIZE"],
        "data":[[254.65,"$currency","2026-11-27","$board","SBER",$lot]]},
      "marketdata":{"columns":["SYSTIME","NUMTRADES","SECID","LAST","BOARDID"],
        "data":[["2026-11-29 23:00:00",3,"SBER",260,"$board"]]}
    }
""".trimIndent()

internal fun moexHistoryPage(index: Int, rows: String): String = """
    {
      "history":{"columns":["TRADEDATE","LOW","VOLUME","SECID","TRADINGSESSION","CLOSE","BOARDID","HIGH","OPEN","CURRENCYID"],
        "data":[$rows]},
      "history.cursor":{"columns":["PAGESIZE","TOTAL","INDEX"],"data":[[2,4,$index]]}
    }
""".trimIndent()

internal fun cbrXml(date: String, currencies: String = cbrCurrencies): String =
    """<?xml version="1.0" encoding="UTF-8"?><ValCurs Date="$date">$currencies</ValCurs>"""

private val cbrCurrencies = """
    <Valute ID="USD"><CharCode>USD</CharCode><Nominal>10</Nominal><Value>850,50</Value></Valute>
    <Valute ID="EUR"><Value>95,00</Value><CharCode>EUR</CharCode><Nominal>1</Nominal></Valute>
""".trimIndent()

internal fun networkFailure(): Nothing = throw IOException("fixture outage")
