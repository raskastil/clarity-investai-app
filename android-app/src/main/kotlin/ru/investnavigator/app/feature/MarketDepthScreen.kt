package ru.investnavigator.app.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ru.investnavigator.app.R

@Composable
internal fun MarketDepthScreen(id: String, state: FeatureState, model: FeatureViewModel, back: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val owner = state.profile?.id
    val refresh = { model.marketDepth(id, force = true) }
    LaunchedEffect(lifecycle, id, owner) {
        if (owner != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { refresh() }
    }

    val result = state.marketDepth[id] ?: ResultState()
    val symbol = result.value?.snapshot?.symbol ?: state.instruments[id]?.value?.instrument?.symbol ?: id.substringAfterLast(':')
    FeatureColumn(R.string.feature_market_depth, "market_depth_screen", back) {
        Text(symbol, style = MaterialTheme.typography.titleLarge)
        OutlinedButton(onClick = refresh, enabled = !result.loading, modifier = Modifier.testTag("depth_refresh")) {
            Text(stringResource(R.string.feature_depth_refresh))
        }
        if (result.loading) LoadingMark()
        ErrorLine(result.error)
        if (result.error != null && result.value?.snapshot != null) {
            Text(stringResource(R.string.feature_depth_refresh_failed), style = MaterialTheme.typography.bodySmall)
        }
        result.value?.let { depth ->
            val snapshot = depth.snapshot
            if (snapshot != null) DepthBook(snapshot) else DepthUnavailable(depth.unavailableReason)
        }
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
    Text(stringResource(label), Modifier.testTag("depth_unavailable"))
}

@Composable
private fun DepthBook(book: DepthSnapshot) {
    val demo = book.source == DepthSource.DEMO_SYNTHETIC
    if (demo) {
        Text(stringResource(R.string.feature_depth_demo), style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.testTag("depth_demo"))
    }
    val sourceName = stringResource(if (demo) R.string.clarity_screen_demo_data_source else R.string.feature_depth_kraken)
    val sourceKind = if (demo) SourceKind.SYNTHETIC else SourceKind.EXCHANGE
    val freshness = if (demo) FreshnessStatus.SNAPSHOT else book.freshness
    SourceLine(DataSource(sourceKind, sourceName, book.observedAt, freshness),
        modifier = Modifier.testTag("depth_observed"), showSeconds = true)

    QuoteMetric(Modifier.testTag("depth_spread"), stringResource(R.string.feature_depth_spread),
        moneyText(Money(book.spread, book.quoteAsset)))
    HorizontalDivider()
    DepthLevels(R.string.feature_depth_asks, book, book.asks, "depth_asks")
    HorizontalDivider()
    DepthLevels(R.string.feature_depth_bids, book, book.bids, "depth_bids")
}

@Composable
private fun DepthLevels(title: Int, book: DepthSnapshot, levels: List<DepthLevel>, tag: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), Modifier.testTag(tag), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.feature_depth_price, book.quoteAsset), Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium)
            Text(stringResource(R.string.feature_depth_quantity, book.baseAsset), Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium)
        }
        levels.forEach { level ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(decimalText(level.price), Modifier.weight(1f), fontWeight = FontWeight.Medium)
                Text(decimalText(level.quantity), Modifier.weight(1f))
            }
        }
    }
}
