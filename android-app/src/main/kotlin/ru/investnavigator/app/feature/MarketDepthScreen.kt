package ru.investnavigator.app.feature

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import ru.investnavigator.app.R
import java.math.BigDecimal
import java.math.MathContext

@Composable
internal fun MarketDepthScreen(id: String, state: FeatureState, model: FeatureViewModel, back: () -> Unit) {
    val result = state.marketDepth[id] ?: ResultState()
    val current by rememberUpdatedState(result)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val owner = state.profile?.id
    LaunchedEffect(lifecycle, id, owner) {
        if (owner != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!current.loading) model.marketDepth(id, force = true)
            while (true) {
                delay(if (current.value?.snapshot?.source == DepthSource.DEMO_SYNTHETIC) 5_000L else 15_000L)
                if (!current.loading && current.value?.snapshot != null) model.marketDepth(id, force = true)
            }
        }
    }
    val book = result.value?.snapshot
    val symbol = book?.symbol ?: state.instruments[id]?.value?.instrument?.symbol ?: id.substringAfterLast(':')
    var manual by remember { mutableStateOf(false) }
    var announcement by remember { mutableStateOf("") }
    val refreshed = stringResource(R.string.feature_depth_updated)
    val unavailable = stringResource(R.string.feature_depth_refresh_failed)
    LaunchedEffect(result.loading, result.value, result.error) {
        if (manual && !result.loading) {
            announcement = if (result.error == null && book != null) "$refreshed · ${marketDateText(book.observedAt, true)}"
                else if (book != null) unavailable else ""
            manual = false
        }
    }
    FeatureColumn(R.string.feature_market_depth, "market_depth_screen", back, compactHeader = true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(symbol, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            TextButton(onClick = { manual = true; model.marketDepth(id, force = true) }, enabled = !result.loading,
                modifier = Modifier.testTag("depth_refresh")) { Text(stringResource(R.string.feature_depth_refresh)) }
        }
        if (result.loading && book == null) LoadingMark()
        ErrorLine(result.error)
        if (result.error != null && book != null) Text(unavailable, style = MaterialTheme.typography.bodySmall)
        if (book != null) DepthBook(book, state.profile?.mode == ExperienceMode.PRO)
        else result.value?.let { DepthUnavailable(it.unavailableReason) }
        if (announcement.isNotEmpty()) Text(announcement, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DepthUnavailable(reason: DepthUnavailableReason?) {
    val label = when (reason) {
        DepthUnavailableReason.SUBSCRIPTION_REQUIRED -> R.string.feature_depth_subscription_required
        DepthUnavailableReason.PROVIDER_DISABLED -> R.string.feature_depth_provider_disabled
        DepthUnavailableReason.UNSUPPORTED_INSTRUMENT -> R.string.feature_depth_unsupported
        DepthUnavailableReason.PROVIDER_UNAVAILABLE, null -> R.string.feature_depth_unavailable
    }
    Text(stringResource(label), Modifier.testTag("depth_unavailable").semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun DepthBook(book: DepthSnapshot, pro: Boolean) {
    val demo = book.source == DepthSource.DEMO_SYNTHETIC
    if (demo) Text(stringResource(R.string.feature_depth_demo), Modifier.testTag("depth_demo"),
        style = MaterialTheme.typography.titleMedium)
    val name = stringResource(if (demo) R.string.clarity_screen_demo_data_source else R.string.feature_depth_kraken)
    SourceLine(DataSource(if (demo) SourceKind.SYNTHETIC else SourceKind.EXCHANGE, name, book.observedAt,
        if (demo) FreshnessStatus.SNAPSHOT else book.freshness), Modifier.testTag("depth_observed"), showSeconds = true)
    var expanded by rememberSaveable(book.symbol) { mutableStateOf(false) }
    val count = if (pro && expanded) 20 else if (pro) 5 else 3
    val (asks, bids, maxSize) = remember(book, count) { visibleDepth(book.asks, book.bids, count) }
    if (asks.isEmpty() && bids.isEmpty()) {
        Text(stringResource(R.string.market_depth_empty_book))
        return
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(stringResource(R.string.feature_depth_price, book.quoteAsset), Modifier.weight(1f),
            color = muted, style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.feature_depth_quantity, book.baseAsset), Modifier.weight(1f),
            color = muted, textAlign = TextAlign.End, style = MaterialTheme.typography.labelLarge)
    }
    DepthLevels(asks, maxSize, selling = true)
    if (asks.isNotEmpty() && bids.isNotEmpty()) {
        val mid = (asks.last().price.toBigDecimal() + bids.first().price.toBigDecimal()).divide(BigDecimal("2"))
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 8.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuoteMetric(Modifier.weight(1f), stringResource(R.string.market_depth_mid), moneyText(Money(mid.toPlainString(), book.quoteAsset)))
            QuoteMetric(Modifier.weight(1f).testTag("depth_spread"), stringResource(R.string.feature_depth_spread),
                moneyText(Money(book.spread, book.quoteAsset)))
        }
    }
    DepthLevels(bids, maxSize, selling = false)
    if (pro && (book.bids.size > 5 || book.asks.size > 5)) {
        TextButton(onClick = { expanded = !expanded }) {
            Text(stringResource(if (expanded) R.string.feature_depth_fewer else R.string.feature_depth_more))
        }
    }
    if (!pro) Text(stringResource(R.string.market_depth_explanation), style = MaterialTheme.typography.bodySmall, color = muted)
}

internal data class VisibleDepth(val asks: List<DepthLevel>, val bids: List<DepthLevel>, val maxSize: BigDecimal)

internal fun visibleDepth(asks: List<DepthLevel>, bids: List<DepthLevel>, count: Int): VisibleDepth {
    val sell = asks.sortedBy { it.price.toBigDecimal() }.take(count).reversed()
    val buy = bids.sortedByDescending { it.price.toBigDecimal() }.take(count)
    val maxSize = (sell + buy).maxOfOrNull { it.quantity.toBigDecimal() } ?: BigDecimal.ZERO
    return VisibleDepth(sell, buy, maxSize)
}

@Composable
private fun DepthLevels(levels: List<DepthLevel>, maxSize: BigDecimal, selling: Boolean) {
    val ink = moveColor(if (selling) "-1" else "1")
    val title = stringResource(if (selling) R.string.feature_depth_asks else R.string.feature_depth_bids)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, Modifier.testTag(if (selling) "depth_asks" else "depth_bids").padding(horizontal = 8.dp),
            color = ink, style = MaterialTheme.typography.labelLarge)
        if (levels.isEmpty()) Text(stringResource(R.string.market_depth_empty), style = MaterialTheme.typography.bodySmall)
        levels.forEach { level ->
            key(level.price) {
                val relative = if (maxSize.signum() > 0) level.quantity.toBigDecimal()
                    .divide(maxSize, MathContext.DECIMAL32).toFloat().coerceIn(0f, 1f) else 0f
                val width by animateFloatAsState(relative, label = "depth")
                Row(Modifier.fillMaxWidth().drawBehind {
                    val bar = size.width * width
                    drawRect(ink.copy(alpha = .19f), Offset(size.width - bar, 0f), Size(bar, size.height))
                }.semantics(mergeDescendants = true) {}.padding(horizontal = 8.dp, vertical = 2.dp)) {
                    Text(decimalText(level.price, 2), Modifier.weight(1f), color = ink,
                        style = MaterialTheme.typography.bodyMedium.clarityNumbers(), fontWeight = FontWeight.Medium)
                    Text(decimalText(level.quantity), Modifier.weight(1f), textAlign = TextAlign.End,
                        style = MaterialTheme.typography.bodyMedium.clarityNumbers())
                }
            }
        }
    }
}
