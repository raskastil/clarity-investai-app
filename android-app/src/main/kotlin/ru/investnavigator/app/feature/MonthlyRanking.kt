package ru.investnavigator.app.feature

internal data class MonthlyResult(
    val sales: Int, val proceedsRub: String, val realizedRub: String,
    val returnPercent: String?, val rank: Int?,
)
internal data class RankingRow(val rank: Int, val alias: String, val sales: Int, val returnPercent: String, val viewer: Boolean)
internal data class MonthlyRanking(
    val month: String, val demo: Boolean, val viewer: MonthlyResult,
    val rows: List<RankingRow>, val publicAlias: String?,
)

internal fun ru.investnavigator.api.models.MonthlyRanking.toPresentation() = MonthlyRanking(
    month, demo, MonthlyResult(viewer.sales, viewer.proceedsRub, viewer.realizedRub, viewer.returnPercent, viewer.rank),
    rows.map { RankingRow(it.rank, it.alias, it.sales, it.returnPercent, it.viewer) }, publicAlias,
)
