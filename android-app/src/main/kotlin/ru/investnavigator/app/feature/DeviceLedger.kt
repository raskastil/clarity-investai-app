package ru.investnavigator.app.feature

import ru.investnavigator.ranking.MonthlySales
import ru.investnavigator.ranking.rankingZone
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.OffsetDateTime
import java.time.YearMonth

internal data class DeviceTrade(val request: TransactionRequest, val at: OffsetDateTime, val receiptBase: String = "RUB")

private class DeviceHolding(val asset: DeviceAsset) {
    var quantity: BigDecimal = BigDecimal.ZERO
    var costRub: BigDecimal = BigDecimal.ZERO
    val currentRub get() = quantity * asset.price.toBigDecimal() * rubPerUnit(asset.instrument.currency)
    val previousRub get() = quantity * asset.previous.toBigDecimal() * rubPerUnit(asset.instrument.currency)
}

private fun rubPerUnit(currency: String): BigDecimal = when (currency) {
    "USD" -> BigDecimal("100")
    "RUB" -> BigDecimal.ONE
    else -> throw FeatureFailure(400)
}

private fun BigDecimal.inCurrency(currency: String) = Money(
    divide(rubPerUnit(currency), 2, RoundingMode.HALF_EVEN).toPlainString(), currency,
)

internal class DeviceLedger(private val base: String, private val month: YearMonth) {
    private val holdings = linkedMapOf<String, DeviceHolding>()
    private var realizedRub = BigDecimal.ZERO
    val monthly = MonthlySales()
    val transactions = mutableListOf<Transaction>()

    fun apply(entry: DeviceTrade): Transaction {
        val request = entry.request
        val asset = deviceAsset(request.instrumentId)
        val currency = asset.instrument.currency
        if (request.unitPrice.currency != currency || request.fee.currency != currency) throw FeatureFailure(400)
        val quantity = decimal(request.quantity, 16)
        val price = decimal(request.unitPrice.amount, 12)
        val fee = decimal(request.fee.amount, 12)
        val increment = requireNotNull(asset.instrument.quantityIncrement).toBigDecimal()
        if (quantity.signum() <= 0 || price.signum() <= 0 || quantity.remainder(increment).signum() != 0) throw FeatureFailure(400)
        val position = holdings.getOrPut(request.instrumentId) { DeviceHolding(asset) }
        val rate = rubPerUnit(currency)
        val gross = price * quantity * rate
        val gain = when (request.side) {
            TradeSide.BUY -> {
                position.quantity += quantity
                position.costRub += gross + fee * rate
                null
            }
            TradeSide.SELL -> {
                if (position.quantity < quantity) throw FeatureFailure(409, "insufficient_position")
                val cost = if (quantity.compareTo(position.quantity) == 0) position.costRub
                    else (position.costRub * quantity).divide(position.quantity, MathContext.DECIMAL128)
                position.quantity -= quantity
                position.costRub -= cost
                val net = gross - fee * rate
                if (YearMonth.from(entry.at.atZoneSameInstant(rankingZone)) == month) monthly.add(gross, net, cost)
                (net - cost).also { realizedRub += it }
            }
        }
        return Transaction(request.id, request.instrumentId, request.side, quantity.decimalText(), request.unitPrice,
            request.fee, entry.at, gain?.inCurrency(base)).also(transactions::add)
    }

    private fun decimal(value: String, digits: Int): BigDecimal {
        if (value.length > 26 || !decimalFormat.matches(value)) throw FeatureFailure(400)
        val n = value.toBigDecimal().stripTrailingZeros()
        if (n.scale() > 8 || n.precision() - n.scale() > digits) throw FeatureFailure(400)
        return n
    }

    fun positions(): List<Position> = holdings.values.filter { it.quantity.signum() > 0 }.map { p ->
        val daily = p.currentRub - p.previousRub
        Position(p.asset.instrument, p.quantity.decimalText(), p.currentRub.inCurrency(base),
            deviceSource.takeIf { p.asset.instrument.currency != base }, null, true,
            daily.inCurrency(base), percentOf(daily, p.previousRub), p.asset.period)
    }

    fun overview(): Overview {
        val open = holdings.values.filter { it.quantity.signum() > 0 }
        val value = open.sumOf { it.currentRub }
        val previous = open.sumOf { it.previousRub }
        val cost = open.sumOf { it.costRub }
        val allocation = open.groupBy { it.asset.instrument.kind }.map { (kind, members) ->
            Allocation(kind, percentOf(members.sumOf { it.currentRub }, value))
        }
        val largest = open.maxByOrNull { it.currentRub }
        val insights = largest?.let { listOf(PortfolioInsight("concentration",
            "Наибольшая позиция — " + it.asset.instrument.name + " (" + percentOf(it.currentRub, value).replace('.', ',') + " %).")) }.orEmpty()
        return Overview(value.inCurrency(base), cost.inCurrency(base), (value - cost).inCurrency(base),
            percentOf(value - cost, cost), realizedRub.inCurrency(base), allocation, deviceSource,
            PortfolioCoverage(open.size, open.size), insights, previous.inCurrency(base),
            (value - previous).inCurrency(base), percentOf(value - previous, previous), Overview.DailyBasis.DEMO_REFERENCE)
    }

    private companion object {
        val decimalFormat = Regex("""[0-9]+(?:\.[0-9]+)?""")
    }
}
