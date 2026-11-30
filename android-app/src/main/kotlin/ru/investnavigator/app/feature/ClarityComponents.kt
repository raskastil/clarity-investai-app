package ru.investnavigator.app.feature

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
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
    val screen = 18.dp
    val section = 20.dp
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
        if (stackClarityActions(maxWidth)) {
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
