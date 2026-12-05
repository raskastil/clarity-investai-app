package ru.investnavigator.app.feature

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketPresentationTest {
    @Test fun nearestDepthLevelsMeetAtSpreadAndShareOneQuantityScale() {
        val asks = listOf(DepthLevel("261.1", "4"), DepthLevel("260.6", "5"), DepthLevel("269", "99"))
        val bids = listOf(DepthLevel("259.5", "8"), DepthLevel("259.9", "2"), DepthLevel("252", "100"))
        val ladder = visibleDepth(asks, bids, 2)
        assertEquals(listOf("261.1", "260.6"), ladder.asks.map { it.price })
        assertEquals(listOf("259.9", "259.5"), ladder.bids.map { it.price })
        assertEquals("8", ladder.maxSize.toPlainString())
        assertTrue(visibleDepth(emptyList(), bids, 3).asks.isEmpty())
        assertEquals(0, visibleDepth(emptyList(), emptyList(), 3).maxSize.signum())
    }

    @Test fun previewAndReceiptApplyCommissionOnceToGrossValue() {
        val unit = Money("260", "RUB")
        assertEquals(Money("5200", "RUB"), tradeTotal(TradeSide.SELL, "20", unit, Money("0", "RUB")))
        val fee = Money("1.25", "RUB")
        assertEquals(Money("5198.75", "RUB"), tradeTotal(TradeSide.SELL, "20", unit, fee))
        assertEquals(Money("5201.25", "RUB"), tradeTotal(TradeSide.BUY, "20", unit, fee))
    }
}
