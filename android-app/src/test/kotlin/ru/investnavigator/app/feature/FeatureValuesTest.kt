package ru.investnavigator.app.feature

import java.math.BigDecimal
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.InstrumentKind
import ru.investnavigator.api.models.Money
import ru.investnavigator.api.models.TradeSide
import ru.investnavigator.app.R

class FeatureValuesTest {
    private val stock = Instrument("MOEX:TQBR:SBER", "SBER", "Сбербанк", "MOEX", InstrumentKind.STOCK, "RUB")

    @Test
    fun russianDecimalsAcceptGroupingAndPreserveExactValue() {
        assertEquals(BigDecimal("12345.075"), parseDecimal("12\u202f345,075"))
        assertEquals(BigDecimal("0.1"), parseDecimal("0.1"))
        listOf("12 34", "1, 2", "1.000,25", "1e3", "-1", "0,123456789", "1,").forEach {
            assertNull(it, parseDecimal(it))
        }
        assertEquals("1 234,50 ₽", moneyText(Money("1234.5", "RUB"))
            .replace('\u00a0', ' ').replace('\u202f', ' '))
    }

    @Test
    fun tradeEncodesCanonicalDecimalsWithInstrumentCurrency() {
        val id = UUID.fromString("fafe719d-57ab-45f8-9c90-1add81faae5a")
        val validated = validateTrade(stock, TradeSide.BUY, TradeInput("1,250", "260,50", ""), null, id)
        val request = checkNotNull(validated.request)
        assertEquals(id, request.id)
        assertEquals("MOEX:TQBR:SBER", request.instrumentId)
        assertEquals("1.25", request.quantity)
        assertEquals(Money("260.5", "RUB"), request.unitPrice)
        assertEquals(Money("0", "RUB"), request.fee)
    }

    @Test
    fun saleCannotExceedAvailableHoldingAndPurchasePriceMustBePositive() {
        val id = UUID.randomUUID()
        val excessive = validateTrade(stock, TradeSide.SELL, TradeInput("20,01", "260", "0"), "20", id)
        assertNull(excessive.request)
        assertEquals(R.string.feature_sell_more_than_owned, excessive.quantityError)
        val invalidPrice = validateTrade(stock, TradeSide.BUY, TradeInput("1", "0", "-1"), null, id)
        assertNull(invalidPrice.request)
        assertEquals(R.string.feature_positive_decimal, invalidPrice.priceError)
        assertEquals(R.string.feature_nonnegative_decimal, invalidPrice.feeError)
    }
}
