#!/usr/bin/env python3
"""Check Clarity on a disposable emulator at the fresh Lite demo portfolio."""

import argparse
import re
import subprocess
import time
import xml.etree.ElementTree as ET


APP_ID = "ru.investnavigator.app"
SBER = "MOEX:TQBR:SBER"
SBER_QUESTION = "Что произошло с акциями Сбербанка сегодня? Объясни, что показывает график."
DISCLOSURE = "ИИ может ошибаться. Проверяйте данные перед принятием решения."


class AndroidScreen:
    def __init__(self, adb, serial):
        self.command = [adb, "-s", serial]

    def run(self, *args):
        return subprocess.check_output([*self.command, *args], timeout=20).decode("utf-8")

    def hierarchy(self):
        raw = self.run("exec-out", "uiautomator", "dump", "/dev/tty")
        return ET.fromstring(raw[raw.index("<?xml"):raw.index("</hierarchy>") + len("</hierarchy>")])

    @staticmethod
    def matches(layout, label):
        return [
            node for node in layout.iter("node")
            if node.get("resource-id") in (label, f"{APP_ID}:id/{label}")
            or label in (node.get("text"), node.get("content-desc"))
        ]

    @staticmethod
    def center(node):
        left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds", "")))
        return (left + right) // 2, (top + bottom) // 2

    def scroll(self, layout, down=True):
        app = next(node for node in layout.iter("node") if node.get("package") == APP_ID)
        left, top, right, bottom = map(int, re.findall(r"\d+", app.get("bounds", "")))
        middle = (left + right) // 2
        start = top + (bottom - top) * 76 // 100
        end = top + (bottom - top) * 28 // 100
        if not down:
            start, end = end, start
        self.run("shell", "input", "swipe", str(middle), str(start), str(middle), str(end), "350")

    def find(self, label, *, scroll=None, enabled=False, attempts=8):
        for attempt in range(attempts):
            try:
                layout = self.hierarchy()
            except (ValueError, ET.ParseError, subprocess.CalledProcessError):
                time.sleep(0.3)
                continue
            nodes = self.matches(layout, label)
            node = next((item for item in nodes if not enabled or self.tappable(item, layout)), None)
            if node is not None:
                return node
            if scroll is not None and attempt > 0:
                self.scroll(layout, down=scroll)
            time.sleep(0.3)
        raise AssertionError(f"Clarity element unavailable: {label}")

    @staticmethod
    def tappable(node, layout):
        if node.get("enabled") != "true":
            return False
        _, top, _, bottom = map(int, re.findall(r"\d+", node.get("bounds", "")))
        app = next(item for item in layout.iter("node") if item.get("package") == APP_ID)
        _, screen_top, _, screen_bottom = map(int, re.findall(r"\d+", app.get("bounds", "")))
        # A clipped row at the system gesture edge is visible to UI Automator.
        center = (top + bottom) // 2
        inset = (screen_bottom - screen_top) // 50
        return bottom - top >= inset and screen_top + inset <= center <= screen_bottom - inset

    def tap(self, label, *, scroll=None):
        x, y = self.center(self.find(label, scroll=scroll, enabled=True))
        self.run("shell", "input", "tap", str(x), str(y))

    def type_number(self, tag, number):
        self.tap(tag, scroll=True)
        self.run("shell", "input", "text", str(number))
        self.run("shell", "input", "keyevent", "KEYCODE_BACK")


def check_chart_recommendations(screen, side, period_tag, period_text, ask=None):
    screen.tap(period_tag, scroll=False)
    screen.tap("chart_recommendations")
    context = f"{SBER} · {period_text}"
    screen.find(context)

    def follow_up():
        screen.tap("Спросить ИИ")
        question = f"Что стоит проверить перед сделкой с {SBER}? Разбери график за период «{period_text}»."
        screen.find(question)
        screen.find(DISCLOSURE)
        assert len(screen.matches(screen.hierarchy(), question)) == 1
        screen.tap("navigate_back")

    if ask == "chart":
        follow_up()
        screen.find("full_chart_screen")
    else:
        screen.run("shell", "input", "keyevent", "KEYCODE_BACK")
    screen.tap(f"trade_{side}", scroll=True)
    screen.type_number("trade_quantity", 10)
    screen.tap("trade_recommendations", scroll=False)
    screen.find(context)
    direction = "Купить" if side == "buy" else "Продать"
    screen.find(f"{direction} · 10 ед.")
    if ask == "trade":
        follow_up()
    else:
        screen.run("shell", "input", "keyevent", "KEYCODE_BACK")
    screen.find("10", scroll=True)
    screen.tap("Отмена", scroll=True)
    screen.find("full_chart_screen")


def exercise(screen, record_sale):
    screen.find("Основной портфель")
    before = screen.find("recommendation_finding", scroll=True).get("text", "")
    assert "49,22 %" in before
    screen.tap("refresh_recommendations", scroll=True)
    screen.find("Проверено. Данные прежние, разбор основан на том же срезе.", scroll=False)
    screen.tap("ask_portfolio", scroll=True)
    screen.find("Как распределены мои активы и какая позиция занимает самую большую долю?")
    screen.find(DISCLOSURE)
    screen.tap("navigate_back")
    screen.tap("Ограничения рекомендаций", scroll=False)
    screen.find("Ограничения рекомендаций")
    screen.run("shell", "input", "keyevent", "KEYCODE_BACK")

    screen.tap("allocation_fund", scroll=True)
    screen.tap("open_holdings", scroll=False)
    screen.find("Мои активы")
    screen.tap(f"holding_{SBER}", scroll=True)
    screen.find("Сбербанк")
    screen.find("quote_price")
    screen.tap("range_month", scroll=True)
    screen.find("chart", scroll=True)
    screen.find("chart_point_close", scroll=True)
    screen.tap("open_full_chart", scroll=False)
    screen.find("full_chart_screen")
    active_range = screen.find("range_month")
    assert active_range.get("selected") == "true" or active_range.get("checked") == "true"
    screen.find("chart_point_close", scroll=True)
    check_chart_recommendations(screen, "buy", "range_day", "1 день", ask="chart")
    check_chart_recommendations(screen, "sell", "range_month", "1 месяц")
    screen.tap("navigate_back", scroll=False)
    screen.tap("open_market_depth", scroll=True)
    screen.find("depth_demo")
    screen.find("depth_spread", scroll=True)
    screen.tap("navigate_back", scroll=False)

    screen.tap("ask_instrument", scroll=True)
    screen.find("SBER · MOEX")
    screen.find(SBER_QUESTION)
    screen.find(DISCLOSURE)
    layout = screen.hierarchy()
    assert len(screen.matches(layout, SBER_QUESTION)) == 1, "Expected one visible SBER question"
    screen.tap("navigate_back")
    screen.find("instrument_screen")

    screen.tap("navigate_back")
    screen.tap("navigate_back")
    screen.tap("tab_profile")
    screen.tap("mode_pro", scroll=True)
    screen.tap("tab_portfolio")
    screen.tap("open_holdings", scroll=False)
    screen.tap(f"holding_{SBER}", scroll=True)
    screen.tap("chart_candles", scroll=True)
    screen.find("chart_point_close", scroll=True)
    screen.tap("open_full_chart", scroll=False)
    check_chart_recommendations(screen, "buy", "range_month", "1 месяц")
    check_chart_recommendations(screen, "sell", "range_quarter", "3 месяца", ask="trade")
    screen.tap("navigate_back", scroll=False)
    screen.tap("trade_sell", scroll=True)
    screen.find("Продать")
    screen.type_number("trade_quantity", 20)
    screen.tap("trade_use_quote", scroll=True)
    screen.tap("Проверить сделку", scroll=True)
    screen.find("20 ед. по 260,00\u00a0₽", scroll=True)
    screen.tap("trade_edit", scroll=True)
    screen.find("20", scroll=False)
    screen.tap("Проверить сделку", scroll=True)
    if not record_sale:
        screen.find("trade_confirm", scroll=True)
        screen.find("Продать")
        screen.tap("Отмена", scroll=True)
        return

    screen.tap("trade_confirm", scroll=True)
    screen.find("Сделка записана")
    screen.find("Продажа · SBER", scroll=True)
    screen.tap("К портфелю", scroll=False)
    assert "50,27 %" in screen.find("recommendation_finding", scroll=True).get("text", "")
    screen.tap("open_holdings", scroll=False)
    screen.find("100 шт.", scroll=True)
    verify_reopened_sale(screen)


def verify_reopened_sale(screen):
    screen.run("shell", "am", "force-stop", "--user", "current", APP_ID)
    screen.run("shell", "am", "start", "-W", "--user", "current", "-n", f"{APP_ID}/.demo.MainActivity")
    screen.find("Основной портфель")
    total = screen.find("portfolio_value").get("text", "").replace("\u00a0", " ")
    assert total == "243 300 ₽", total
    assert "50,27 %" in screen.find("recommendation_finding", scroll=True).get("text", "")
    screen.tap("open_holdings", scroll=False)
    screen.find("100 шт.", scroll=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--record-sale", action="store_true",
                        help="Record 20 SBER in this disposable demo and check holdings after restart.")
    args = parser.parse_args()
    exercise(AndroidScreen(args.adb, args.serial), args.record_sale)
    print("Clarity portfolio, holdings, context question, full chart, order book and trade review passed.")
    if args.record_sale:
        print("Simulated sale, ledger, updated holdings and restart passed.")


if __name__ == "__main__":
    main()
