# TradingView Lightweight Charts

Version 5.0.9. `vendor/lightweight-charts-5.0.9.js` is the unmodified
`dist/lightweight-charts.standalone.production.js` from the official npm tarball.
The upstream Apache-2.0 license and NOTICE are in `vendor/`.

Android uses `ru.investnavigator.app.chart.CandleChart(candles, modifier, dark, useCandles = true)`
with contract `Candle` models in ascending daily session order and a bounded height.
The local page exposes `window.renderCandles(candles, dark, useCandles = true)`, accepting candle objects
with ISO session dates (`time`) and numeric `open`, `high`, `low`, `close`.
Pass `useCandles = false` for a line of closing prices. The WebView blocks network loads. The attribution link opens outside the demo
only on an explicit tap.

Upstream implementation and licensing information:
https://tradingview.github.io/lightweight-charts/docs/5.0
