package ru.investnavigator.ranking

import ru.investnavigator.api.models.MonthlyResult
import java.time.YearMonth
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

class MonthlyStandingsTest {
    @Test
    fun viewerBelowLeadersSeesTwoNeighborsOnEachSide() {
        val viewer = UUID.randomUUID()
        val others = (1..18).map { Participant(it.toString(), "Игрок $it", it, it.toBigDecimal()) }
        val table = monthlyStandings(YearMonth.of(2026, 12), false, viewer,
            MonthlyResult(sales = 2, proceedsRub = "103.50", realizedRub = "3.50", returnPercent = "3.50"), "Зенит", others)
        assertEquals(16, table.viewer.rank)
        assertEquals(listOf(1, 2, 3, 4, 5, 14, 15, 16, 17, 18), table.rows.map { it.rank })
        assertEquals("Зенит", table.rows.single { it.viewer }.alias)
    }
}
