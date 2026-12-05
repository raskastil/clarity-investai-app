package ru.investnavigator.app.chart

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.gson.Gson
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs

private const val chartPage = "file:///android_asset/chart/index.html"
private const val attributionUrl = "https://www.tradingview.com/"
private val chartJson = Gson()

internal data class Candle(
    val timestamp: OffsetDateTime,
    val open: String,
    val high: String,
    val low: String,
    val close: String,
    val volume: String?,
    val complete: Boolean?,
    val sessionDate: LocalDate?,
)

internal data class ChartViewport(val anchor: String, val from: Double, val to: Double)

@Composable
internal fun CandleChart(
    candles: List<Candle>,
    intraday: Boolean,
    modifier: Modifier = Modifier,
    dark: Boolean = isSystemInDarkTheme(),
    background: Color,
    accent: Color,
    useCandles: Boolean,
    showVolume: Boolean,
    showAverage: Boolean,
    selected: Int,
    viewport: ChartViewport?,
    description: String,
    onViewport: (ChartViewport) -> Unit,
    onSelect: (Int) -> Unit,
) {
    val axisFontSize = with(LocalDensity.current) { 11.sp.toPx() / density }
    val priceDecimals = remember(candles) {
        candles.maxOfOrNull { candle ->
            listOf(candle.open, candle.high, candle.low, candle.close).maxOf { it.toBigDecimal().stripTrailingZeros().scale() }
        }?.coerceIn(2, 8) ?: 2
    }
    val payload = remember(candles, intraday) {
        chartJson.toJson(candles.map { candle ->
            val day = candle.sessionDate ?: candle.timestamp.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate()
            ChartPoint(
                time = if (intraday) candle.timestamp.toEpochSecond() else day.toString(),
                open = candle.open.toDouble(),
                high = candle.high.toDouble(),
                low = candle.low.toDouble(),
                close = candle.close.toDouble(),
                volume = candle.volume?.toDouble(),
            )
        })
    }
    val options = remember(dark, background, accent, intraday, useCandles, showVolume, showAverage, axisFontSize, priceDecimals) {
        chartJson.toJson(ChartOptions(dark, background.hex(), accent.hex(), intraday, useCandles, showVolume, showAverage,
            axisFontSize, priceDecimals))
    }
    AndroidView(
        factory = { LocalCandleView(it, viewport) },
        modifier = modifier,
        onReset = null,
        onRelease = {
            it.removeJavascriptInterface("ChartSelection")
            it.destroy()
        },
        update = {
            it.contentDescription = description
            it.onSelect = onSelect
            it.onViewport = onViewport
            it.render(payload, options, selected)
        },
    )
}

private fun Color.hex() = String.format(Locale.ROOT, "#%06x", toArgb() and 0xffffff)

private data class ChartPoint(
    val time: Any,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double?,
)

private data class ChartOptions(
    val dark: Boolean,
    val background: String,
    val accent: String,
    val intraday: Boolean,
    val candles: Boolean,
    val volume: Boolean,
    val average: Boolean,
    val axisFontSize: Float,
    val priceDecimals: Int,
)

private class LocalCandleView(context: Context, viewport: ChartViewport?) : WebView(context) {
    private var initialViewport = chartJson.toJson(viewport)
    private var pageReady = false
    private var payload: String? = null
    private var options: String? = null
    private var revision = 0
    private var selected = -1
    var onSelect: (Int) -> Unit = {}
    var onViewport: (ChartViewport) -> Unit = {}

    init {
        settings.javaScriptEnabled = true
        settings.useWideViewPort = true
        settings.textZoom = 100 // Canvas and attribution use the Compose-scaled font size.
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        addJavascriptInterface(SelectionBridge(), "ChartSelection")
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (url == chartPage) {
                    pageReady = true
                    renderData()
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame && request.hasGesture() && request.url.toString() == attributionUrl) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    } catch (_: ActivityNotFoundException) {
                        // The notice remains visible when no external browser is installed.
                    }
                }
                return request.url.toString() != chartPage
            }
        }
        loadUrl(chartPage)
    }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var chartGesture = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                chartGesture = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> chartGesture = true
            MotionEvent.ACTION_MOVE -> if (!chartGesture) {
                val dx = abs(event.x - startX)
                val dy = abs(event.y - startY)
                val holdingCrosshair = event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()
                chartGesture = (dx > touchSlop && dx > dy) || holdingCrosshair
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> chartGesture = false
        }
        parent?.requestDisallowInterceptTouchEvent(chartGesture)
        return super.onTouchEvent(event)
    }

    fun render(nextPayload: String, nextOptions: String, nextSelection: Int) {
        val dataChanged = payload != nextPayload
        val renderChanged = dataChanged || options != nextOptions
        val selectionChanged = selected != nextSelection
        if (dataChanged) revision++
        payload = nextPayload
        options = nextOptions
        selected = nextSelection
        if (!pageReady) return
        if (renderChanged) renderData()
        else if (selectionChanged) evaluateJavascript("window.selectBar($selected)", null)
    }

    private fun renderData() {
        val data = payload ?: return
        val style = options ?: return
        evaluateJavascript("window.renderChart($data, $style, $revision, $selected, $initialViewport)", null)
        initialViewport = "null"
    }

    private inner class SelectionBridge {
        @JavascriptInterface
        fun select(dataRevision: Int, index: Int) {
            post { if (dataRevision == revision) onSelect(index) }
        }

        @JavascriptInterface
        fun viewport(dataRevision: Int, anchor: String, from: Double, to: Double) {
            if (!from.isFinite() || !to.isFinite() || from >= to) return
            post { if (dataRevision == revision) onViewport(ChartViewport(anchor, from, to)) }
        }
    }
}
