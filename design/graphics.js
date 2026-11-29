"use strict";

// Stroke paths use a 24-unit drawing area and inherit the surrounding text color.
const GLYPHS = {
  brand: "M3 17l5-7 4 4 7-9M15 5h4v4M3 21h18",
  wallet: "M3 6a2 2 0 0 1 2-2h13v4M3 6v12a2 2 0 0 0 2 2h15a1 1 0 0 0 1-1V9a1 1 0 0 0-1-1H5a2 2 0 0 1-2-2M21 12h-5a2 2 0 0 0 0 4h5",
  search: "M16.7 16.7L21 21M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 0 1 15 0Z",
  spark: "M12 2c0 6-4 10-10 10 6 0 10 4 10 10 0-6 4-10 10-10-6 0-10-4-10-10Z",
  user: "M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2M16 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0Z",
  back: "M19 12H5m7-7-7 7 7 7", forward: "M5 12h14m-7-7 7 7-7 7",
  external: "M6 18 18 6M8 6h10v10", chevron: "m9 18 6-6-6-6", down: "m6 9 6 6 6-6",
  clock: "M12 7v5l3 2m6-2a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z",
  history: "M3 12a9 9 0 1 1 3 6.7M3 7v5h5m4-5v5l3 2",
  info: "M12 11v5m0-8v.1M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z",
  sber: "M20 9a8.5 8.5 0 1 1-4.6-4.8M7.5 12l4 2.9 8.7-8",
  layers: "m2 9 10-5 10 5-10 5-10-5Zm0 4 10 5 10-5M2 17l10 5 10-5",
  trend: "m3 17 6-6 4 4 7-8m-6 0h6v6",
  send: "m5 12 7-7 7 7M12 5v14", check: "m5 12 5 5L20 7",
  close: "m6 6 12 12M18 6 6 18", plus: "M12 5v14M5 12h14",
  minus: "M5 12h14", sliders: "M4 7h16M4 17h16m-11-7V4m6 16v-6",
  eye: "M2 12s3.7-6 10-6 10 6 10 6-3.7 6-10 6-10-6-10-6Zm13 0a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z",
  eyeOff: "m3 3 18 18M10 6.2a12 12 0 0 1 2-.2c6.3 0 10 6 10 6a16 16 0 0 1-3.4 3.6M15.2 17.5a11 11 0 0 1-3.2.5c-6.3 0-10-6-10-6a17 17 0 0 1 3.8-3.8",
  moon: "M20 15.5A8.8 8.8 0 0 1 8.5 4a9 9 0 1 0 11.5 11.5Z",
  mail: "M3 6h18v12H3zM3 7l9 6 9-6",
  warn: "M12 8v5m0 3v.1M12 3l10 18H2L12 3Z",
  chart: "M3 3v18h18M7 16l4-5 4 3 5-8",
  candles: "M6 3v4m-2 0h4v8H4zM6 15v4m6-8V5m-2 6h4v7h-4zM12 18v3m6-14V2m-2 5h4v7h-4zM18 14v5",
  lock: "M5 11h14v10H5zM8 11V7a4 4 0 0 1 8 0v4",
};
const icon = (name, size = 22) => `<canvas class="icon" data-icon="${name}" width="${size * 2}" height="${size * 2}" style="--icon-size:${size}px" aria-hidden="true"></canvas>`;

function drawIcons() {
  document.querySelectorAll("canvas[data-icon]").forEach((canvas) => {
    const ctx = canvas.getContext("2d");
    ctx.clearRect(0, 0, canvas.width, canvas.height);
    ctx.setTransform(canvas.width / 24, 0, 0, canvas.height / 24, 0, 0);
    ctx.strokeStyle = getComputedStyle(canvas).color;
    ctx.lineWidth = 1.75;
    ctx.lineCap = ctx.lineJoin = "round";
    ctx.stroke(new Path2D(GLYPHS[canvas.dataset.icon]));
  });
}

function graphContext(canvas) {
  const { width, height } = canvas.getBoundingClientRect();
  const scale = window.devicePixelRatio || 1;
  canvas.width = Math.round(width * scale);
  canvas.height = Math.round(height * scale);
  const ctx = canvas.getContext("2d");
  ctx.scale(scale, scale);
  return { ctx, width, height };
}

function drawnLine(ctx, points, bottom, color, fill) {
  ctx.beginPath();
  points.forEach(([x, y], i) => i === 0 ? ctx.moveTo(x, y) : ctx.lineTo(x, y));
  if (fill) {
    ctx.lineTo(points.at(-1)[0], bottom);
    ctx.lineTo(points[0][0], bottom);
    const gradient = ctx.createLinearGradient(0, 0, 0, bottom);
    gradient.addColorStop(0, fill);
    gradient.addColorStop(1, "transparent");
    ctx.fillStyle = gradient;
    ctx.fill();
  }
  ctx.beginPath();
  points.forEach(([x, y], i) => i === 0 ? ctx.moveTo(x, y) : ctx.lineTo(x, y));
  ctx.strokeStyle = color;
  ctx.lineWidth = 2.25;
  ctx.lineJoin = ctx.lineCap = "round";
  ctx.stroke();
}

function drawHero(canvas) {
  const { ctx, width, height } = graphContext(canvas);
  const values = [6, 13, 9, 20, 18, 30, 25, 36, 33, 43, 38, 49, 43, 51, 57, 53, 67, 65, 75, 68, 83];
  const points = values.map((value, i) => [2 + (width - 7) * i / (values.length - 1), height - value / 95 * height]);
  ctx.strokeStyle = "#c2c6ff20";
  ctx.lineWidth = 1;
  [0.3, 0.61, 0.92].forEach((y) => {
    ctx.beginPath(); ctx.moveTo(0, height * y); ctx.lineTo(width, height * y); ctx.stroke();
  });
  drawnLine(ctx, points, height, "#b8bfff", "#919dff60");
  const [x, y] = points.at(-1);
  ctx.fillStyle = "#e2e5ff";
  ctx.beginPath(); ctx.arc(x, y, 3.1, 0, 2 * Math.PI); ctx.fill();
}

function drawMarket(canvas) {
  const { ctx, width, height } = graphContext(canvas);
  const pro = canvas.dataset.chart === "candles";
  const compact = canvas.dataset.compact === "true";
  const period = canvas.dataset.period;
  const bars = barsFor(period);
  const selected = Number(canvas.dataset.selected);
  const theme = getComputedStyle(canvas);
  const colors = Object.fromEntries(["line", "grid", "muted", "up", "down"].map((key) => [key, theme.getPropertyValue("--" + key).trim()]));
  if (!width || !height) return;
  const low = Math.floor(Math.min(...bars.map((bar) => bar[3])) / 4) * 4;
  const high = Math.ceil(Math.max(...bars.map((bar) => bar[2])) / 4) * 4;
  const bottom = height - (pro ? 54 : 26);
  const endX = width - 37;
  const top = 12;
  const yAt = (value) => top + (high - value) / (high - low) * (bottom - top);
  const step = (endX - 10) / bars.length;
  const xAt = (i) => 5 + step / 2 + step * i;
  ctx.font = "10px Roboto, system-ui, sans-serif";
  ctx.textBaseline = "middle";

  [high, high - (high - low) / 3, low + (high - low) / 3, low].forEach((price) => {
    const y = Math.round(yAt(price)) + 0.5;
    ctx.strokeStyle = colors.grid;
    ctx.lineWidth = 1;
    ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(endX, y); ctx.stroke();
    ctx.fillStyle = colors.muted;
    ctx.fillText(String(Math.round(price)), endX + 7, y);
  });

  const labelPoints = [0, Math.round((bars.length - 1) / 3), Math.round((bars.length - 1) * 2 / 3), bars.length - 1];
  labelPoints.forEach((i) => {
    const label = barLabel(bars[i][0], i === 0 && period === "1y");
    const x = xAt(i);
    const labelWidth = ctx.measureText(label).width;
    ctx.fillStyle = colors.muted;
    ctx.fillText(label, Math.max(0, Math.min(endX - labelWidth, x - labelWidth / 2)), height - 8);
  });

  if (pro) {
    const bodyWidth = Math.max(2, Math.min(step * 0.65, 10));
    const maxVolume = Math.max(...bars.map((bar) => bar[5]));
    bars.forEach(([, open, highPrice, lowPrice, close, volume], i) => {
      const x = xAt(i);
      const color = close >= open ? colors.up : colors.down;
      ctx.strokeStyle = ctx.fillStyle = color;
      ctx.lineWidth = 1;
      ctx.beginPath(); ctx.moveTo(x, yAt(highPrice)); ctx.lineTo(x, yAt(lowPrice)); ctx.stroke();
      ctx.fillRect(x - bodyWidth / 2, Math.min(yAt(open), yAt(close)), bodyWidth, Math.max(1.4, Math.abs(yAt(open) - yAt(close))));
      const volumeHeight = volume / maxVolume * 23;
      ctx.globalAlpha = 0.55;
      ctx.fillRect(x - bodyWidth / 2, height - 21 - volumeHeight, bodyWidth, volumeHeight);
      ctx.globalAlpha = 1;
    });
  } else {
    drawnLine(ctx, bars.map((bar, i) => [xAt(i), yAt(bar[4])]), bottom, colors.line, colors.line + (compact ? "00" : "38"));
  }

  const x = xAt(selected);
  const y = yAt(bars[selected][4]);
  ctx.setLineDash([3, 3]);
  ctx.strokeStyle = colors.line;
  ctx.lineWidth = 1;
  ctx.beginPath(); ctx.moveTo(x, top); ctx.lineTo(x, bottom); ctx.stroke();
  ctx.setLineDash([]);
  ctx.fillStyle = colors.line;
  ctx.beginPath(); ctx.arc(x, y, 3.5, 0, 2 * Math.PI); ctx.fill();
  if (!canvas.dataset.passive) canvas.chartBounds = { step, count: bars.length };
}

function drawGraphics() {
  drawIcons();
  document.querySelectorAll("canvas[data-chart]").forEach((canvas) => {
    if (canvas.dataset.chart === "hero") drawHero(canvas);
    else drawMarket(canvas);
  });
}
