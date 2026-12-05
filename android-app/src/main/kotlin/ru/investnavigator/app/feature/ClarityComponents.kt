package ru.investnavigator.app.feature

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.getValue
import ru.investnavigator.app.R
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal object ClaritySpacing {
    val screen = 16.dp
    val section = 24.dp
    val item = 12.dp
    val touch = 48.dp
}

internal fun TextStyle.clarityNumbers(): TextStyle = copy(fontFeatureSettings = "tnum")

@Composable
internal fun ClarityActions(
    @StringRes primary: Int,
    primaryTag: String,
    onPrimary: () -> Unit,
    @StringRes secondary: Int,
    secondaryTag: String,
    onSecondary: () -> Unit,
    enabled: Boolean = true,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val primaryButton: @Composable (Modifier) -> Unit = { modifier ->
            Button(
                onClick = onPrimary, enabled = enabled, shape = MaterialTheme.shapes.small,
                modifier = modifier.heightIn(min = ClaritySpacing.touch).testTag(primaryTag),
            ) {
                Text(stringResource(primary), textAlign = TextAlign.Center)
            }
        }
        val secondaryButton: @Composable (Modifier) -> Unit = { modifier ->
            OutlinedButton(
                onClick = onSecondary, enabled = enabled, shape = MaterialTheme.shapes.small,
                modifier = modifier.heightIn(min = ClaritySpacing.touch).testTag(secondaryTag),
            ) {
                Text(stringResource(secondary), textAlign = TextAlign.Center)
            }
        }
        if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.15f) {
            Column(verticalArrangement = Arrangement.spacedBy(ClaritySpacing.item)) {
                primaryButton(Modifier.fillMaxWidth())
                secondaryButton(Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(ClaritySpacing.item)) {
                primaryButton(Modifier.weight(1f))
                secondaryButton(Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun stackClarityActions(width: Dp): Boolean = width < 330.dp || LocalDensity.current.fontScale > 1.15f

@Composable
internal fun AccentPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = Color(0xff182940),
        contentColor = Color.White, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), content = content,
        )
    }
}

internal fun heroChange(amount: String): Color = when (amount.toBigDecimalOrNull()?.signum()) {
    1 -> Color(0xffacf0d3)
    -1 -> Color(0xffffb6c4)
    else -> Color.White
}

@Composable
internal fun ClarityBack(onClick: () -> Unit, enabled: Boolean = true) {
    IconButton(onClick, enabled = enabled, modifier = Modifier.size(48.dp).testTag("navigate_back")) {
        Icon(painterResource(R.drawable.ic_clarity_back), stringResource(R.string.feature_back))
    }
}

/** Draw the selection once, beneath the real touch targets. */
@Composable
internal fun SlidingSelection(
    selected: Int, count: Int, columns: Int = count,
    content: @Composable RowScope.(Int) -> Unit,
) {
    val rows = (count + columns - 1) / columns
    val x by animateFloatAsState((selected % columns).toFloat(), tween(ClarityMotion.control), label = "column")
    val y by animateFloatAsState((selected / columns).toFloat(), tween(ClarityMotion.control), label = "row")
    val fill = MaterialTheme.colorScheme.primaryContainer
    Box(Modifier.fillMaxWidth().selectableGroup()) {
        Canvas(Modifier.matchParentSize()) {
            val width = size.width / columns
            val height = size.height / rows
            val inset = 2.dp.toPx()
            val col = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Ltr) x else columns - 1 - x
            drawRoundRect(fill, Offset(col * width + inset, y * height + inset),
                Size(width - 2 * inset, height - 2 * inset), CornerRadius(10.dp.toPx()))
        }
        Column {
            repeat(rows) { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    for (i in row * columns until minOf((row + 1) * columns, count)) content(i)
                }
            }
        }
    }
}
