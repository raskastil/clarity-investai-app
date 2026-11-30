"use strict";

const container = document.getElementById("chart");
const chart = LightweightCharts.createChart(container, {
    autoSize: true,
    localization: { locale: "ru-RU" },
    layout: { attributionLogo: false, fontSize: 11 },
    crosshair: { mode: LightweightCharts.CrosshairMode.Magnet },
});
const candleSeries = chart.addSeries(LightweightCharts.CandlestickSeries, {
    borderVisible: false,
    visible: false,
});
const lineSeries = chart.addSeries(LightweightCharts.LineSeries, {
    lineWidth: 2,
    visible: false,
});
const volumeSeries = chart.addSeries(LightweightCharts.HistogramSeries, {
    priceScaleId: "volume",
    priceFormat: { type: "volume" },
    lastValueVisible: false,
    priceLineVisible: false,
    visible: false,
});
volumeSeries.priceScale().applyOptions({ scaleMargins: { top: 0.8, bottom: 0 } });
const averageSeries = chart.addSeries(LightweightCharts.LineSeries, {
    lineWidth: 1,
    priceLineVisible: false,
    lastValueVisible: false,
    crosshairMarkerVisible: false,
    visible: false,
});

const moscowTime = new Intl.DateTimeFormat("ru-RU", {
    timeZone: "Europe/Moscow",
    hour: "2-digit",
    minute: "2-digit",
});
const moscowDateTime = new Intl.DateTimeFormat("ru-RU", {
    timeZone: "Europe/Moscow",
    day: "numeric",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
});
const moscowDay = new Intl.DateTimeFormat("ru-RU", {
    timeZone: "Europe/Moscow",
    day: "numeric",
    month: "short",
});
let revision;
let points = [];
let timeIndexes = new Map();
let priceSeries = lineSeries;

function timeKey(time) {
    if (!time || typeof time !== "object") return time;
    const month = String(time.month).padStart(2, "0");
    const day = String(time.day).padStart(2, "0");
    return `${time.year}-${month}-${day}`;
}

chart.subscribeClick(({ time }) => {
    const index = timeIndexes.get(timeKey(time));
    if (index === undefined) return;
    window.selectBar(index);
    window.ChartSelection?.select(revision, index);
});

window.selectBar = (index) => {
    const point = points[index];
    if (point) chart.setCrosshairPosition(point.close, point.time, priceSeries);
};

window.renderChart = (bars, options, nextRevision, selected) => {
    const { dark, accent, intraday, candles, volume, average } = options;
    const background = dark ? "#121619" : "#f8f9fa";
    const textColor = dark ? "#dce3e7" : "#28343a";
    const gridColor = dark ? "#2b3439" : "#e1e6e8";
    const up = dark ? "#57c89c" : "#16835c";
    const down = dark ? "#ff9a91" : "#b93439";
    document.body.style.backgroundColor = background;
    document.body.style.color = textColor;
    chart.applyOptions({
        layout: { background: { type: "solid", color: background }, textColor },
        localization: {
            dateFormat: "d MMM yy",
            timeFormatter: (time) => {
                if (intraday) return moscowDateTime.format(time * 1000) + " МСК";
                return moscowDay.format(new Date(timeKey(time)));
            },
        },
        grid: { vertLines: { color: gridColor }, horzLines: { color: gridColor } },
        timeScale: {
            timeVisible: intraday,
            tickMarkFormatter: (time, mark) => {
                if (!intraday) return null;
                const date = time * 1000;
                return mark < LightweightCharts.TickMarkType.Time ? moscowDay.format(date) : moscowTime.format(date);
            },
        },
        rightPriceScale: { scaleMargins: { top: 0.12, bottom: volume ? 0.26 : 0.12 } },
    });
    container.setAttribute("aria-label", candles ? "Свечной график цены" : "Линейный график цен закрытия");
    candleSeries.applyOptions({ visible: candles, upColor: up, downColor: down, wickUpColor: up, wickDownColor: down });
    lineSeries.applyOptions({ visible: !candles, color: accent });
    volumeSeries.applyOptions({ visible: volume });
    averageSeries.applyOptions({ visible: average, color: dark ? "#ffcc80" : "#915000" });
    candleSeries.setData(candles ? bars : []);
    lineSeries.setData(candles ? [] : bars.map(({ time, close }) => ({ time, value: close })));
    volumeSeries.setData(volume ? bars.map(({ time, volume: amount, close, open }) => (
        amount == null ? { time } : { time, value: amount, color: close >= open ? up : down }
    )) : []);

    let sum = 0;
    averageSeries.setData(average ? bars.map(({ time, close }, index) => {
        sum += close;
        if (index >= 20) sum -= bars[index - 20].close;
        return index >= 19 ? { time, value: sum / 20 } : { time };
    }) : []);

    if (nextRevision !== revision) {
        points = bars;
        timeIndexes = new Map(bars.map(({ time }, index) => [timeKey(time), index]));
        revision = nextRevision;
        chart.timeScale().fitContent();
    }
    priceSeries = candles ? candleSeries : lineSeries;
    window.selectBar(selected);
};
