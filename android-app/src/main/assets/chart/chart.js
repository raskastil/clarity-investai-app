"use strict";

const container = document.getElementById("chart");
const chart = LightweightCharts.createChart(container, {
    autoSize: true,
    localization: { locale: "ru-RU" },
    layout: { attributionLogo: false },
});
const series = chart.addSeries(LightweightCharts.CandlestickSeries, {
    upColor: "#2bad89",
    downColor: "#e26d64",
    borderVisible: false,
    wickUpColor: "#2bad89",
    wickDownColor: "#e26d64",
});

window.renderCandles = (candles, dark) => {
    const background = dark ? "#121b26" : "#f1f6fb";
    const textColor = dark ? "#dce6f4" : "#24354a";
    const gridColor = dark ? "#293647" : "#dce6f0";
    document.body.style.backgroundColor = background;
    document.body.style.color = textColor;
    chart.applyOptions({
        layout: { background: { type: "solid", color: background }, textColor },
        grid: { vertLines: { color: gridColor }, horzLines: { color: gridColor } },
    });
    series.setData(candles);
    chart.timeScale().fitContent();
};
