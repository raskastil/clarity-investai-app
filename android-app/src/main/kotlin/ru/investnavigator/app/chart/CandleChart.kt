package ru.investnavigator.app.chart

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.google.gson.Gson
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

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

@Composable
internal fun CandleChart(
    candles: List<Candle>,
    modifier: Modifier = Modifier,
    dark: Boolean = isSystemInDarkTheme(),
    useCandles: Boolean = true
) {
    val payload = remember(candles) {
        val points = candles.map { candle ->
            ChartPoint(
                (candle.sessionDate ?: candle.timestamp.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate()).toString(),
                candle.open.toDouble(),
                candle.high.toDouble(),
                candle.low.toDouble(),
                candle.close.toDouble()
            )
        }
        chartJson.toJson(points)
    }
    AndroidView(
        factory = ::LocalCandleView,
        modifier = modifier,
        onReset = null,
        onRelease = { it.destroy() },
        update = { it.render(payload, dark, useCandles) }
    )
}

private data class ChartPoint(val time: String, val open: Double, val high: Double, val low: Double, val close: Double)

private class LocalCandleView(context: Context) : WebView(context) {
    private var pageReady = false
    private var script: String? = null

    init {
        settings.javaScriptEnabled = true
        settings.useWideViewPort = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (url == chartPage) {
                    pageReady = true
                    script?.let { evaluateJavascript(it, null) }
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

    fun render(payload: String, dark: Boolean, useCandles: Boolean) {
        contentDescription = if (useCandles) "График дневных свечей" else "Линейный график цен закрытия"
        val next = "window.renderCandles($payload, $dark, $useCandles)"
        if (next == script) return
        script = next
        if (pageReady) evaluateJavascript(next, null)
    }
}
