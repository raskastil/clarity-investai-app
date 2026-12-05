package ru.investnavigator.app.feature

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Duration
import java.time.ZonedDateTime
import java.time.ZoneId
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.investnavigator.app.R

private val monthFormat = DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag("ru"))

private fun rankingMonth(month: String): String = YearMonth.parse(month).format(monthFormat)
    .replaceFirstChar { it.uppercase() }

private fun movement(value: String, formatted: String): String {
    val magnitude = formatted.removePrefix("-").removePrefix("−")
    return when (value.toBigDecimal().signum()) {
        1 -> "↑ +$magnitude"
        -1 -> "↓ −$magnitude"
        else -> "→ $magnitude"
    }
}

@Composable
internal fun ObserveRanking(model: FeatureViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, model) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val zone = ZoneId.of("Europe/Moscow")
            while (true) {
                model.ranking(true)
                val now = ZonedDateTime.now(zone)
                val nextMonth = YearMonth.from(now).plusMonths(1).atDay(1).atStartOfDay(zone)
                delay(Duration.between(now, nextMonth).toMillis().coerceAtLeast(1L))
            }
        }
    }
}

@Composable
internal fun MonthlyRankingCard(state: FeatureState, model: FeatureViewModel, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = open, modifier = Modifier.fillMaxWidth().testTag("profile_ranking"),
        shape = MaterialTheme.shapes.large, color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.clarity_ranking), Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge)
                Text("›", style = MaterialTheme.typography.titleLarge, color = colors.primary)
            }
            ResultBlock(state.ranking, { model.ranking(true) }) { ranking ->
                Text(rankingMonth(ranking.month), style = MaterialTheme.typography.labelLarge)
                val result = ranking.viewer
                val realized = movement(result.realizedRub, moneyText(Money(result.realizedRub, "RUB")))
                Text(stringResource(R.string.clarity_realized_month), style = MaterialTheme.typography.bodyMedium)
                Text(realized, style = MaterialTheme.typography.headlineSmall.clarityNumbers(),
                    color = changeColor(result.realizedRub), fontWeight = FontWeight.SemiBold)
                result.returnPercent?.let { percent ->
                    Text(movement(percent, decimalText(percent, 2) + " %"), color = changeColor(percent),
                        style = MaterialTheme.typography.titleMedium.clarityNumbers())
                }
                HorizontalDivider()
                Text(stringResource(R.string.clarity_sale_count, result.sales))
                Text(stringResource(R.string.clarity_sale_proceeds, moneyText(Money(result.proceedsRub, "RUB"))))
                Text(result.rank?.let { stringResource(R.string.clarity_viewer_rank, it) }
                    ?: stringResource(R.string.clarity_unranked), color = colors.onSurfaceVariant)
                if (ranking.demo) Text(stringResource(R.string.clarity_demo_ranking), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RankingScreen(state: FeatureState, model: FeatureViewModel, back: () -> Unit) {
    ObserveRanking(model)
    val viewer = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    FeatureColumn(R.string.clarity_ranking, "ranking_screen", back) {
        ActionStatus(state)
        ResultBlock(state.ranking, { model.ranking(true) }) { ranking ->
            Text(rankingMonth(ranking.month), style = MaterialTheme.typography.headlineMedium)
            if (ranking.demo) Text(stringResource(R.string.clarity_demo_ranking_note), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.clarity_rank_rule), style = MaterialTheme.typography.bodySmall)
            if (ranking.rows.any { it.viewer }) {
                FeatureButton(R.string.clarity_my_rank, "ranking_my_place") { scope.launch { viewer.bringIntoView() } }
            } else Text(stringResource(R.string.clarity_unranked))
            if (ranking.rows.isEmpty()) Text(stringResource(R.string.clarity_empty_ranking))
            else BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stacked = maxWidth / LocalDensity.current.fontScale < 280.dp
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!stacked) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        Text("№", Modifier.weight(.55f), style = MaterialTheme.typography.labelMedium)
                        Text(stringResource(R.string.clarity_player), Modifier.weight(1.7f), style = MaterialTheme.typography.labelMedium)
                        Text(stringResource(R.string.clarity_sales), Modifier.weight(.85f), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End)
                        Text(stringResource(R.string.clarity_result), Modifier.weight(1.35f), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End)
                    }
                    ranking.rows.forEach { row ->
                        val modifier = if (row.viewer) Modifier.bringIntoViewRequester(viewer).testTag("ranking_viewer") else Modifier
                        val alias = if (row.viewer && !ranking.demo) stringResource(R.string.clarity_player_you, row.alias) else row.alias
                        RankingTableRow(row, alias, stacked, modifier)
                    }
                }
            }
            if (!ranking.demo) Participation(ranking.publicAlias, !state.busy, model::rankingParticipation)
        }
    }
}

@Composable
private fun RankingTableRow(row: RankingRow, alias: String, stacked: Boolean, modifier: Modifier) {
    val change = movement(row.returnPercent, decimalText(row.returnPercent, 2) + " %")
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small,
        color = if (row.viewer) colors.primaryContainer else colors.surface,
        border = if (row.viewer) BorderStroke(1.dp, colors.primary) else null) {
        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(row.rank.toString(), Modifier.weight(.55f), style = MaterialTheme.typography.bodyMedium.clarityNumbers())
            Column(Modifier.weight(if (stacked) 1.8f else 1.7f)) {
                Text(alias, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                if (stacked) Text(stringResource(R.string.clarity_sale_count, row.sales), style = MaterialTheme.typography.bodySmall)
            }
            if (!stacked) Text(row.sales.toString(), Modifier.weight(.85f), textAlign = TextAlign.End,
                style = MaterialTheme.typography.bodyMedium.clarityNumbers())
            Text(change, Modifier.weight(1.35f), textAlign = TextAlign.End,
                style = MaterialTheme.typography.bodyMedium.clarityNumbers(), color = changeColor(row.returnPercent))
        }
    }
}

private val publicAliasPattern = Regex("[\\p{L}\\p{N} _-]{2,24}")

@Composable
private fun Participation(saved: String?, enabled: Boolean, update: (String?) -> Unit) {
    var alias by rememberSaveable(saved) { mutableStateOf(saved.orEmpty()) }
    FeatureCard {
        SectionTitle(R.string.clarity_participation)
        Text(stringResource(R.string.clarity_participation_detail), style = MaterialTheme.typography.bodyMedium)
        FeatureField(alias, { alias = it.take(24) }, R.string.clarity_public_alias, "ranking_alias", enabled = enabled)
        FeatureButton(if (saved == null) R.string.clarity_join else R.string.feature_save, "ranking_join",
            enabled && publicAliasPattern.matches(alias.trim()) && alias.trim() != saved) { update(alias.trim()) }
        if (saved != null) TextButton(onClick = { update(null) }, enabled = enabled) {
            Text(stringResource(R.string.clarity_leave))
        }
    }
}
