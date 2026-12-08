package ru.investnavigator.app.feature

import ru.investnavigator.app.chart.Candle
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

internal val fixtureTime: OffsetDateTime = OffsetDateTime.parse("2026-10-30T15:40:00Z")
internal val deviceSource = DataSource(SourceKind.SYNTHETIC, "Учебный срез Clarity на устройстве", fixtureTime, FreshnessStatus.SNAPSHOT)
internal fun BigDecimal.decimalText(): String = stripTrailingZeros().toPlainString()
internal fun percentOf(value: BigDecimal, basis: BigDecimal): String =
    if (basis.signum() == 0) "0.00" else value.movePointRight(2).divide(basis, 2, RoundingMode.HALF_EVEN).toPlainString()

internal data class DeviceAsset(
    val instrument: Instrument, val price: String, val previous: String, val units: String, val purchasePrice: String,
) {
    val period = if (instrument.kind == InstrumentKind.CRYPTO) ChangePeriod.ROLLING_24H else ChangePeriod.PREVIOUS_CLOSE

    fun initialTrade(): DeviceTrade {
        val at = fixtureTime.minusDays(7)
        val seedId = UUID.nameUUIDFromBytes(("Clarity/seed/" + instrument.id).toByteArray(Charsets.UTF_8))
        val request = TransactionRequest(seedId, instrument.id, TradeSide.BUY, units,
            Money(purchasePrice, instrument.currency), Money("0", instrument.currency), at)
        return DeviceTrade(request, at)
    }

    fun quote() = Quote(deviceSource, Money(price, instrument.currency), Money(previous, instrument.currency),
        percentOf(price.toBigDecimal() - previous.toBigDecimal(), previous.toBigDecimal()), period, null)
}

internal val deviceAssets = listOf(
    DeviceAsset(Instrument("MOEX:TQBR:SBER", "SBER", "Сбербанк", "MOEX", InstrumentKind.STOCK, "RUB", "10"), "260", "254.65", "120", "240"),
    DeviceAsset(Instrument("MOEX:TQBR:VTBR", "VTBR", "ВТБ", "MOEX", InstrumentKind.STOCK, "RUB", "1"), "122.30", "120", "1000", "107.20"),
    DeviceAsset(Instrument("DEMOCRYPTO:ETH:USD", "ETH/USD", "Эфир", "DEMOCRYPTO", InstrumentKind.CRYPTO, "USD", "0.00000001"), "3000", "3021", "0.02", "3000"),
    DeviceAsset(Instrument("DEMOCRYPTO:BTC:USD", "BTC/USD", "Биткоин", "DEMOCRYPTO", InstrumentKind.CRYPTO, "USD", "0.00000001"), "60000", "59000", "0.004", "55000"),
    DeviceAsset(Instrument("DEMO:FICTIONAL:BLB", "BLB", "Билби (вымышленный фонд)", "DEMO", InstrumentKind.FUND, "RUB", "1"), "16.25", "16.10", "4000", "15"),
).associateBy { it.instrument.id }

internal fun deviceAsset(id: String): DeviceAsset = deviceAssets[id] ?: throw FeatureFailure(404)

internal val deviceMarkets = listOf(
    Market("MOEX", "Московская биржа", MarketCapabilities(true, true, true)),
    Market("DEMOCRYPTO", "Учебный крипторынок", MarketCapabilities(true, true, true)),
    Market("DEMO", "Учебный рынок Clarity", MarketCapabilities(true, true, false)),
)

internal class DeviceFeed(private val clock: Clock, loadCsv: () -> List<String>) {
    // OHLCV rows exported from the same V2, V5 and V7 synthetic snapshots used by Ktor.
    private val history by lazy {
        loadCsv().map { line ->
            val values = line.split(',')
            val day = LocalDate.parse(values[1])
            val at = day.atTime(fixtureTime.toLocalTime()).atOffset(ZoneOffset.UTC)
            values[0] to Candle(at, values[2], values[3], values[4], values[5], values[6], true, day)
        }.groupBy({ it.first }, { it.second })
    }

    private val replayStart by lazy { clock.instant() }
    private val replayCloses = listOf("260.00", "259.98", "260.04", "260.02", "260.00")
    private fun replayIndex() = ((clock.instant().epochSecond - replayStart.epochSecond) / 5)
        .coerceIn(0, replayCloses.lastIndex.toLong()).toInt()

    fun candles(id: String, interval: CandleInterval): CandleSeries {
        val asset = deviceAsset(id)
        val daily = history[id].orEmpty()
        if (id != "MOEX:TQBR:SBER") return CandleSeries(id, interval, asset.instrument.currency, deviceSource,
            if (interval == CandleInterval.DAY) daily else emptyList())
        val step = replayIndex()
        val at = fixtureTime.plusSeconds(5L * step)
        val source = deviceSource.copy(name = "Учебное воспроизведение SBER", timestamp = at)
        val last = daily.lastOrNull() ?: return CandleSeries(id, interval, "RUB", source, emptyList())
        val points = when (interval) {
            CandleInterval.DAY -> daily.dropLast(1) + last.copy(close = replayCloses[step],
                volume = (last.volume!!.toLong() + 10L * step).toString(), complete = step == replayCloses.lastIndex)
            CandleInterval.FIFTEEN_MINUTES -> intraday(step)
            CandleInterval.HOUR -> intraday(step).groupBy { it.timestamp.withMinute(0) }.map { (hour, bars) ->
                Candle(hour, bars.first().open, bars.maxOf { it.high.toBigDecimal() }.decimalText(),
                    bars.minOf { it.low.toBigDecimal() }.decimalText(), bars.last().close,
                    bars.sumOf { it.volume!!.toLong() }.toString(), bars.last().complete, hour.toLocalDate())
            }
        }
        return CandleSeries(id, interval, "RUB", source, points)
    }

    private fun intraday(step: Int): List<Candle> {
        val finalBar = sberQuarterHours.last()
        val updated = finalBar.copy(close = replayCloses[step],
            volume = (finalBar.volume!!.toLong() + 10L * step).toString(), complete = step == replayCloses.lastIndex)
        return sberQuarterHours.dropLast(1) + updated
    }

    fun depth(id: String): MarketDepth {
        deviceAsset(id)
        if (id != "MOEX:TQBR:SBER") return MarketDepth(null, DepthUnavailableReason.UNSUPPORTED_INSTRUMENT)
        val at = OffsetDateTime.now(clock).withNano(0)
        val tick = Math.floorMod(at.toEpochSecond(), 23).toInt()
        fun side(bid: Boolean) = (0 until 20).map { i ->
            val offset = BigDecimal("0.05") + BigDecimal("0.01") * i.toBigDecimal()
            val price = BigDecimal("260") + if (bid) -offset else offset
            val volume = 20 + (i * 13 + tick + if (bid) 3 else 7) % 35 * 10
            DepthLevel(price.toPlainString(), volume.toString())
        }
        return MarketDepth(DepthSnapshot("SBER", "SBER", "RUB", DepthSource.DEMO_SYNTHETIC,
            at, FreshnessStatus.SNAPSHOT, side(true), side(false), "0.10"), null)
    }
}
