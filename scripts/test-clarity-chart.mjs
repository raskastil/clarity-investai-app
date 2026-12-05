import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { runInNewContext } from "node:vm";

const source = readFileSync(new URL("../android-app/src/main/assets/chart/chart.js", import.meta.url), "utf8");
const options = {
    dark: false, background: "#ffffff", accent: "#557766", intraday: false,
    candles: true, volume: true, average: true, axisFontSize: 15, priceDecimals: 2,
};

function chartFixture() {
    let range = { from: 8, to: 18 };
    const calls = { sets: 0, fits: 0, updates: [[], [], [], []], bridges: [] };
    const timeScale = {
        getVisibleLogicalRange: () => range,
        setVisibleLogicalRange: (next) => { range = next; },
        subscribeVisibleLogicalRangeChange() {},
        fitContent: () => { calls.fits++; },
    };
    let seriesIndex = 0;
    function normalizeTime(bar) {
        if (typeof bar.time !== "string") return;
        const [year, month, day] = bar.time.split("-").map(Number);
        bar.time = { year, month, day };
    }
    const chart = {
        addSeries() {
            const index = seriesIndex++;
            return {
                applyOptions() {},
                priceScale: () => ({ applyOptions() {} }),
                setData: (bars) => { calls.sets++; bars.forEach(normalizeTime); },
                update: (bar) => { normalizeTime(bar); calls.updates[index].push(bar); },
            };
        },
        applyOptions(next) { calls.style = next; },
        subscribeCrosshairMove(handler) { this.move = handler; },
        subscribeClick(handler) { this.click = handler; },
        timeScale: () => timeScale,
        clearCrosshairPosition() {},
        setCrosshairPosition(value, time) { calls.crosshair = { value, time }; },
    };
    const window = { ChartSelection: {
        viewport: (...position) => calls.bridges.push(position),
        select: (...selection) => { calls.selection = selection; },
    } };
    runInNewContext(source, {
        window,
        document: { getElementById: () => ({ setAttribute() {} }), body: { style: {} } },
        LightweightCharts: { createChart: () => chart, CrosshairMode: { Magnet: 1 } },
    });
    return { window, chart, calls, timeScale };
}

const bar = (day, close) => ({ time: `2026-10-${String(day).padStart(2, "0")}`,
    open: 250, high: 280, low: 240, close, volume: 1000 });

test("last-bar correction and append update every series while keeping the pan and zoom", () => {
    const { window, chart, calls, timeScale } = chartFixture();
    const bars = Array.from({ length: 20 }, (_, index) => bar(index + 1, 260));
    window.renderChart(bars, options, 1, 19, null);
    assert.deepEqual(calls.bridges.at(-1), [1, "2026-10-14", -5, 5]);
    chart.click({ time: { year: 2026, month: 10, day: 14 } });
    assert.deepEqual(calls.selection, [1, 13]);

    chart.move({ time: bars[11].time, sourceEvent: { type: "touchmove" } });
    assert.deepEqual(calls.selection, [1, 11]);
    chart.move({ time: bars[15].time });
    assert.deepEqual(calls.selection, [1, 11]);

    const revised = [...bars.slice(0, -1), { ...bar(20, 267.25), volume: 1400 }];
    window.renderChart(revised, options, 2, 13, null);
    window.renderChart([...revised, bar(21, 275.50)], options, 3, 13, null);
    window.renderChart([...revised, bar(21, 275.50)], { ...options, candles: false }, 3, 13, null);

    assert.equal(calls.sets, 4);
    assert.equal(calls.fits, 1);
    assert.deepEqual(timeScale.getVisibleLogicalRange(), { from: 8, to: 18 });
    assert.deepEqual(calls.crosshair, { value: 260, time: bars[13].time });
    assert.deepEqual(calls.updates.map((series) => series.length), [2, 2, 2, 2]);
    assert.equal(calls.updates[0][0].close, 267.25);
    assert.equal(calls.updates[1][1].value, 275.50);
    assert.equal(calls.updates[2][0].value, 1400);
    assert.equal(calls.updates[3][1].value, (18 * 260 + 267.25 + 275.50) / 20);
    assert.equal(calls.style.localization.priceFormatter(260), "260,00");
    assert.equal(calls.style.layout.fontSize, 15);
});

test("route handoff and trimmed history restore a date-anchored logical range", () => {
    const { window, calls } = chartFixture();
    const bars = Array.from({ length: 20 }, (_, index) => bar(index + 1, 260));
    const stored = { anchor: bars[8].time, from: -4, to: 4 };
    window.renderChart(bars, options, 1, 8, stored);
    assert.deepEqual(calls.bridges.at(-1), [1, stored.anchor, -4, 4]);
    window.renderChart([...bars.slice(2), bar(21, 275.50)], options, 2, 6, null);
    assert.deepEqual(calls.bridges.at(-1), [2, stored.anchor, -4, 4]);
    assert.equal(calls.fits, 0);
    assert.equal(calls.sets, 8);
});

test("a rolling history window keeps the latest bar visible when already at the right edge", () => {
    const { window, calls, timeScale } = chartFixture();
    const bars = Array.from({ length: 20 }, (_, index) => bar(index + 1, 260));
    window.renderChart(bars, options, 1, -1, { anchor: bars[15].time, from: -4, to: 4 });
    window.renderChart([...bars.slice(2), bar(21, 275.50)], options, 2, -1, null);
    assert.deepEqual(calls.bridges.at(-1), [2, bars[16].time, -4, 4]);
    assert.equal(timeScale.getVisibleLogicalRange().to, 18);
    assert.equal(calls.fits, 0);
});
