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
For native testing, start the backend with demo seed data on an isolated port.
Write `0` to a temporary phase file. Run
`python3 scripts/test-clarity-chart-feed.py --upstream-port PORT --listen-port 0 --phase-file PATH`
and build the debug APK with `-PdemoApiUrl=http://10.0.2.2:FIXTURE_PORT/`, using
the port printed by the fixture. Open SBER → «Полный график» → «3М». Keep the chart
open and write `1`, then `2`, waiting for each refresh. The displayed last close
should change from `260,00` to `267,25` on the same date and to `275,50` on a
new bar. Pan away from the newest bar to verify that the append keeps the panned
range. Confirm the date and close with the crosshair or the chart readout.

Upstream implementation and licensing information:
https://tradingview.github.io/lightweight-charts/docs/5.0
