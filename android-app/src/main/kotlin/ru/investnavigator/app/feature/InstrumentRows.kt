package ru.investnavigator.app.feature

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ru.investnavigator.app.R

@Composable
internal fun InstrumentMark(instrument: Instrument) {
    val ticker = instrument.symbol.substringBefore('/')
    val accent = when (ticker) {
        "SBER" -> Color(0xff298660)
        "VTBR" -> Color(0xff367dbe)
        "BTC" -> Color(0xffa76719)
        "ETH" -> Color(0xff6a69be)
        else -> MaterialTheme.colorScheme.primary
    }
    Box(Modifier.size(36.dp).background(accent.copy(alpha = .14f), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center) {
        when {
            instrument.id == "DEMO:FICTIONAL:BLB" ->
                Image(painterResource(R.drawable.bilby_fund), null, Modifier.fillMaxSize())
            ticker == "BTC" -> Text("₿", color = moveMarkInk(accent), style = MaterialTheme.typography.titleLarge)
            else -> {
                val ink = moveMarkInk(accent)
                Canvas(Modifier.size(22.dp)) {
                    fun pt(x: Float, y: Float) = Offset(size.width * x, size.height * y)
                    fun line(x: Float, y: Float, endX: Float, endY: Float) {
                        drawLine(ink, pt(x, y), pt(endX, endY), 2.dp.toPx(), StrokeCap.Round)
                    }
                    when {
                        ticker == "SBER" -> {
                            drawArc(ink, -24f, 290f, false, pt(.08f, .08f),
                                androidx.compose.ui.geometry.Size(size.width * .84f, size.height * .84f),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                            line(.29f, .47f, .46f, .61f)
                            line(.46f, .61f, .88f, .24f)
                        }
                        instrument.kind == InstrumentKind.CRYPTO -> {
                            val diamond = Path().apply {
                                moveTo(size.width / 2, 0f)
                                lineTo(size.width * .84f, size.height * .54f)
                                lineTo(size.width / 2, size.height * .70f)
                                lineTo(size.width * .16f, size.height * .54f)
                                close()
                            }
                            drawPath(diamond, ink)
                            line(.22f, .69f, .5f, .94f)
                            line(.5f, .94f, .78f, .69f)
                        }
                        instrument.kind == InstrumentKind.FUND -> {
                            line(.15f, .74f, .42f, .27f)
                            line(.42f, .27f, .7f, .74f)
                            line(.52f, .46f, .84f, .46f)
                        }
                        else -> {
                            line(.32f, .22f, .92f, .22f)
                            line(.22f, .5f, .82f, .5f)
                            line(.12f, .78f, .72f, .78f)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun moveMarkInk(base: Color) =
    if (LocalClarityDark.current) androidx.compose.ui.graphics.lerp(base, Color.White, .46f) else base

@Composable
internal fun PriceMove(amount: String, label: String, modifier: Modifier = Modifier) {
    val sign = amount.toBigDecimal().signum()
    val color = moveColor(amount)
    val direction = stringResource(when (sign) {
        1 -> R.string.market_move_up
        -1 -> R.string.market_move_down
        else -> R.string.market_move_flat
    })
    Row(modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (sign == 0) Text("→", Modifier.semantics { contentDescription = direction }, color = color)
        else Icon(painterResource(if (sign > 0) R.drawable.ic_clarity_price_up else R.drawable.ic_clarity_price_down),
            direction, Modifier.size(16.dp), tint = color)
        Text(label.replace('-', '−'), color = color,
            style = MaterialTheme.typography.labelLarge.clarityNumbers(), fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun InstrumentRow(item: Instrument, tag: String, open: () -> Unit, metrics: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).testTag(tag)
        .heightIn(min = 60.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        InstrumentMark(item)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (LocalDensity.current.fontScale > 1.2f) {
                Text(item.symbol, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(item.name, style = MaterialTheme.typography.bodyMedium)
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(item.symbol, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(item.name, Modifier.weight(1f), textAlign = TextAlign.End,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            metrics()
        }
    }
}
