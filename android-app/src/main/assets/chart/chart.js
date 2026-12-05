"use strict";

const container = document.getElementById("chart");
const chart = LightweightCharts.createChart(container, {
    autoSize: true,
    localization: { locale: "ru-RU" },
    layout: { attributionLogo: false, fontSize: 11 },
    crosshair: { mode: LightweightCharts.CrosshairMode.Magnet },
    timeScale: { lockVisibleTimeRangeOnResize: true },
    handleScroll: { vertTouchDrag: false, horzTouchDrag: true },
    handleScale: { pinch: true, axisPressedMouseMove: true },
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
let style;
let rendering = false;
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

let lastGestureIndex = -1;
chart.subscribeCrosshairMove(({ time, sourceEvent }) => {
    // Programmatic crosshair updates also invoke this callback.
    if (!sourceEvent || rendering) return;
    const index = timeIndexes.get(timeKey(time));
    if (index === undefined || index === lastGestureIndex) return;
    lastGestureIndex = index;
    window.ChartSelection?.select(revision, index);
});

function viewport() {
    const range = chart.timeScale().getVisibleLogicalRange();
    if (!range || points.length === 0) return null;
    const index = Math.min(points.length - 1, Math.max(0, Math.round((range.from + range.to) / 2)));
    return { anchor: String(points[index].time), from: range.from - index, to: range.to - index };
}

function publishViewport() {
    if (rendering) return;
    const position = viewport();
    if (position) window.ChartSelection?.viewport(revision, position.anchor, position.from, position.to);
}

chart.timeScale().subscribeVisibleLogicalRangeChange(publishViewport);

function restoreViewport(position, advance) {
    if (!position) {
        chart.timeScale().fitContent();
        return;
    }
    const anchor = typeof points[0]?.time === "number" ? Number(position.anchor) : position.anchor;
    const index = points.findIndex(({ time }) => time >= anchor);
    const offset = (index === -1 ? points.length - 1 : index) + advance;
    chart.timeScale().setVisibleLogicalRange({ from: position.from + offset, to: position.to + offset });
}

window.selectBar = (index) => {
    const point = points[index];
    const range = chart.timeScale().getVisibleLogicalRange();
    if (point && range && index >= range.from && index <= range.to) {
        chart.setCrosshairPosition(point.close, point.time, priceSeries);
    } else {
        chart.clearCrosshairPosition();
    }
};

function applyStyle(options) {
    const { dark, background, accent, intraday, candles, volume, average, axisFontSize, priceDecimals } = options;
    const textColor = dark ? "#dce3e7" : "#28343a";
    const gridColor = dark ? "#2b3439" : "#e1e6e8";
    const up = dark ? "#57c89c" : "#16835c";
    const down = dark ? "#ff9a91" : "#b93439";
    document.body.style.backgroundColor = background;
    document.body.style.color = textColor;
    document.body.style.fontSize = `${axisFontSize + 1}px`;
    const priceFormatter = new Intl.NumberFormat("ru-RU", {
        minimumFractionDigits: 2, maximumFractionDigits: priceDecimals,
    }).format;
    const priceFormat = { type: "price", precision: priceDecimals, minMove: 10 ** -priceDecimals };
    chart.applyOptions({
        layout: { background: { type: "solid", color: background }, textColor, fontSize: axisFontSize },
        localization: {
            dateFormat: "d MMM yy",
            priceFormatter,
            timeFormatter: (time) => {
                if (intraday) return moscowDateTime.format(time * 1000) + " МСК";
                return moscowDay.format(new Date(timeKey(time)));
            },
        },
        grid: { vertLines: { color: gridColor, visible: candles }, horzLines: { color: gridColor } },
        timeScale: {
            timeVisible: intraday,
            borderColor: gridColor,
            ticksVisible: true,
            tickMarkFormatter: (time, mark) => {
                if (!intraday) return null;
                const date = time * 1000;
                return mark < LightweightCharts.TickMarkType.Time ? moscowDay.format(date) : moscowTime.format(date);
            },
        },
        rightPriceScale: { borderColor: gridColor, entireTextOnly: true, scaleMargins: { top: 0.12, bottom: volume ? 0.26 : 0.12 } },
    });
    container.setAttribute("aria-label", candles ? "Свечной график цены" : "Линейный график цен закрытия");
    candleSeries.applyOptions({ visible: candles, upColor: up, downColor: down, wickUpColor: up, wickDownColor: down, priceFormat });
    lineSeries.applyOptions({ visible: !candles, color: accent, priceFormat });
    volumeSeries.applyOptions({ visible: volume });
    averageSeries.applyOptions({ visible: average, color: dark ? "#ffcc80" : "#915000", priceFormat });
    priceSeries = candles ? candleSeries : lineSeries;
}

function equalBar(left, right) {
    return left.time === right.time && left.open === right.open && left.high === right.high &&
        left.low === right.low && left.close === right.close && left.volume === right.volume;
}

function firstChange(bars) {
    if (points.length === 0 || bars.length < points.length ||
        bars[points.length - 1].time !== points[points.length - 1].time) return -1;
    for (let index = 0; index < points.length - 1; index++) {
        if (!equalBar(points[index], bars[index])) return -1;
    }
    return equalBar(points[points.length - 1], bars[points.length - 1]) ? points.length : points.length - 1;
}

function linePoint({ time, close }) {
    return { time, value: close };
}

function volumePoint({ time, volume, open, close }) {
    return volume == null ? { time } : {
        time, value: volume, color: close >= open ? "#26957299" : "#d2595799",
    };
}

function averagePoint(bar, index, bars) {
    if (index < 19) return { time: bar.time };
    const sum = bars.slice(index - 19, index + 1).reduce((total, { close }) => total + close, 0);
    return { time: bar.time, value: sum / 20 };
}

function updateSeries(bars, initialViewport) {
    const start = firstChange(bars);
    const previousViewport = viewport() || initialViewport;
    let advance = 0;
    if (start === -1) {
        const range = chart.timeScale().getVisibleLogicalRange();
        if (points.length && range && range.to >= points.length - 1.5) {
            const last = points.at(-1).time;
            advance = bars.filter(({ time }) => time > last).length;
        }
        // Lightweight Charts converts string dates to business-day objects in place.
        candleSeries.setData(bars.map((bar) => ({ ...bar })));
        lineSeries.setData(bars.map(linePoint));
        volumeSeries.setData(bars.map(volumePoint));
        averageSeries.setData(bars.map(averagePoint));
    } else {
        for (let index = start; index < bars.length; index++) {
            const bar = bars[index];
            candleSeries.update({ ...bar });
            lineSeries.update(linePoint(bar));
            volumeSeries.update(volumePoint(bar));
            averageSeries.update(averagePoint(bar, index, bars));
        }
    }
    points = bars;
    timeIndexes = new Map(bars.map(({ time }, index) => [timeKey(time), index]));
    if (start === -1) restoreViewport(previousViewport, advance);
}

window.renderChart = (bars, options, nextRevision, selected, initialViewport) => {
    rendering = true;
    try {
        const nextStyle = JSON.stringify(options);
        if (nextStyle !== style) {
            applyStyle(options);
            style = nextStyle;
        }
        if (nextRevision !== revision) {
            updateSeries(bars, initialViewport);
            revision = nextRevision;
            lastGestureIndex = -1;
        }
        window.selectBar(selected);
    } finally {
        rendering = false;
    }
    publishViewport();
};
