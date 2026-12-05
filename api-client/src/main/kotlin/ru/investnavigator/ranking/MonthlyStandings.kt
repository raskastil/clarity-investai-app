package ru.investnavigator.ranking

import ru.investnavigator.api.models.MonthlyRanking
import ru.investnavigator.api.models.MonthlyResult
import ru.investnavigator.api.models.RankingRow
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

val rankingZone: ZoneId = ZoneId.of("Europe/Moscow")
fun rankingMonth(clock: Clock): YearMonth = YearMonth.now(clock.withZone(rankingZone))

class MonthlySales {
    private var sales = 0
    private var gross = BigDecimal.ZERO
    private var realized = BigDecimal.ZERO
    private var cost = BigDecimal.ZERO

    fun add(grossRub: BigDecimal, netRub: BigDecimal, disposedCostRub: BigDecimal) {
        if (disposedCostRub.signum() <= 0) return
        sales++
        gross += grossRub
        realized += netRub - disposedCostRub
        cost += disposedCostRub
    }

    fun result() = MonthlyResult(
        sales = sales, proceedsRub = gross.money(), realizedRub = realized.money(),
        returnPercent = if (cost.signum() == 0) null
            else realized.movePointRight(2).divide(cost, 2, RoundingMode.HALF_EVEN).toPlainString(),
    )

    private fun BigDecimal.money() = setScale(2, RoundingMode.HALF_EVEN).toPlainString()
}

data class Participant(val key: String, val alias: String, val sales: Int, val percent: BigDecimal)

private val exampleNeighbors = listOf(
    Participant("a", "Полярная звезда", 5, BigDecimal("12.10")),
    Participant("b", "Север", 3, BigDecimal("8.33")),
    Participant("c", "Спектр", 2, BigDecimal("5.20")),
    Participant("d", "Орбита", 4, BigDecimal("2.50")),
    Participant("e", "Кварц", 1, BigDecimal("0.00")),
    Participant("f", "Ирис", 2, BigDecimal("-4.50")),
)

fun monthlyStandings(
    month: YearMonth, demo: Boolean, viewerId: UUID, result: MonthlyResult,
    publicAlias: String?, peers: List<Participant> = emptyList(),
): MonthlyRanking {
    val viewerKey = viewerId.toString()
    val participants = (if (demo) exampleNeighbors else peers).toMutableList()
    val alias = if (demo) "Вы" else publicAlias
    val percent = result.returnPercent
    if (alias != null && percent != null) participants += Participant(viewerKey, alias, result.sales, percent.toBigDecimal())
    participants.sortWith(compareByDescending<Participant> { it.percent }.thenBy { it.alias }.thenBy { it.key })
    var rank = 0
    val allRows = participants.mapIndexed { index, player ->
        if (index == 0 || participants[index - 1].percent.compareTo(player.percent) != 0) rank = index + 1
        RankingRow(rank = rank, alias = player.alias, sales = player.sales,
            returnPercent = player.percent.toPlainString(), viewer = player.key == viewerKey)
    }
    val viewerIndex = allRows.indexOfFirst { it.viewer }
    val rows = allRows.filterIndexed { index, _ -> index < 5 || viewerIndex >= 0 && index in viewerIndex - 2..viewerIndex + 2 }
    return MonthlyRanking(month = month.toString(), demo = demo, viewer = result.copy(rank = allRows.getOrNull(viewerIndex)?.rank),
        rows = rows, publicAlias = publicAlias)
}
