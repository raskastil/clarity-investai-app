# TradingView Lightweight Charts

Version 5.0.9. `vendor/lightweight-charts-5.0.9.js` is the unmodified
`dist/lightweight-charts.standalone.production.js` from the official npm tarball.
The upstream Apache-2.0 license and NOTICE are in `vendor/`.

The local page receives normalized candles and chart options through `window.renderChart`.
Daily bars use ISO session dates and intraday bars use Unix seconds. Line, candle,
volume and moving-average series update their last bar and append new bars in place.
Changed history replaces the series and restores the visible range by its time anchor.
The same anchor carries across instrument detail and full-chart screens.

The active Android route requests the authenticated quote and history immediately
on resume, then waits 15 seconds after each completed request cycle. Provider
caching stays on the backend. MOEX daily history has a 15-minute provider cache
and the normal demo feed shows a fixed educational snapshot. The WebView blocks
network loads. The attribution link opens in the browser on an explicit tap.

Run `node scripts/test-clarity-chart.mjs` for the chart bridge regression tests.

Upstream implementation and licensing information:
https://tradingview.github.io/lightweight-charts/docs/5.0
