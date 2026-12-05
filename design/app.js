"use strict";

const root = document.querySelector("#app");
const live = document.querySelector("#announcement");
const STORE = "invest-navigator-prototype-v1";
const MIN_PASSWORD = 12;
const newState = () => ({
  kind: null, mode: "beginner", theme: "system", name: "", age: "", base: "RUB",
  markets: ["moex"], risk: null, positions: [], trades: [], chat: [],
});
const state = Object.assign(newState(), (() => {
  try { return JSON.parse(localStorage.getItem(STORE)); } catch { return {}; }
})());
const session = {
  route: null, params: new URLSearchParams(), side: "sell", period: "1m", bar: null,
  trade: null, review: null, receipt: null, search: "", filter: "all", chatDraft: "",
  pending: null, sequence: 0, account: {}, codeSent: false,
  questions: [], riskStep: 0, showPassword: false, returnFocus: null, nav: [],
};
const save = () => { try { localStorage.setItem(STORE, JSON.stringify(state)); } catch { /* Still usable this session. */ } };
const esc = (value = "") => String(value).replace(/[&<>"']/g, (char) => ({
  "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
}[char]));
const stamp = () => `<time datetime="${DEMO.iso}">${DEMO.stamp}</time>`;
const allocationTopic = () => "chat?topic=allocation" + (scenario() === "partial" ? "&coverage=partial" : "");
const one = (selector) => root.querySelector(selector);
const href = (route) => "#" + route;
const link = (route, label, cls = "", attrs = "") => `<a class="${cls}" href="${href(route)}" data-route="${route}" ${attrs}>${label}</a>`;
const button = (action, label, cls = "", attrs = "") => `<button type="button" class="${cls}" data-act="${action}" ${attrs}>${label}</button>`;
const iconButton = (action, glyph, label, cls = "") => button(action, icon(glyph), "icon-btn " + cls, `aria-label="${label}" title="${label}"`);
const iconLink = (route, glyph, label) => link(route, icon(glyph), "icon-btn", `aria-label="${label}" title="${label}"`);
const submit = (label, cls = "btn primary") => `<button class="${cls}" type="submit">${label}</button>`;
const eyebrow = (text) => `<p class="eyebrow">${text}</p>`;
const title = (heading, sub = "") => `<header class="screen-title"><h1 tabindex="-1">${heading}</h1>${sub ? `<p>${sub}</p>` : ""}</header>`;
const metric = (label, value, cls = "") => `<div class="metric ${cls}"><span>${label}</span><strong>${value}</strong></div>`;
const changeClass = (value) => value < 0 ? "loss" : value > 0 ? "gain" : "";
const groupNames = { stocks: "Акции", funds: "Фонды", crypto: "Криптовалюты" };
const sberPrompt = "Что изменилось у SBER за последнюю завершённую торговую сессию?";
const modeNames = { beginner: "Lite", pro: "Pro" };
const baseLabels = { RUB: "₽ · Рубль", USD: "$ · Доллар", EUR: "€ · Евро" };
const marketChoices = { moex: ["Московская биржа", "Обзор · котировки · учебные сделки"], foreign: ["Зарубежные рынки", "Обзор · котировки и сделки недоступны"], crypto: ["Криптовалюты", "Обзор · учебные котировки"] };
const alerts = {
  stale: ["Снимок устарел", "Показаны последние сохранённые учебные данные."],
  delayed: ["Данные с задержкой", "Показан последний учебный снимок. Для сделки укажите цену вручную."],
  offline: ["Нет подключения", "Показан сохранённый учебный снимок. Попробуйте обновить."],
  loading: ["Загружаем данные", "Учебный снимок ещё не получен."],
  partial: ["Нет курса для части активов", "BTC/USD скрыт в сумме и распределении. Показаны только оценённые позиции."],
  missing: ["Нет данных за этот период", "Выберите другой интервал, чтобы увидеть график."],
};
const riskProfiles = [
  ["Консервативный", "Для вас важнее сохранить капитал и иметь доступ к деньгам. Начните с изучения ликвидности и риска потерь.", "Сохранение капитала"],
  ["Умеренный", "Вы допускаете колебания ради роста, если они укладываются в ваш горизонт. Изучите распределение активов.", "Баланс риска и роста"],
  ["Агрессивный", "Вы допускаете сильные колебания и готовы держать активы дольше. Проверьте концентрацию и ликвидность.", "Долгосрочный рост"],
];
const quiz = [
  ["Как давно вы инвестируете?", "Например, покупаете акции, облигации или фонды.", ["Нет опыта", "До года", "Больше года"]],
  ["Как вы отнесётесь к падению на 20%?", "Представьте, что это временная просадка всего портфеля.", ["Сокращу риск", "Подожду и оценю ситуацию", "Готов к таким колебаниям"]],
  ["На какой срок вы инвестируете?", "Подумайте, когда могут понадобиться эти деньги.", ["До года", "От года до трёх лет", "Больше трёх лет"]],
  ["Какая часть денег может понадобиться скоро?", "Учитывайте траты ближайшего года.", ["Почти вся сумма", "Часть суммы", "Вряд ли понадобятся"]],
];
const scenario = () => session.params.get("state") || "";
const displayedMode = () => session.params.get("mode") === "pro" ? "pro" : session.params.get("mode") === "beginner" ? "beginner" : state.mode;
const displayedTheme = () => session.params.get("theme") || state.theme;
const isDemo = () => state.kind === "demo";
const displayKind = () => state.kind || "demo";

function startDemo(fresh = false) {
  if (fresh || !isDemo()) {
    state.kind = "demo";
    state.positions = DEMO.positions.map((position) => ({ ...position }));
    state.trades = [];
    state.chat = [];
    state.base = "RUB";
    cancelReply();
    Object.assign(session, { trade: null, review: null, receipt: null, chatDraft: "" });
  }
  save();
}

function cancelReply() {
  clearTimeout(session.pending?.timer);
  session.pending = null;
}

function go(target, replace = false) {
  const url = href(target);
  if (url === location.hash) return;
  const previous = history.state?.nav || [];
  const here = location.hash.slice(1) || "welcome";
  const focused = document.activeElement;
  const controls = [...root.querySelectorAll("[data-route],[data-act]")];
  const focus = controls.indexOf(focused);
  session.returnFocus = null;
  const nav = replace ? previous : [...previous, { route: here, top: one("main")?.scrollTop || 0, focus }];
  history[replace ? "replaceState" : "pushState"]({ nav }, "", url);
  session.nav = nav;
  updateRoute("nav");
}

const backTo = {
  portfolio: "welcome", allocation: "portfolio", market: "portfolio", chat: "portfolio", profile: "portfolio",
  sber: "market", trade: "sber", review: "trade", success: "sber", history: "portfolio",
  login: "welcome", register: "welcome", confirm: "register", reset: "login",
  "reset-sent": "reset", "new-password": "reset-sent", preferences: "confirm",
  risk: "preferences", "risk-result": "risk", "chat-history": "chat", "profile-name": "profile",
  "reset-demo": "profile", unavailable: "market", compare: "showcase", showcase: "welcome",
};

function back() {
  if (history.state?.nav?.length) {
    const last = history.state.nav.at(-1);
    if (last.route !== "review" || session.route !== "success") return history.back();
  }
  go(backTo[session.route] || "welcome", true);
}

function appBar(label, { back: previous = false, action = "", brand = false, demo = true } = {}) {
  return `<header class="app-bar">${previous ? iconButton("back", "back", "Назад") : ""}
    ${brand ? `<span class="brand-mark"><img src="assets/clarity_app_mark.svg" width="34" height="34" alt=""></span>` : ""}<span class="bar-title">${label}</span>
    <span class="bar-spacer"></span>${demo ? `<span class="demo-badge"><i></i>${displayKind() === "demo" ? "Демо-счёт" : "Учебный"}</span>` : ""}${action}</header>`;
}

const tabInfo = [
  ["portfolio", "wallet", "Портфель"], ["market", "search", "Рынок"],
  ["chat", "spark", "ИИ-чат"], ["profile", "user", "Профиль"],
];
function navigation(active) {
  return `<nav class="bottom-nav" aria-label="Основная навигация">${tabInfo.map(([route, glyph, text]) =>
    link(route, `<span class="nav-mark">${icon(glyph, 21)}</span><span>${text}</span>`,
      route === active ? "nav-item selected" : "nav-item", route === active ? 'aria-current="page"' : "")
  ).join("")}</nav>`;
}
function screen(body, settings = {}) {
  return {
    body, top: settings.top || "", bottom: settings.bottom || (settings.tab ? navigation(settings.tab) : ""),
    layout: settings.layout || "",
  };
}

function timestamp() {
  return `<div class="stamp">${icon("clock", 14)}${stamp()}</div>`;
}

function switcher(label, name, values, selected, action = name, cls = "") {
  return `<div class="segmented ${cls}" role="group" aria-label="${label}">${Object.entries(values).map(([value, text]) =>
    button(action + ":" + value, (value === selected ? icon("check", 16) : "") + text, "segment", `aria-pressed="${value === selected}"`)
  ).join("")}</div>`;
}

function note(heading, copy, glyph = "info", action = "") {
  return `<aside class="notice">${icon(glyph, 20)}<div><strong>${heading}</strong><p>${copy}</p>${action}</div></aside>`;
}
function scenarioNotice(key = scenario()) {
  if (!alerts[key]) return "";
  return note(...alerts[key], key === "loading" ? "clock" : "warn",
    key === "missing" || key === "partial" ? "" : button("recover", "Обновить", "text-btn"));
}
function emptyPanel(glyph, heading, copy, cta = "") {
  return `<section class="empty-panel surface"><span class="empty-icon">${icon(glyph, 28)}</span><h2>${heading}</h2><p>${copy}</p>${cta}</section>`;
}
function asset(position) {
  const content = { sber: icon("sber", 24), lkoh: "Л", vtbr: "ВТБ", fund: '<img src="assets/bilby_fund.svg" width="32" height="32" alt="">', btc: "₿", eth: "Ξ" };
  return `<span class="asset ${position.id}" aria-hidden="true">${content[position.id]}</span>`;
}
function quoteChange() {
  return percent((DEMO.positions[0].price / DEMO.previousClose - 1) * 100);
}

function welcome() {
  const mode = displayedMode();
  return screen(`<section class="welcome-art" aria-label="Учебный пример графика">
      <div class="welcome-mark"><img src="assets/clarity_app_mark.svg" width="56" height="56" alt=""></div><span class="art-label"><i></i> ДЕМО</span>
      <canvas data-chart="hero" aria-hidden="true"></canvas>
    </section>
    ${title("Clarity", "Соберите учебный портфель, сравнивайте активы и разбирайте движения рынка.")}
    ${switcher("Режим интерфейса", "mode", modeNames, mode)}
    <div class="welcome-preview surface">${icon(mode === "pro" ? "candles" : "chart", 26)}
      <div><strong>${mode === "pro" ? "Свечи и объёмы" : "Цены и простые объяснения"}</strong>
      <p>${mode === "pro" ? "OHLC, объём и выбор торгового дня." : "Линейный график и пояснения к цифрам."}</p></div></div>
    <div class="stack actions">
      ${link(state.kind ? "portfolio" : "register", "Продолжить " + icon("forward", 20), "btn primary spread")}
      ${button("demo", "Открыть демо-портфель", "btn tonal")}
      <div class="two">${link("login", "Войти", "btn outline")}${link("register", "Регистрация", "btn outline")}</div>
    </div>${link("showcase", "Все экраны и состояния " + icon("external", 17), "text-btn showcase-entry")}`,
  { layout: "welcome-layout" });
}

function portfolioNumbers(positions) {
  const totals = { stocks: 0, funds: 0, crypto: 0 };
  let basis = 0;
  positions.forEach((position) => {
    totals[position.group] += positionValue(position);
    basis += position.basis;
  });
  const total = Object.values(totals).reduce((sum, value) => sum + value, 0);
  const largest = Object.keys(totals).sort((a, b) => totals[b] - totals[a])[0];
  return { total, basis, totals, largest };
}
function hero(numbers, compact = false) {
  const { total, basis } = numbers;
  const pnl = total - basis;
  return `<section class="${compact ? "compact-hero surface" : "portfolio-hero"}" aria-label="Оценка портфеля">
    <div class="hero-number"><p>Стоимость открытых позиций</p><strong>${money(total / DEMO.fx[state.base], state.base, state.base === "RUB" ? 0 : 2)}</strong>
    <div class="hero-pnl ${changeClass(pnl)}"><span>${signed(pnl / DEMO.fx[state.base], (v) => money(v, state.base, state.base === "RUB" ? 0 : 2))}</span>
    <span aria-hidden="true"> · </span> <span>${basis ? percent(pnl / basis * 100) : "—"}</span></div></div>
    <div class="hero-foot">${icon("info", 15)} Нереализованный результат</div>
  </section>`;
}

function allocation(numbers, { compact = false, preview = false } = {}) {
  const { total, totals } = numbers;
  const shares = Object.fromEntries(Object.entries(totals).map(([key, value]) => [key, total ? value / total * 100 : 0]));
  const content = `<div class="section-head"><h2>Распределение</h2>
      ${preview ? '<span class="small-label">По стоимости</span>' : `<span class="allocation-link">Подробнее ${icon("chevron", 16)}</span>`}</div>
    <div class="class-layout">
      <div class="donut" aria-hidden="true" style="--stocks:${shares.stocks}%;--fund-end:${shares.stocks + shares.funds}%">
        ${compact ? "" : `<div><strong>${Object.values(totals).filter(Boolean).length}</strong><span>класса</span></div>`}
      </div>
      <ul class="legend">${Object.entries(shares).map(([key, value]) => `<li><i class="swatch ${key}"></i><span>${groupNames[key]}</span><strong>${number(value)} %</strong></li>`).join("")}</ul>
    </div>`;
  const cls = "surface allocation" + (compact ? " allocation-compact" : "");
  return preview ? `<section class="${cls}">${content}</section>` :
    link("allocation" + (scenario() === "partial" ? "?state=partial" : ""), content, cls);
}

function allocationDetail() {
  const positions = (state.kind ? state.positions : DEMO.positions).filter((position) =>
    position.quantity > 0 && (scenario() !== "partial" || position.currency === "RUB"));
  const numbers = portfolioNumbers(positions);
  const digits = state.base === "RUB" ? 0 : 2;
  return screen(`${title("Распределение", "Основной · по стоимости открытых позиций")}
    ${scenarioNotice()}
    ${numbers.total ? `<section class="surface rows">${Object.entries(numbers.totals).map(([key, value]) =>
      `<div class="list-row"><i class="swatch ${key}" aria-hidden="true"></i><span class="row-copy">
      <strong>${groupNames[key]}</strong><span>${money(value / DEMO.fx[state.base], state.base, digits)}</span></span>
      <span class="row-end"><strong>${number(value / numbers.total * 100, 2)} %</strong></span></div>`).join("")}</section>
      ${link(allocationTopic(), "Обсудить концентрацию " + icon("external", 18), "btn primary spread full")}` :
      emptyPanel("layers", "Распределять пока нечего", "Добавьте учебную позицию и вернитесь к разбивке.", link("market", "Найти инструмент", "btn tonal"))}`,
    { top: appBar("Портфель", { back: true }) });
}

function positionLine(position) {
  const amount = positionValue(position);
  const pnl = amount - position.basis;
  return link(position.id === "sber" ? "sber" : "unavailable?asset=" + position.id,
    `${asset(position)}<span class="row-copy"><strong>${position.name}</strong><span>${position.ticker} · ${number(position.quantity, position.currency === "USD" ? 3 : 0)} шт.</span></span>
    <span class="row-end"><strong>${money(amount / DEMO.fx[state.base], state.base, state.base === "RUB" ? 0 : 2)}</strong>
    <span class="${changeClass(pnl)}">${signed(pnl / DEMO.fx[state.base], (v) => money(v, state.base, state.base === "RUB" ? 0 : 2))}</span></span>`, "list-row");
}

function portfolio() {
  const key = scenario();
  const picked = state.kind ? state.positions : DEMO.positions;
  const positions = picked.filter((position) => position.quantity > 0 && (key !== "partial" || position.currency === "RUB"));
  const numbers = portfolioNumbers(positions);
  const share = numbers.total ? totalsShare(numbers) : 0;
  const header = `<div class="heading-split">${title("Основной портфель")}
    ${link("history", icon("history", 18) + "Сделки", "btn outline deals")}</div>${timestamp()}`;
  return screen(`${header}
    ${scenarioNotice()}
    ${key === "loading" ? '<div class="skeleton" role="status" aria-label="Загрузка портфеля"></div>' :
       positions.length === 0 ? emptyPanel("wallet", "Пока нет позиций", "Найдите инструмент и добавьте первую учебную сделку.", link("market", "Найти инструмент " + icon("forward", 18), "btn primary")) :
       hero(numbers) + allocation(numbers) +
       link(allocationTopic(), `<span class="insight-icon">${icon("spark", 22)}</span><span class="row-copy"><strong>${groupNames[numbers.largest]} · ${share} % портфеля</strong><span>Обсудить концентрацию с помощником</span></span>${icon("external", 18)}`, "insight") +
       `<section><div class="section-head section-space"><h2>Позиции</h2><span class="small-label">${positions.length} ${positions.length === 1 ? "инструмент" : positions.length <= 4 ? "инструмента" : "инструментов"}</span></div>
         <div class="surface rows">${positions.map(positionLine).join("")}</div></section>`}
    `,
  { top: appBar("Clarity", { brand: true }), tab: "portfolio" });
}

function totalsShare(numbers) {
  return number(numbers.totals[numbers.largest] / numbers.total * 100);
}

const catalog = [
  ...DEMO.positions,
  { id: "sberp", ticker: "SBERP", name: "Сбербанк, привилегированные", venue: "MOEX (Мосбиржа)", group: "stocks" },
  { id: "spx", ticker: "S&P 500", name: "Индекс S&P 500", venue: "Зарубежный рынок", group: "indexes" },
];
function searchResults() {
  const query = session.search.trim().toLowerCase();
  const found = catalog.filter(({ ticker, name, group }) =>
    (session.filter === "all" || session.filter === group) &&
    (ticker.toLowerCase().includes(query) || name.toLowerCase().includes(query)));
  if (!found.length) return emptyPanel("search", "Инструменты не найдены", "Проверьте тикер, название или фильтр.", button("clear-search", "Сбросить поиск", "btn tonal"));
  const ambiguous = query && found.filter(({ id }) => id === "sber" || id === "sberp").length > 1;
  return `${ambiguous ? note("У Сбербанка два выпуска", "Сравните тикеры SBER и SBERP.", "info") : ""}
    <div class="section-head section-space"><h2>${query ? "Результаты" : "Инструменты"}</h2><span class="small-label">Найдено ${found.length}</span></div>
    <div class="surface rows">${found.map((position) => link(position.id === "sber" ? "sber" : "unavailable?asset=" + position.id,
    `${position.price ? asset(position) : `<span class="asset neutral">${icon("chart", 21)}</span>`}<span class="row-copy">
    <strong>${position.name}</strong><span>${position.ticker} · ${position.venue}</span></span>
    ${position.price ? `<span class="row-end"><strong>${money(position.price, position.currency, position.id === "fund" ? 2 : 0)}</strong></span>` : icon("chevron", 18)}`, "list-row")).join("")}</div>`;
}

function market() {
  return screen(`${title("Рынок", "Поиск по названию или тикеру")}
    <div class="search-box">${icon("search", 22)}<input type="search" id="market-query" value="${esc(session.search)}" placeholder="Например, SBER" aria-label="Название или тикер"></div>
    ${switcher("Класс инструмента", "filter", { all: "Все", stocks: "Акции", funds: "Фонды", crypto: "Крипто" }, session.filter, "filter", "filters")}
    ${scenarioNotice()}<div id="market-results">${scenario() === "loading" ? '<div class="skeleton" role="status" aria-label="Загрузка каталога"></div>' : searchResults()}</div>`,
  { top: appBar("Clarity", { brand: true }), tab: "market" });
}

function unavailable() {
  const position = catalog.find((item) => item.id === session.params.get("asset")) || catalog.at(-1);
  const hasQuote = position.price != null;
  return screen(`${title(esc(position.name), position.ticker + " · " + position.venue)}
    ${hasQuote ? `<div class="surface inset"><h2>${money(position.price, position.currency, position.id === "fund" ? 2 : 0)}</h2>${timestamp()}</div>` : ""}
    ${emptyPanel("chart", hasQuote ? "Доступен учебный снимок" : "Котировка недоступна", hasQuote ?
      "История цен и учебные сделки в прототипе доступны для SBER." :
      "Этот инструмент есть в каталоге. Для него пока нет учебных котировок и сделок.", link("market", "Вернуться к поиску", "btn tonal"))}`,
  { top: appBar("Инструмент", { back: true }) });
}

function ohlc([, open, high, low, close, volume]) {
  return `${metric("Откр.", number(open, 2))}${metric("Макс.", number(high, 2))}${metric("Мин.", number(low, 2))}${metric("Закр.", number(close, 2))}
    <div class="volume"><span>Объём</span> <strong>${number(volume / 1e6, 1)} млн шт.</strong></div>`;
}

function graph(period, pro, { compact = false, preview = false } = {}) {
  const bars = barsFor(period);
  const selected = preview ? bars.length - 1 : Math.min(session.bar ?? bars.length - 1, bars.length - 1);
  const [day, , , , close] = bars[selected];
  const dateLabel = barLabel(day);
  const first = bars[0][4];
  const periodChange = (bars.at(-1)[4] / first - 1) * 100;
  const rangeLow = Math.min(...bars.map((bar) => bar[3]));
  const rangeHigh = Math.max(...bars.map((bar) => bar[2]));
  const key = preview ? "" : scenario();
  const missing = key === "missing" && period === "1y";
  return `<section class="surface chart-card ${compact ? "chart-compact" : ""}" aria-label="График цены">
    <div class="section-head"><h2>${pro ? "Цена и объём" : "Динамика цены"}</h2>
      <span class="chart-style">${icon(pro ? "candles" : "chart", 17)}${pro ? "Свечи" : "Линия"}</span></div>
    ${preview ? "" : switcher("Период графика", "period", DEMO.sber.periods, period)}
    ${missing ? note(...alerts.missing, "info") : key === "loading" ? '<div class="skeleton chart-skeleton" role="status" aria-label="Загрузка графика"></div>' :
      `<div class="chart-frame ${pro ? "pro-chart" : ""}">
        <canvas data-chart="${pro ? "candles" : "line"}" data-period="${period}" data-selected="${selected}" data-compact="${compact}" ${preview ? 'data-passive="true"' : ""} aria-hidden="true"></canvas>
      </div>
      ${preview ? "" : `<div class="chart-selection">
        <label for="bar-selector">${dateLabel} · ${money(close, "RUB", 2)}</label>
        <input id="bar-selector" type="range" min="0" max="${bars.length - 1}" value="${selected}" aria-label="Торговый день на графике" aria-valuetext="${dateLabel}, ${money(close, "RUB", 2)}">
      </div>`}
      ${pro ? `<div class="ohlc">${ohlc(bars[selected])}</div>` : ""}
      <div class="chart-summary">${metric("За период", percent(periodChange), changeClass(periodChange))}
        ${metric("Диапазон", `${number(rangeLow, 2)}–${number(rangeHigh, 2)} ₽`)}</div>`}
    </section>`;
}

function quoteHeader(compact = false, preview = false) {
  const heading = preview ? "h2" : "h1";
  return `<div class="instrument ${compact ? "instrument-compact" : ""}">
    <div class="instrument-id">${asset(DEMO.positions[0])}<div><${heading} class="instrument-name" tabindex="-1">Сбербанк</${heading}><p>SBER · MOEX (Мосбиржа) · Акция</p></div></div>
    <div class="quote"><strong>${money(260, "RUB", 2)}</strong><div><span class="pill gain">${quoteChange()}</span><span>к предыдущему закрытию</span></div></div>
  </div>`;
}

function sber() {
  const mode = displayedMode();
  const footer = `<div class="bottom-actions two">${button("trade:buy", "Симуляция покупки", "btn tonal")}${button("trade:sell", "Симуляция продажи", "btn primary")}</div>`;
  return screen(`${quoteHeader()}${timestamp()}
    ${scenario() === "missing" ? "" : scenarioNotice()}
    ${switcher("Вид графика", "mode", modeNames, mode, "mode", "mode-switch")}
    ${graph(session.period, mode === "pro")}
    ${link("chat?topic=sber", `<span class="insight-icon">${icon("spark", 22)}</span><span class="row-copy"><strong>Спросить ИИ</strong><span>Разобрать график SBER</span></span>${icon("external", 18)}`, "insight")}
    <section class="surface inset quote-source"><h2>Данные и источник</h2><p>Предыдущее закрытие · ${money(DEMO.previousClose, "RUB", 2)}</p>
    <p>Учебная серия SBER · MOEX (Мосбиржа)</p>${timestamp()}</section>`,
    { top: appBar("Инструмент", { back: true }), bottom: footer });
}

function field(name, label, { value = "", type = "text", attrs = "", hint = "", tail = "" } = {}) {
  return `<div class="field"><label for="field-${name}">${label}</label><div class="input-wrap">
    <input id="field-${name}" name="${name}" type="${type}" value="${esc(value)}" ${attrs} aria-describedby="error-${name}${hint ? " hint-" + name : ""}">${tail}</div>
    ${hint ? `<p class="field-hint" id="hint-${name}">${hint}</p>` : ""}<p class="field-error" id="error-${name}" hidden></p></div>`;
}
function selectField(name, label, choices, selected) {
  return `<div class="field"><label for="field-${name}">${label}</label><select name="${name}" id="field-${name}">
    ${Object.entries(choices).map(([value, text]) => `<option value="${value}" ${selected === value ? "selected" : ""}>${text}</option>`).join("")}
  </select></div>`;
}
const asNumber = (value) => Number(String(value || "").replace(/[\s\u00A0]/g, "").replace(",", "."));
function editableTrade() {
  return session.trade || { quantity: "", price: scenario() ? "" : "260", fee: "0", manual: Boolean(scenario()) };
}

function trade() {
  const { quantity, price, fee, manual } = editableTrade();
  const side = session.side;
  const held = (state.positions.find(({ id }) => id === "sber") || (state.kind ? null : DEMO.positions[0]))?.quantity || 0;
  return screen(`${title(side === "sell" ? "Продажа SBER" : "Покупка SBER", "Учебная сделка")}
    <div class="trade-asset surface"><div class="list-row">${asset(DEMO.positions[0])}
      <span class="row-copy"><strong>Сбербанк</strong><span>SBER · MOEX (Мосбиржа)</span></span>
      <span class="row-end"><strong>${money(260, "RUB", 2)}</strong><span>Цена снимка</span></span></div></div>
    ${scenarioNotice()}
    <form class="trade-form stack" data-form="trade" novalidate>
      ${switcher("Сторона сделки", "side", { buy: "Покупка", sell: "Продажа" }, side, "side")}
      <div class="trade-date surface">${icon("clock", 18)}<div><span>Дата и время сделки</span><strong>${stamp()}</strong></div></div>
      ${field("quantity", "Количество, шт.", { value: quantity, attrs: 'inputmode="numeric" autocomplete="off" required placeholder="0"', hint: side === "sell" ? `Доступно ${number(held)} шт.` : "Целое количество акций" })}
      ${field("price", "Цена за акцию, ₽", { value: price, attrs: `inputmode="decimal" required autocomplete="off" ${manual ? "" : "readonly"}`,
        hint: manual ? "Введите свою цену сделки." : "Взята из учебного снимка",
        tail: button(manual ? "quoted-price" : "manual-price", manual ? "Из снимка" : "Вручную", "inline-btn",
          manual && scenario() ? "disabled" : "") })}
      ${field("fee", "Комиссия, ₽", { value: fee, attrs: 'inputmode="decimal" required autocomplete="off"' })}
      <div class="trade-total surface"><span>${side === "sell" ? "К получению" : "К списанию"}</span><strong id="computed-total">${tradeTotalLabel(quantity, price, fee)}</strong></div>
      ${submit("Проверить сделку " + icon("forward", 19), "btn primary spread")}
    </form>`, { top: appBar("Сделка", { back: true }) });
}

function tradeTotalLabel(quantity, price, fee) {
  if (asNumber(quantity) <= 0 || asNumber(price) <= 0 || fee === "" || asNumber(fee) < 0) return "—";
  const value = roundMoney(asNumber(quantity) * asNumber(price) + (session.side === "sell" ? -asNumber(fee) : asNumber(fee)));
  return Number.isFinite(value) && value >= 0 ? money(value, "RUB", 2) : "—";
}

function review() {
  if (!session.review) return screen(`${title("Проверка сделки")}${emptyPanel("history", "Сделка ещё не заполнена", "Введите количество и цену.", button("trade:sell", "Открыть форму", "btn primary"))}`, { top: appBar("Сделка", { back: true }) });
  const trade = session.review;
  return screen(`${title("Проверьте сделку", "После подтверждения изменятся учебные позиции.")}
    <section class="surface trade-review">
      <div class="list-row">${asset(DEMO.positions[0])}<span class="row-copy"><strong>${trade.side === "sell" ? "Продажа SBER" : "Покупка SBER"}</strong><span>${stamp()}</span></span></div>
      <dl><div><dt>Количество</dt><dd>${number(trade.quantity)} шт.</dd></div><div><dt>Цена</dt><dd>${money(trade.price, "RUB", 2)}</dd></div>
        <div><dt>Комиссия</dt><dd>${money(trade.fee, "RUB", 2)}</dd></div>
        <div><dt>${trade.side === "sell" ? "К получению" : "К списанию"}</dt><dd>${money(trade.total, "RUB", 2)}</dd></div>
        ${trade.realized === null ? "" : `<div><dt>Реализованный результат</dt><dd class="${changeClass(trade.realized)}">${signed(trade.realized, (v) => money(v, "RUB", 2))}</dd></div>`}
      </dl>
    </section>
    <div class="stack">${button("commit-trade", trade.side === "sell" ? "Записать продажу" : "Записать покупку", "btn primary")}${button("back", "Вернуться к редактированию", "btn outline")}</div>`,
    { top: appBar("Сделка", { back: true }) });
}

function success() {
  const trade = session.receipt || state.trades[0];
  if (!trade) return historyScreen();
  return screen(`<div class="success-mark">${icon("check", 31)}</div>
    ${title("Сделка записана", `Учебная ${trade.side === "sell" ? "продажа" : "покупка"} SBER · ${number(trade.quantity)} шт.`)}
    <section class="surface trade-review">
      <dl><div><dt>${trade.side === "sell" ? "Получено" : "Списано"}</dt><dd>${money(trade.total, "RUB", 2)}</dd></div>
      ${trade.realized === null ? "" : `<div><dt>Реализовано</dt><dd class="${changeClass(trade.realized)}">${signed(trade.realized, (v) => money(v, "RUB", 2))}</dd></div>`}
      <div><dt>Остаток SBER</dt><dd>${number(trade.remaining)} шт.</dd></div></dl>
    </section>
    <div class="stack">${link("portfolio", "К портфелю " + icon("forward", 20), "btn primary spread")}${link("history", "История сделок", "btn outline")}</div>`,
    { top: appBar("Учебная сделка") });
}

function historyScreen() {
  return screen(`${title("История сделок", "Учебные покупки и продажи")}
    ${state.trades.length ? `<div class="rows surface">${state.trades.map((trade) => `<article class="history-trade"><div class="list-row">
      ${asset(DEMO.positions[0])}<span class="row-copy"><strong>${trade.side === "sell" ? "Продажа" : "Покупка"} SBER</strong><span>${number(trade.quantity)} шт. × ${money(trade.price, "RUB", 2)}</span></span>
      <span class="row-end"><strong>${money(trade.total, "RUB", 2)}</strong>${trade.realized === null ? "" : `<span class="${changeClass(trade.realized)}">${signed(trade.realized, (v) => money(v, "RUB", 2))}</span>`}</span></div>
      <div class="history-time">${stamp()}<span>Комиссия · ${money(trade.fee, "RUB", 2)}</span></div></article>`).join("")}</div>`
    : emptyPanel("history", "Сделок пока нет", "Подтверждённые учебные сделки появятся здесь.", link("market", "Перейти к рынку", "btn tonal"))}`,
    { top: appBar("Портфель", { back: true }) });
}

const starters = {
  sber: "Что произошло с акциями Сбербанка сегодня? Объясни, что показывает график.", allocation: "Что значит доля акций?", basics: "Как читать график?",
};
function chatCard() {
  return `<aside class="evidence surface"><div class="evidence-head">${icon("info", 17)}<strong>Источник данных</strong></div>
    ${link("sber", `${asset(DEMO.positions[0])}<span class="row-copy"><strong>SBER · MOEX (Мосбиржа)</strong><span>Учебный снимок</span></span><span class="row-end"><strong>${money(260, "RUB", 2)}</strong><span class="gain">${quoteChange()}</span></span>${icon("chevron", 16)}`, "list-row")}
    <div class="evidence-time">${stamp()}</div></aside>`;
}

function answerContent(message) {
  if (message.topic === "sber") return `<h2>SBER прибавил 2,10 %</h2>
    <p>Цена выросла с <strong>254,65 ₽</strong> до <strong>260,00 ₽</strong> относительно предыдущего закрытия.</p>
    <p>По снимку видно движение цены. Подтверждённой причины роста в учебных данных нет.</p>`;
  if (message.topic === "allocation") {
    const data = message.numbers;
    if (!data) return `<h2>Распределение портфеля</h2><p>Добавьте учебную позицию, чтобы сравнить доли классов активов.</p>`;
    return `<h2>${data.title} · ${data.share} %</h2><p>Это крупнейший класс активов по стоимости${data.partial ? " среди позиций с доступным курсом" : ""}. Изменение цены инструментов этого класса сильнее влияет на общую оценку портфеля.</p><p>Проверьте долю отдельных позиций и свой горизонт инвестирования.</p>`;
  }
  if (message.topic === "basics") return `<h2>Как читать график SBER</h2><p>Линия показывает цены закрытия. В режиме Pro свечи добавляют открытие, максимум и минимум, столбцы показывают объём.</p>`;
  return `<h2>Что доступно в демо</h2><p>Помощник разбирает учебный снимок SBER и распределение портфеля. Выберите один из этих вопросов, чтобы увидеть ответ с данными.</p>`;
}

function chat() {
  const topic = session.params.get("topic");
  const suggested = [topic, ...Object.keys(starters)].filter((item, i, all) => starters[item] && all.indexOf(item) === i);
  const messages = state.chat.map((message) => `<article class="exchange" id="message-${message.id}">
    <div class="chat-user">${esc(message.text)}</div>
    <div class="assistant-name"><span class="insight-icon">${icon("spark", 15)}</span> Помощник Clarity</div>
    ${message.status === "offline" ?
      note("Помощник недоступен", "Вопрос сохранён. Попробуйте отправить его ещё раз.", "warn", button("retry-chat:" + message.id, "Повторить", "text-btn")) :
      message.status === "pending" ? '<div class="assistant-message" role="status">Готовим учебный ответ…</div>' :
      `<div class="assistant-message">${answerContent(message)}</div>${message.topic === "sber" || message.topic === "basics" ? chatCard() : ""}`}
  </article>`).join("");
  return screen(`${title("ИИ-чат", topic === "sber" ? "SBER · MOEX" : topic === "allocation" ? "Основной портфель" : state.chat.length ? "" : "Задайте вопрос о данных в учебном портфеле.")}
    ${messages || `<section class="surface chat-intro"><span class="intro-icon">${icon("spark", 27)}</span><h2>${topic === "sber" ? "Разбор SBER" : topic === "allocation" ? "Разбор портфеля" : "Что разберём?"}</h2>
      <p>В ответах есть цифры и ссылки на учебные источники.</p><div class="stack starters">${suggested.map((key) => button("ask:" + key, starters[key] + icon("forward", 17), "starter", session.pending ? "disabled" : "")).join("")}</div></section>`}
    ${messages && !session.pending ? `<div class="chat-secondary">${suggested.map((key) => button("ask:" + key, starters[key], "chip")).join("")}</div>` : ""}`,
    { top: appBar(topic ? "Помощник" : "Clarity", { back: Boolean(topic), brand: !topic, action: iconLink("chat-history", "history", "История чата") }),
      layout: "chat-layout",
      bottom: `<div class="chat-bottom"><form class="composer" data-form="chat"><label class="sr" for="chat-question">Сообщение помощнику</label><textarea rows="1" name="question" id="chat-question" placeholder="Спросите про рынок…"
      maxlength="300">${esc(session.chatDraft)}</textarea><button class="send" type="submit" aria-label="Отправить сообщение" ${session.pending ? "disabled" : ""}>${icon("send", 22)}</button></form><p class="chat-disclosure">ИИ может ошибаться. Проверяйте данные перед принятием решения.</p>${navigation("chat")}</div>` });
}

function chatHistory() {
  return screen(`${title("История чата")}${state.chat.length ?
    `<div class="surface rows">${state.chat.map((message) => link("chat?message=" + message.id,
      `<span class="insight-icon">${icon("spark", 20)}</span><span class="row-copy"><strong>${esc(message.text)}</strong><span>${stamp()}</span></span>${icon("chevron", 19)}`, "list-row")).join("")}</div>` :
    emptyPanel("history", "Вопросов пока нет", "Задайте первый вопрос помощнику.", link("chat", "Открыть чат", "btn tonal"))}`,
  { top: appBar("Помощник", { back: true }) });
}

function ask(text, topic, retryId = null) {
  if (!text.trim() || session.pending) return;
  const question = text.trim();
  const inferred = /sber|сбер/i.test(question) ? "sber" : /дол[яию]|портфел|концентрац/i.test(question) ? "allocation" :
    /график|свеч/i.test(question) ? "basics" : "";
  const entry = state.chat.find(({ id }) => id === retryId) || {
    id: (state.chat.at(-1)?.id || 0) + 1, text: question, topic: topic || inferred, timestamp: DEMO.iso,
  };
  if (entry.topic === "allocation") {
    const partial = session.params.get("coverage") === "partial";
    const positions = (state.kind ? state.positions : DEMO.positions).filter((position) => !partial || position.currency === "RUB");
    const numbers = portfolioNumbers(positions);
    entry.numbers = numbers.total ? { title: groupNames[numbers.largest], share: totalsShare(numbers), partial } : null;
  }
  if (!retryId) state.chat.push(entry);
  entry.status = "pending";
  session.chatDraft = "";
  const offline = scenario() === "model-offline" && !retryId;
  const seq = ++session.sequence;
  session.pending = { timer: setTimeout(() => {
    if (session.sequence !== seq) return;
    session.pending = null;
    entry.status = offline ? "offline" : "done";
    save();
    if (session.route === "chat") {
      render("update");
      revealMessage(entry.id);
      announce(offline ? "Помощник недоступен." : "Ответ помощника готов.");
    }
  }, 580) };
  save();
  render("update");
  revealMessage(entry.id);
  announce("Готовим учебный ответ.");
}

function revealMessage(id) {
  one("#message-" + id)?.scrollIntoView({ block: "start" });
}

function accountScreen(heading, sub, body) {
  return screen(`${title(heading, sub)}${body}`, { top: appBar("Clarity", { back: true, demo: false }), layout: "account-layout" });
}
function passwordField(prefix = "password", label = "Пароль", autocomplete = "current-password") {
  return field(prefix, label, {
    type: session.showPassword ? "text" : "password", attrs: `autocomplete="${autocomplete}" required`,
    tail: iconButton("password-visibility", session.showPassword ? "eyeOff" : "eye", session.showPassword ? "Скрыть пароль" : "Показать пароль", "password-toggle"),
    hint: autocomplete === "new-password" && prefix === "password" ? `Не менее ${MIN_PASSWORD} символов` : "",
  });
}
function emailField() {
  return field("email", "Электронная почта", { type: "email", value: session.account.email,
    attrs: 'autocomplete="email" inputmode="email" required placeholder="имя@почта.рф"' });
}
function login() {
  return accountScreen("Войти", "Вход в учебный профиль", `<form class="stack account-form" data-form="login" novalidate>
    ${emailField()}${passwordField()}${link("reset", "Забыли пароль?", "text-btn")}
    ${submit("Войти")}${link("register", "Создать аккаунт", "btn outline")}</form>
    ${note("Учебный вход", `Используйте вымышленную почту и пароль от ${MIN_PASSWORD} символов.`, "lock")}`);
}
function register() {
  return accountScreen("Регистрация", "Учебный профиль для своего портфеля", `<form class="stack account-form" data-form="register" novalidate>
    ${emailField()}${passwordField("password", "Пароль", "new-password")}
    <div class="two optional-fields">${field("name", "Имя", { value: session.account.name, attrs: 'autocomplete="given-name" maxlength="35"' })}
    ${field("surname", "Фамилия", { value: session.account.surname, attrs: 'autocomplete="family-name" maxlength="35"' })}</div>
    ${selectField("age", "Возрастная группа", { "": "Не выбрана", teen: "До 18 лет", young: "18–24", adult: "25–44", older: "45 и старше" }, session.account.age)}
    <p class="field-hint">Имя, фамилия и возрастная группа необязательны.</p>
    ${submit("Получить код " + icon("forward", 18), "btn primary spread")}</form>`);
}
function confirm() {
  const expired = scenario() === "expired" && !session.codeSent;
  const address = session.account.email?.trim().split("@");
  const masked = address ? esc(address[0].slice(0, 1) + "•••@" + address[1]) : "";
  return accountScreen("Подтвердите почту", masked ? `Код для ${masked}` : "Введите учебный код из письма.", `
    ${note(expired ? "Срок действия кода истёк" : "Учебный код · 246810",
      expired ? "Запросите новый код." : "В демо код показан здесь. Обычно он приходит на почту и действует 10 минут.", "mail")}
    <form class="stack account-form" data-form="confirm" novalidate>
    ${field("code", "Код из шести цифр", { attrs: 'inputmode="numeric" autocomplete="one-time-code" maxlength="6" required placeholder="000000"' })}
    ${submit("Подтвердить почту")}
    ${button("resend", "Выслать код ещё раз", "btn outline")}
    ${session.codeSent ? '<p class="field-hint" role="status">Код отправлен повторно в учебном режиме.</p>' : ""}</form>`);
}
function reset() {
  return accountScreen("Восстановление пароля", "Укажите почту, которую использовали при входе.", `<form class="stack account-form" data-form="reset" novalidate>
    ${emailField()}${submit("Отправить ссылку")}</form>`);
}
function resetSent() {
  return accountScreen("Проверьте почту", "Если адрес связан с аккаунтом, вы получите письмо со ссылкой для смены пароля.",
    `<div class="stack">${link("new-password", "Открыть учебную ссылку", "btn primary")}${link("login", "Вернуться ко входу", "btn outline")}</div>`);
}
function newPassword() {
  return accountScreen("Новый пароль", "Введите новый пароль дважды.", `<form class="stack account-form" data-form="new-password" novalidate>
    ${passwordField("password", "Новый пароль", "new-password")}${passwordField("repeat", "Повторите пароль", "new-password")}
    ${submit("Сохранить пароль")}</form>`);
}

function preferences() {
  return accountScreen("Валюта и рынки", "Валюта применяется к сводке портфеля. У инструментов остаётся валюта котировки.", `
    <section class="form-panel"><h2>Валюта портфеля</h2>${switcher("Валюта портфеля", "base", baseLabels, state.base)}</section>
    <section class="form-panel"><h2>Интересующие рынки</h2><p>Выбор сохраняется в профиле. Возможности зависят от источника данных.</p>
    <div class="surface rows">${Object.entries(marketChoices).map(([key, [label, availability]]) =>
      `<label class="list-row check-row"><input type="checkbox" name="market" value="${key}" ${state.markets.includes(key) ? "checked" : ""}>
      <span class="row-copy"><strong>${label}</strong><span>${availability}</span></span></label>`).join("")}</div></section>
    ${session.params.get("from") === "profile" ? button("back", "Готово", "btn primary full") : link("risk", "К оценке риска " + icon("forward", 18), "btn primary spread full")}`);
}

function risk() {
  const step = session.riskStep;
  const [question, hint, options] = quiz[step];
  return accountScreen("Отношение к риску", "", `<div class="progress-label"><span>Вопрос ${step + 1} из ${quiz.length}</span><span>${number((step + 1) / quiz.length * 100)} %</span></div>
    <progress value="${step + 1}" max="${quiz.length}" aria-label="Ход оценки риска"></progress>
    <form class="stack account-form" data-form="risk" novalidate>
      <fieldset><legend>${question}</legend><p class="field-hint">${hint}</p>
        <div class="stack radio-options">${options.map((label, i) => `<label class="list-row surface check-row">
          <input type="radio" name="answer" value="${i}" aria-describedby="error-answer" ${session.questions[step] === i ? "checked" : ""}><span>${label}</span></label>`).join("")}</div>
        <p class="field-error" id="error-answer" hidden></p></fieldset>
      ${submit(step === quiz.length - 1 ? "Посмотреть результат" : "Дальше " + icon("forward", 18), "btn primary spread")}
      ${step > 0 ? button("previous-question", "Предыдущий вопрос", "btn outline") : ""}
      ${button("skip-risk", "Пропустить оценку", "text-btn full")}</form>`);
}

function riskResult() {
  const raw = session.params.get("level");
  const result = raw && /^[0-2]$/.test(raw) ? Number(raw) : (state.risk ?? 1);
  const [name, explanation, priority] = riskProfiles[result];
  return accountScreen("Ваш профиль риска", "", `<section class="surface result-panel"><span class="empty-icon">${icon("sliders", 25)}</span>
    ${eyebrow(priority)}<h2>${name}</h2><p>${explanation}</p></section>
    ${note("Учебная оценка", "Результат описывает ваши ответы и помогает выбрать темы для изучения.", "info")}
    <div class="stack">${link("portfolio", "Открыть портфель", "btn primary")}${button("retake-risk", "Пройти заново", "btn outline")}</div>`);
}

function profile() {
  const prettyName = state.name ? esc(state.name) : isDemo() ? "Демо-профиль" : "Учебный профиль";
  const themeOptions = { system: "Системная", light: "Светлая", dark: "Тёмная" };
  return screen(`${title("Профиль")}
    <section class="surface profile-card"><span class="avatar">${state.name ? esc(state.name[0].toUpperCase()) : icon("user", 25)}</span>
      <div><h2>${prettyName}</h2><p>${isDemo() ? "Демонстрационные данные" : "Учебное пространство"}</p></div>
      ${iconLink("profile-name", "chevron", "Изменить имя")}</section>
    <section class="surface setting-group"><div class="setting-title"><span>${icon("moon", 20)}</span><h2>Тема</h2></div>
    ${switcher("Тема оформления", "theme", themeOptions, displayedTheme())}</section>
    <section class="surface setting-group"><div class="setting-title"><span>${icon("sliders", 20)}</span><h2>Режим интерфейса</h2></div>
    ${switcher("Режим интерфейса", "mode", modeNames, displayedMode())}<p>Режим влияет на график инструмента.</p></section>
    <div class="surface rows">${link("preferences?from=profile", `<span class="row-copy"><strong>Валюта и рынки</strong><span>${baseLabels[state.base]}</span></span>${icon("chevron", 18)}`, "list-row")}
      ${button("retake-risk", `<span class="row-copy"><strong>Отношение к риску</strong><span>${state.risk === null ? "Пройти оценку" : riskProfiles[state.risk][0]}</span></span>${icon("chevron", 18)}`, "list-row")}
      ${link("reset-demo", `<span class="row-copy"><strong>Сбросить демо</strong><span>Восстановить начальные позиции</span></span>${icon("chevron", 18)}`, "list-row")}
    </div>${link("welcome", "На экран приветствия", "text-btn")}`,
    { top: appBar("Clarity", { brand: true }), tab: "profile" });
}

function editName() {
  return accountScreen("Изменить имя", "Имя отображается в профиле.", `<form class="stack account-form" data-form="name" novalidate>
    ${field("name", "Имя", { value: state.name, attrs: 'autocomplete="given-name" maxlength="35"' })}${submit("Сохранить имя")}</form>`);
}
function resetDemoScreen() {
  return screen(`${title("Сбросить демо?")}
    ${note(`Позиций в стартовом портфеле — ${DEMO.positions.length}`, "Учебные сделки и история чата будут очищены.", "warn")}
    <div class="stack">${button("reset-demo", "Сбросить демо", "btn primary")}${button("back", "Отмена", "btn outline")}</div>`,
    { top: appBar("Профиль", { back: true }) });
}

function showcase() {
  const groups = [
    ["Сценарии от входа", [["welcome?flow=demo", "Демонстрация портфеля"], ["welcome?flow=account", "Создание учебного профиля"]]],
    ["Экраны", [
      ["portfolio?preset=demo", "Портфель · демо"], ["sber?preset=demo&mode=beginner", "SBER · Lite"],
      ["sber?preset=demo&mode=pro&theme=dark", "SBER · Pro, тёмная тема"], ["trade?preset=demo", "Продажа SBER"],
      ["chat?preset=demo&topic=sber", "Помощник · разбор SBER"], ["profile?preset=demo", "Профиль"],
      ["portfolio?preset=empty", "Пустой портфель"], ["history?preset=empty", "Пустая история"],
    ]],
    ["Состояния данных", [
      ["portfolio?preset=demo&state=loading", "Портфель · загрузка"], ["portfolio?preset=demo&state=partial", "Портфель · нет курса BTC"],
      ["portfolio?preset=demo&state=stale", "Портфель · устаревший снимок"], ["market?state=offline", "Рынок · нет подключения"],
      ["sber?preset=demo&state=delayed", "SBER · котировка с задержкой"], ["sber?preset=demo&state=missing&period=1y", "SBER · нет годового диапазона"],
      ["chat?preset=demo&topic=sber&state=model-offline", "Чат · ошибка ответа и повтор"], ["confirm?state=expired", "Почта · срок кода истёк"],
    ]],
    ["Результаты оценки риска", [
      ["risk-result?level=0", "Консервативный"], ["risk-result?level=1", "Умеренный"], ["risk-result?level=2", "Агрессивный"],
    ]],
  ];
  return screen(`${title("Экраны и состояния", "Ссылки с учебными примерами заменяют локальные данные демо.")}
    ${link("compare", "Сравнить варианты компоновки " + icon("forward", 20), "btn primary spread full")}
    ${groups.map(([heading, routes]) => `<section><div class="section-head section-space"><h2>${heading}</h2></div>
    <div class="surface rows">${routes.map(([route, label]) => link(route, `<span>${label}</span>${icon("chevron", 17)}`, "list-row")).join("")}</div></section>`).join("")}`,
  { top: appBar("Clarity", { back: true, demo: false }) });
}

function compare() {
  const direction = session.params.get("view") === "compact" ? "compact" : "accent";
  const subject = session.params.get("subject") === "sber" ? "sber" : "portfolio";
  const compact = direction === "compact";
  const instrument = subject === "sber";
  const copy = {
    portfolio: {
      compact: "Сводка освобождает место для позиций. Доли показаны полосой.",
      accent: "Акцент отделяет итог от деталей. Кольцо связывает доли с легендой.",
    },
    sber: {
      compact: "Котировка рядом с названием. Меньшая высота графика сокращает прокрутку.",
      accent: "Котировка на отдельной строке. Более высокий график даёт больше места для шкалы.",
    },
  };
  const numbers = portfolioNumbers(DEMO.positions);
  return screen(`${title("Два варианта компоновки", "Один снимок портфеля и котировки SBER.")}
    ${switcher("Экран для сравнения", "subject", { portfolio: "Портфель", sber: "SBER" }, subject)}
    ${switcher("Вариант компоновки", "direction", { accent: "А · Акцент", compact: "Б · Сводка" }, direction)}
    <p class="compare-note">${copy[subject][direction]}</p>
    ${instrument ? quoteHeader(compact, true) + timestamp() + graph("1m", false, { compact, preview: true }) :
      `<div class="section-head"><h2>Основной</h2>${timestamp()}</div>
      ${hero(numbers, compact)}${allocation(numbers, { compact, preview: true })}
      <div class="surface rows">${DEMO.positions.slice(0, 2).map(positionLine).join("")}</div>`}
    ${link(subject + "?preset=demo", "Открыть вариант А " + icon("forward", 18), "btn primary spread full")}`,
    { top: appBar("Сравнение", { back: true }) });
}

const screens = { welcome, portfolio, allocation: allocationDetail, market, unavailable, sber, trade, review, success, history: historyScreen,
  chat, "chat-history": chatHistory, login, register, confirm, preferences, risk, "risk-result": riskResult,
  reset, "reset-sent": resetSent, "new-password": newPassword, profile, "profile-name": editName, "reset-demo": resetDemoScreen, showcase, compare };

function updateRoute(reason) {
  const previous = session.route;
  const [route, query = ""] = (location.hash.slice(1) || "welcome").split("?");
  session.route = Object.hasOwn(screens, route) ? route : "welcome";
  session.params = new URLSearchParams(query);
  if (reason !== "pop") {
    const preset = session.params.get("preset");
    const flow = session.params.get("flow");
    if (preset === "demo") startDemo(true);
    if (preset === "empty" || flow === "account" || flow === "demo") {
      cancelReply();
      Object.assign(state, newState(), { kind: preset === "empty" ? "account" : null });
      session.account = {};
      session.riskStep = 0;
      session.questions = [];
      Object.assign(session, { search: "", filter: "all", trade: null, review: null, receipt: null, chatDraft: "", period: "1m", bar: null });
      save();
    }
  }
  if (session.route !== previous) {
    session.showPassword = false;
    if (session.route === "confirm") session.codeSent = false;
    if (session.route === "trade" && previous !== "review" && previous !== "success") {
      session.trade = null;
      session.review = null;
    }
  }
  if (session.route === "chat" && session.params.get("topic") === "sber" && reason !== "pop" && !session.chatDraft) {
    session.chatDraft = sberPrompt;
  }
  if (session.route === "sber" && session.params.has("period")) {
    const period = session.params.get("period");
    if (Object.hasOwn(DEMO.sber.periods, period)) { session.period = period; session.bar = null; }
  }
  render(reason);
  if (session.route === "chat") {
    const id = Number(session.params.get("message"));
    if (id) revealMessage(id);
    else if (state.chat.length && reason !== "pop") revealMessage(state.chat.at(-1).id);
  }
}

function announce(text) { live.textContent = text; }
function render(reason = "update") {
  const old = document.activeElement;
  const key = old?.id || old?.dataset.act || old?.dataset.route;
  const action = old?.dataset.act;
  const route = old?.dataset.route;
  const selection = old instanceof HTMLTextAreaElement || old instanceof HTMLInputElement && old.type === "text"
    ? [old.selectionStart, old.selectionEnd] : null;
  const top = one("main")?.scrollTop || 0;
  const theme = displayedTheme();
  const dark = theme === "dark" || theme === "system" && matchMedia("(prefers-color-scheme: dark)").matches;
  document.documentElement.dataset.theme = dark ? "dark" : "light";
  document.querySelector('meta[name="theme-color"]').content = dark ? "#111424" : "#f6f7fc";
  const { top: header, body, bottom, layout } = screens[session.route]();
  root.innerHTML = `${header}<main id="content" class="${layout}" tabindex="-1">${body}</main>${bottom}`;
  root.dataset.screen = session.route;
  document.title = session.route === "welcome" ? "Clarity" : `${one("h1")?.textContent || ""} · Clarity`;
  if (reason === "update") {
    one("main").scrollTop = top;
    const escaped = key ? CSS.escape(key) : "";
    const focus = key && (action ? one(`[data-act="${escaped}"]`) : route ? one(`[data-route="${escaped}"]`) : one("#" + escaped));
    if (focus) {
      focus.focus({ preventScroll: true });
      if (selection && focus.setSelectionRange) focus.setSelectionRange(...selection);
    }
  } else if (reason === "pop" && session.returnFocus) {
    const saved = session.returnFocus;
    one("main").scrollTop = saved.top;
    const focus = root.querySelectorAll("[data-route],[data-act]")[saved.focus];
    (focus || one("h1"))?.focus({ preventScroll: true });
    session.returnFocus = null;
  } else if (reason !== "initial") {
    one("h1")?.focus({ preventScroll: true });
  }
  drawGraphics();
}

function errorFor(name, message) {
  const error = one("#error-" + name);
  const invalid = one('#field-' + name) || one('[name="' + name + '"]');
  if (!error || !invalid) return false;
  error.textContent = message;
  error.hidden = !message;
  if (message) invalid.setAttribute("aria-invalid", "true");
  else invalid.removeAttribute("aria-invalid");
  if (message) {
    if (!invalid.matches(":focus")) invalid.focus();
    announce(message);
  }
  return Boolean(message);
}

const actionHandlers = {
  back,
  demo: () => { startDemo(); go("portfolio"); },
  mode: (value) => {
    state.mode = value;
    save();
    if (session.params.has("mode")) { session.params.delete("mode"); history.replaceState(history.state, "", href(session.route + (session.params.size ? "?" + session.params : ""))); }
    render();
  },
  theme: (value) => {
    state.theme = value;
    save();
    if (session.params.has("theme")) { session.params.delete("theme"); history.replaceState(history.state, "", href(session.route + (session.params.size ? "?" + session.params : ""))); }
    render();
  },
  recover: () => {
    session.params.delete("state");
    history.replaceState(history.state, "", href(session.route + (session.params.size ? "?" + session.params : "")));
    render();
    announce("Учебный снимок обновлён.");
  },
  direction: (value) => go("compare?view=" + value + "&subject=" + (session.params.get("subject") || "portfolio"), true),
  subject: (value) => go("compare?view=" + (session.params.get("view") || "accent") + "&subject=" + value, true),
  period: (value) => { session.period = value; session.bar = null; render(); },
  filter: (value) => { session.filter = value; render(); },
  "clear-search": () => { session.search = ""; session.filter = "all"; render(); one("#market-query").focus(); },
  trade: (side) => {
    session.side = side;
    const key = scenario();
    go("trade" + (["stale", "delayed", "offline", "loading"].includes(key) ? "?state=" + key : ""));
  },
  side: (value) => { session.side = value; render(); },
  "manual-price": () => {
    session.trade = { ...editableTrade(), manual: true, price: "" };
    render(); one("#field-price").focus();
  },
  "quoted-price": () => {
    session.trade = { ...editableTrade(), manual: false, price: "260" };
    render(); one("#field-price").focus();
  },
  "commit-trade": () => {
    const draft = session.review;
    if (!draft) return;
    if (!state.kind) startDemo();
    const index = state.positions.findIndex(({ id }) => id === "sber");
    const position = state.positions[index] || { ...DEMO.positions[0], quantity: 0, basis: 0 };
    if (draft.side === "sell" && draft.quantity > position.quantity) { session.review = null; return go("trade", true); }
    const result = tradeResult(position, draft);
    const record = { ...draft, total: result.total, realized: result.realized, remaining: result.position.quantity,
      iso: DEMO.iso, id: (state.trades[0]?.id || 0) + 1 };
    if (index < 0) state.positions.unshift(result.position);
    else state.positions[index] = result.position;
    state.trades.unshift(record);
    session.receipt = record;
    session.review = null;
    session.trade = null;
    save();
    go("success", true);
  },
  ask: (key) => ask(starters[key], key),
  "retry-chat": (id) => {
    const entry = state.chat.find(({ id: item }) => item === Number(id));
    if (entry) ask(entry.text, entry.topic, entry.id);
  },
  "password-visibility": () => {
    session.showPassword = !session.showPassword;
    root.querySelectorAll('input[autocomplete$="password"]').forEach((input) => input.type = session.showPassword ? "text" : "password");
    const visible = session.showPassword;
    root.querySelectorAll('[data-act="password-visibility"]').forEach((toggle) => {
      toggle.setAttribute("aria-label", visible ? "Скрыть пароль" : "Показать пароль");
      toggle.title = visible ? "Скрыть пароль" : "Показать пароль";
      toggle.innerHTML = icon(visible ? "eyeOff" : "eye");
    });
    drawIcons();
  },
  resend: () => { session.codeSent = true; render(); announce("Учебный код отправлен повторно."); },
  base: (value) => { state.base = value; save(); render(); },
  "previous-question": () => { session.riskStep -= 1; render(); one("legend").setAttribute("tabindex", "-1"); one("legend").focus(); },
  "skip-risk": () => go("portfolio"),
  "retake-risk": () => { session.riskStep = 0; session.questions = []; go("risk"); },
  "reset-demo": () => { startDemo(true); go("portfolio", true); announce("Исходные демонстрационные данные восстановлены."); },
};

function routeClick(event) {
  const target = event.target.closest("[data-route],[data-act]");
  if (!target) {
    const canvas = event.target.closest("canvas[data-chart]:not([data-passive])");
    if (canvas?.chartBounds) {
      const { count, step } = canvas.chartBounds;
      const index = Math.floor((event.clientX - canvas.getBoundingClientRect().left - 5) / step);
      selectBar(Math.min(Math.max(index, 0), count - 1));
    }
    return;
  }
  if (target.dataset.route) {
    if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey || event.button !== 0) return;
    event.preventDefault();
    const route = target.dataset.route;
    go(route);
    if (route.startsWith("chat?topic=")) {
      const topic = session.params.get("topic");
      if (Object.hasOwn(starters, topic)) ask(starters[topic], topic);
    }
    return;
  }
  const [action, value] = target.dataset.act.split(":");
  actionHandlers[action]?.(value);
}
root.addEventListener("click", routeClick);

addEventListener("popstate", () => {
  const nav = history.state?.nav;
  if (!nav) {
    session.nav = [];
    history.replaceState({ nav: [] }, "", location.href);
    updateRoute("nav");
    return;
  }
  session.returnFocus = session.nav.length > nav.length ? session.nav[nav.length] : null;
  session.nav = nav;
  updateRoute("pop");
});
document.querySelector(".skip").addEventListener("click", (event) => {
  event.preventDefault();
  one("main").focus();
});

function selectBar(index) {
  const bar = barsFor(session.period)[index];
  const [day, , , , close] = bar;
  const label = barLabel(day) + " · " + money(close, "RUB", 2);
  const canvas = one("canvas[data-chart]");
  const input = one("#bar-selector");
  session.bar = index;
  input.value = index;
  input.setAttribute("aria-valuetext", label);
  one(".chart-selection label").textContent = label;
  if (one(".ohlc")) one(".ohlc").innerHTML = ohlc(bar);
  canvas.dataset.selected = index;
  drawMarket(canvas);
}

root.addEventListener("input", (event) => {
  const input = event.target;
  if (input.name && input.getAttribute("aria-invalid") === "true") errorFor(input.name, "");
  if (input.id === "market-query") {
    session.search = input.value;
    one("#market-results").innerHTML = searchResults();
    drawIcons();
  }
  if (input.id === "chat-question") session.chatDraft = input.value;
  if (input.id === "bar-selector") selectBar(Number(input.value));
  if (input.form?.dataset.form === "trade") {
    session.trade = { ...editableTrade(), [input.name]: input.value };
    const { quantity, price, fee } = session.trade;
    one("#computed-total").textContent = tradeTotalLabel(quantity, price, fee);
  }
  if (["email", "name", "surname", "age"].includes(input.name) && input.form?.dataset.form !== "name") session.account[input.name] = input.value;
});

root.addEventListener("change", (event) => {
  const input = event.target;
  if (input.name === "market") {
    state.markets = [...root.querySelectorAll('input[name="market"]:checked')].map((item) => item.value);
    save();
  }
  if (input.name === "answer") errorFor("answer", "");
});
root.addEventListener("keydown", (event) => {
  if (event.target.id === "chat-question" && event.key === "Enter" && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    event.target.form.requestSubmit();
  }
});

const validEmail = (email) => /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim());
const currencyInput = (value) => /^\d+(?:[.,]\d{1,2})?$/.test(value.trim());
function validateTrade(values) {
  const draft = {
    instrumentId: "sber", quoteCurrency: "RUB", priceSource: editableTrade().manual ? "manual" : "snapshot",
    side: session.side, quantity: asNumber(values.quantity), price: asNumber(values.price), fee: asNumber(values.fee), timestamp: DEMO.iso,
  };
  const position = state.positions.find(({ id }) => id === "sber") || (state.kind ? null : DEMO.positions[0]) ||
    { ...DEMO.positions[0], quantity: 0, basis: 0 };
  if (!/^\d+$/.test(values.quantity.trim()) || !Number.isSafeInteger(draft.quantity) || draft.quantity < 1) {
    return errorFor("quantity", "Укажите целое количество больше нуля.");
  }
  if (draft.side === "sell" && draft.quantity > position.quantity) return errorFor("quantity", `Можно продать до ${position.quantity} шт.`);
  if (!currencyInput(values.price) || draft.price < 0.01 || draft.price > 1e9) return errorFor("price", "Укажите цену от 0,01 до 1 млрд ₽.");
  if (!currencyInput(values.fee) || draft.fee > 1e9 || draft.side === "sell" && draft.fee > draft.price * draft.quantity) {
    return errorFor("fee", "Комиссия от 0 до 1 млрд ₽, при продаже — не больше суммы сделки.");
  }
  if (draft.quantity * draft.price > Number.MAX_SAFE_INTEGER / 100) return errorFor("quantity", "Уменьшите количество для расчёта суммы.");
  const result = tradeResult(position, draft);
  session.review = { ...draft, total: result.total, realized: result.realized };
  go("review");
}

const formHandlers = {
  trade: validateTrade,
  chat: ({ question }) => ask(question),
  login: ({ email, password }) => {
    if (!validEmail(email)) return errorFor("email", "Проверьте адрес электронной почты.");
    if (password.length < MIN_PASSWORD) return errorFor("password", `Введите не менее ${MIN_PASSWORD} символов.`);
    if (!state.kind) { state.kind = "account"; save(); }
    go("portfolio");
  },
  register: ({ email, password, name, surname, age }) => {
    if (!validEmail(email)) return errorFor("email", "Проверьте адрес электронной почты.");
    if (password.length < MIN_PASSWORD) return errorFor("password", `Введите не менее ${MIN_PASSWORD} символов.`);
    session.account = { email, name, surname, age };
    go("confirm");
  },
  confirm: ({ code }) => {
    if (scenario() === "expired" && !session.codeSent) return errorFor("code", "Срок кода истёк. Запросите новый код.");
    if (code !== "246810") return errorFor("code", "Код не подошёл. Проверьте цифры и попробуйте ещё раз.");
    cancelReply();
    const { name = "", surname = "", age = "" } = session.account;
    Object.assign(state, newState(), { kind: "account", mode: state.mode, theme: state.theme, age, name: [name, surname].map((s) => s.trim()).filter(Boolean).join(" ") });
    session.questions = [];
    session.riskStep = 0;
    save();
    go("preferences");
  },
  reset: ({ email }) => {
    if (!validEmail(email)) return errorFor("email", "Проверьте адрес электронной почты.");
    go("reset-sent");
  },
  "new-password": ({ password, repeat }) => {
    if (password.length < MIN_PASSWORD) return errorFor("password", `Введите не менее ${MIN_PASSWORD} символов.`);
    if (repeat !== password) return errorFor("repeat", "Пароли не совпадают.");
    go("login");
    announce("Учебный пароль обновлён.");
  },
  risk: ({ answer }) => {
    if (answer === undefined) return errorFor("answer", "Выберите один ответ.");
    session.questions[session.riskStep] = Number(answer);
    if (session.riskStep < quiz.length - 1) {
      session.riskStep += 1; render();
      one("legend").setAttribute("tabindex", "-1");
      one("legend").focus();
    } else {
      const score = session.questions.reduce((sum, value) => sum + value, 0);
      state.risk = score <= 2 ? 0 : score >= 6 ? 2 : 1;
      save();
      go("risk-result");
    }
  },
  name: ({ name }) => {
    state.name = name.trim();
    save();
    go("profile", true);
    announce("Имя сохранено.");
  },
};
root.addEventListener("submit", (event) => {
  const form = event.target;
  const handler = formHandlers[form.dataset.form];
  if (!handler) return;
  event.preventDefault();
  handler(Object.fromEntries(new FormData(form)));
});

function syncViewport() {
  const viewport = window.visualViewport;
  if (viewport?.scale === 1) {
    const limit = Math.max(240, Math.floor(viewport.height));
    root.style.setProperty("--viewport", limit + "px");
    const keyboard = window.innerHeight - limit > 110;
    root.dataset.keyboard = String(keyboard || root.dataset.screen === "chat" && one("#chat-question") === document.activeElement);
  }
  drawGraphics();
}
window.addEventListener("resize", syncViewport);
window.visualViewport?.addEventListener("resize", syncViewport);
root.addEventListener("focusin", syncViewport);
root.addEventListener("focusout", () => requestAnimationFrame(syncViewport));
matchMedia("(prefers-color-scheme: dark)").addEventListener("change", () => render());

state.chat.forEach((entry) => { if (entry.status === "pending") entry.status = "offline"; });
session.nav = history.state?.nav || [];
history.replaceState({ nav: session.nav }, "", location.href);
updateRoute("initial");
syncViewport();
