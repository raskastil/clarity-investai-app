"use strict";

const DEMO = {
  iso: "2026-10-30T15:40:00Z",
  stamp: "30 окт. 2026 · 18:40 МСК",
  fx: { RUB: 1, USD: 100, EUR: 110 },
  previousClose: 254.65,
  positions: [
    { id: "sber", ticker: "SBER", name: "Сбербанк", venue: "MOEX (Мосбиржа)", group: "stocks", quantity: 120, price: 260, basis: 28800, currency: "RUB" },
    { id: "vtbr", ticker: "VTBR", name: "ВТБ", venue: "MOEX (Мосбиржа)", group: "stocks", quantity: 1000, price: 122.30, basis: 107200, currency: "RUB" },
    { id: "fund", ticker: "BLB", name: "Билби", venue: "Вымышленный учебный фонд", group: "funds", quantity: 4000, price: 16.25, basis: 60000, currency: "RUB" },
    { id: "btc", ticker: "BTC/USD", name: "Биткоин", venue: "Учебная криптоплощадка", group: "crypto", quantity: 0.004, price: 60000, basis: 22000, currency: "USD" },
    { id: "eth", ticker: "ETH/USD", name: "Эфир", venue: "Учебная криптоплощадка", group: "crypto", quantity: 0.02, price: 3000, basis: 6000, currency: "USD" },
  ],
  sber: {
    bars: [
      [0, 246.1, 248.2, 244.7, 247.8, 5100000], [1, 247.4, 249.2, 245.6, 246.2, 4200000],
      [2, 246.5, 248.5, 244.5, 245.4, 4800000], [5, 245.7, 250.5, 245.1, 249.7, 6400000],
      [6, 249.1, 252.0, 248.2, 251.3, 5200000], [7, 251.6, 252.2, 248.5, 249.2, 4500000],
      [8, 249.6, 250.0, 246.6, 247.6, 6100000], [9, 247.9, 251.4, 247.2, 250.6, 4400000],
      [12, 250.7, 255.0, 250.3, 253.9, 5600000], [13, 254.1, 255.6, 251.4, 252.5, 5300000],
      [14, 252.7, 254.9, 251.9, 254.4, 4700000], [15, 254.1, 255.7, 252.9, 253.8, 4200000],
      [16, 253.6, 258.0, 253.2, 257.3, 6200000], [19, 257.1, 259.2, 255.2, 256.1, 4900000],
      [20, 256.2, 257.3, 252.8, 254.1, 4300000], [21, 254.3, 256.7, 253.7, 255.9, 5400000],
      [22, 255.6, 258.7, 255.2, 258.1, 6800000], [23, 258.4, 260.5, 257.1, 259.5, 6600000],
      [26, 259.1, 261.0, 257.3, 258.4, 5200000], [27, 258.1, 259.0, 254.9, 256.5, 4800000],
      [28, 256.6, 257.6, 253.5, 254.8, 5000000], [29, 255.0, 256.4, 253.7, 254.65, 5900000],
      [30, 255.2, 261.4, 254.3, 260.0, 8400000],
    ],
    earlier: {
      "3m": [231, 235.6, 232.3, 241.2, 244.3, 240.9, 243.7, 246.2, 241.3, 244.5, 243.7, 245.8],
      "1y": [223, 218.9, 225.6, 221.5, 228.6, 233.4, 228.2, 236.6, 232, 237.8, 234.4, 243.7],
    },
    periods: { "1m": "1М", "3m": "3М", "1y": "1Г" },
  },
};

const number = (value, digits = 0) => new Intl.NumberFormat("ru-RU", {
  minimumFractionDigits: digits, maximumFractionDigits: digits,
}).format(value);
const currencySymbol = { RUB: "₽", USD: "$", EUR: "€" };
const money = (value, currency = "RUB", digits = 0) => `${number(value, digits)} ${currencySymbol[currency]}`;
const signed = (value, formatted) => `${value > 0 ? "+" : value < 0 ? "−" : ""}${formatted(Math.abs(value))}`;
const percent = (value) => signed(value, (v) => `${number(v, 2)} %`);
const roundMoney = (value) => Math.round((value + Number.EPSILON) * 100) / 100;
const positionValue = (position) => roundMoney(position.quantity * position.price * DEMO.fx[position.currency]);

function tradeResult(position, draft) {
  const { side, price, quantity, fee } = draft;
  const gross = roundMoney(price * quantity);
  const total = roundMoney(side === "sell" ? gross - fee : gross + fee);
  const soldBasis = side === "sell" ? roundMoney(position.basis * quantity / position.quantity) : 0;
  return {
    total,
    realized: side === "sell" ? roundMoney(total - soldBasis) : null,
    position: {
      ...position,
      quantity: position.quantity + (side === "sell" ? -quantity : quantity),
      basis: roundMoney(position.basis + (side === "sell" ? -soldBasis : total)),
    },
  };
}

function barsFor(period) {
  if (period === "1m") return DEMO.sber.bars;
  const earlier = DEMO.sber.earlier[period];
  return [...earlier.map((close, index) => {
    const open = (earlier[index - 1] ?? close) + 0.3;
    const day = period === "3m" ? -61 + index * 5 : -335 + index * 28;
    return [day, open, Math.max(open, close) + 1.6, Math.min(open, close) - 1.3, close, 4400000 + index % 5 * 580000];
  }), ...DEMO.sber.bars];
}

function barLabel(day, includeYear = false) {
  const date = new Date(Date.parse(DEMO.iso) + (day - 30) * 86400000);
  return new Intl.DateTimeFormat("ru-RU", {
    day: "numeric", month: "short", year: includeYear ? "2-digit" : undefined, timeZone: "UTC",
  }).format(date).replace(/ г\.$/, "");
}
