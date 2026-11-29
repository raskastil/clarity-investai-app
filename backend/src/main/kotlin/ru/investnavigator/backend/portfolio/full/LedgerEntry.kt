package ru.investnavigator.backend.portfolio.full

import com.google.gson.JsonObject
import ru.investnavigator.api.models.FxEvidence
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.Money
import ru.investnavigator.api.models.TradeSide
import ru.investnavigator.api.models.Transaction
import ru.investnavigator.api.models.TransactionRequest
import ru.investnavigator.backend.auth.full.invalid
import ru.investnavigator.backend.auth.full.objectValue
import ru.investnavigator.backend.auth.full.optionalString
import ru.investnavigator.backend.auth.full.parseEnum
import ru.investnavigator.backend.auth.full.parseUuid
import ru.investnavigator.backend.auth.full.string
import ru.investnavigator.backend.auth.full.utc
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

internal val accountingPrecision = MathContext.DECIMAL128

internal fun BigDecimal.decimal(): String = stripTrailingZeros().toPlainString()

internal fun BigDecimal.money(currency: String): Money =
    Money(setScale(2, RoundingMode.HALF_EVEN).toPlainString(), currency)

internal class LedgerEntry(
    val request: TransactionRequest,
    val instrument: Instrument,
    val executedAt: Instant,
    val recordedAt: Instant,
    val tradeFx: Map<String, FxEvidence>,
) {
    val quantity: BigDecimal = request.quantity.toBigDecimal()
    val gross: BigDecimal = quantity.multiply(request.unitPrice.amount.toBigDecimal())
    val fee: BigDecimal = request.fee.amount.toBigDecimal()
    val currency = request.unitPrice.currency
    val buying = request.side == TradeSide.BUY

    fun wire(base: String, realized: BigDecimal?, evidence: FxEvidence?): Transaction = Transaction(
        id = request.id,
        instrumentId = request.instrumentId,
        side = request.side,
        quantity = quantity.decimal(),
        unitPrice = request.unitPrice,
        fee = request.fee,
        timestamp = executedAt.utc(),
        realizedGain = realized?.money(base),
        recordedAt = recordedAt.utc(),
        fxEvidence = evidence,
    )
}

private val decimalFormat = Regex("[0-9]+(?:\\.[0-9]+)?")
private val currencyFormat = Regex("[A-Z]{3}")
private val instrumentFormat = Regex("[A-Z0-9]+:[A-Z0-9]+:[A-Z0-9]+")

internal fun parseTrade(body: JsonObject): TransactionRequest {
    val id = parseUuid(body.string("id", 36)) ?: invalid()
    val instrument = body.string("instrumentId", 80).also { if (!instrumentFormat.matches(it)) invalid() }
    val side = parseEnum<TradeSide>(body.string("side", 4))
    val quantity = parseDecimal(body.string("quantity", 25), integerDigits = 16, positive = true)
    val price = parseMoney(body.objectValue("unitPrice"), positive = true)
    val fee = parseMoney(body.objectValue("fee"), positive = false)
    val executedAt = body.optionalString("executedAt", 40)?.let(::parseTradeTime)
    return TransactionRequest(id, instrument, side, quantity, price, fee, executedAt)
}

private fun parseMoney(body: JsonObject, positive: Boolean): Money {
    val currency = body.string("currency", 3).also { if (!currencyFormat.matches(it)) invalid() }
    return Money(parseDecimal(body.string("amount", 21), integerDigits = 12, positive = positive), currency)
}

private fun parseDecimal(value: String, integerDigits: Int, positive: Boolean): String {
    if (!decimalFormat.matches(value)) invalid()
    val number = value.toBigDecimal().stripTrailingZeros()
    if ((positive && number.signum() == 0) || number.scale() > 8 || number.precision() - number.scale() > integerDigits) {
        invalid()
    }
    return number.toPlainString()
}

private fun parseTradeTime(value: String): OffsetDateTime = try {
    val parsed = OffsetDateTime.parse(value)
    if (parsed.year !in 1900..9999) invalid()
    parsed.toInstant().utc()
} catch (_: DateTimeParseException) {
    invalid()
}

internal class Conversion private constructor(val rate: BigDecimal, val evidence: FxEvidence?) {
    fun apply(amount: BigDecimal): BigDecimal = amount.multiply(rate, accountingPrecision)

    companion object {
        val identity = Conversion(BigDecimal.ONE, null)

        fun forEvidence(from: String, to: String, evidence: FxEvidence?): Conversion? {
            if (from == to) return identity
            if (evidence == null || evidence.rate.length > 64 || !decimalFormat.matches(evidence.rate)) return null
            val rate = evidence.rate.toBigDecimal()
            if (rate.signum() <= 0) return null
            return when {
                evidence.fromCurrency == from && evidence.toCurrency == to -> Conversion(rate, evidence)
                evidence.fromCurrency == to && evidence.toCurrency == from ->
                    Conversion(BigDecimal.ONE.divide(rate, accountingPrecision), evidence)
                else -> null
            }
        }
    }
}

internal class Holding(val instrument: Instrument) {
    var quantity: BigDecimal = BigDecimal.ZERO
        private set
    var cost: BigDecimal? = BigDecimal.ZERO
        private set

    fun apply(entry: LedgerEntry, conversion: Conversion?): BigDecimal? {
        if (entry.buying) {
            quantity += entry.quantity
            val converted = conversion?.apply(entry.gross + entry.fee)
            cost = cost?.let { previous -> converted?.let(previous::add) }
            return null
        }
        val remaining = quantity - entry.quantity
        check(remaining.signum() >= 0)
        val removedCost = if (remaining.signum() == 0) cost else cost?.let {
            it.multiply(entry.quantity).divide(quantity, accountingPrecision)
        }
        quantity = remaining
        cost = if (remaining.signum() == 0) BigDecimal.ZERO else cost?.let { removedCost?.let(it::subtract) }
        val proceeds = conversion?.apply(entry.gross - entry.fee)
        return removedCost?.let { proceeds?.subtract(it) }
    }
}
