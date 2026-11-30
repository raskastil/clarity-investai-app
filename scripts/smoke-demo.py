#!/usr/bin/env python3
"""Verify the local HTTP demo against a started API and its PostgreSQL database."""

import json
import os
from decimal import Decimal
from pathlib import Path
import urllib.error
import urllib.request
from uuid import UUID, uuid4


BASE = os.environ.get("INVEST_SMOKE_URL", "http://127.0.0.1:8080").rstrip("/")
FIXTURE = os.environ.get("INVEST_SMOKE_FIXTURE", "clarity")
CONTRACT = Path(__file__).resolve().parents[1] / "openapi" / "openapi.yaml"
SBER = "MOEX:TQBR:SBER"
AS_OF = "2026-10-30T15:40:00Z"
SESSION_DATE = "2026-10-30"
QUESTION = "Что произошло с акциями Сбербанка сегодня? Объясни, что показывает график."
REQUEST_ID = str(uuid4())
POSITIONS = {
    "baseline": {
        SBER: ("120", "28800.00", "31200.00"),
        "MOEX:TQBR:LKOH": ("20", "107200.00", "122300.00"),
        "MOEX:TQTF:DEMOFUND": ("4000", "60000.00", "65000.00"),
        "DEMOCRYPTO:BTC:USD": ("0.005", "28000.00", "30000.00"),
    },
    "clarity": {
        SBER: ("120", "28800.00", "31200.00"),
        "MOEX:TQBR:VTBR": ("1000", "107200.00", "122300.00"),
        "DEMO:FICTIONAL:BLB": ("4000", "60000.00", "65000.00"),
        "DEMOCRYPTO:BTC:USD": ("0.004", "22000.00", "24000.00"),
        "DEMOCRYPTO:ETH:USD": ("0.02", "6000.00", "6000.00"),
    },
}


def request(path, *, method="GET", payload=None, token=None, status=200, raw=False):
    headers = {"X-Request-ID": REQUEST_ID}
    if token:
        headers["Authorization"] = "Bearer " + token
    body = None
    if payload is not None:
        headers["Content-Type"] = "application/json"
        body = json.dumps(payload).encode()
    query = urllib.request.Request(BASE + path, data=body, headers=headers, method=method)
    try:
        response = urllib.request.urlopen(query, timeout=10)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        assert response.status == status, (path, response.status, status)
        request_id = response.headers["X-Request-ID"]
        assert request_id == REQUEST_ID, (path, request_id)
        body = response.read()
        value = body if raw or not body else json.loads(body)
        if status >= 400:
            assert value["requestId"] == REQUEST_ID and value["code"], value
        return value


def main():
    if FIXTURE not in POSITIONS:
        raise SystemExit("INVEST_SMOKE_FIXTURE must be clarity or baseline")
    clarity = FIXTURE == "clarity"
    expected = POSITIONS[FIXTURE]
    count = len(expected)
    assert request("/health/live") == {"status": "ok"}
    assert request("/health/ready") == {"status": "ok"}
    assert request("/openapi.yaml", raw=True) == CONTRACT.read_bytes()
    assert b"SwaggerUIBundle" in request("/docs", raw=True)
    assert len(request("/docs/assets/swagger-ui-bundle.js", raw=True)) > 100_000
    assert len(request("/docs/assets/swagger-ui.css", raw=True)) > 10_000
    capabilities = request("/v1/capabilities")
    assert capabilities["demo"] and capabilities["portfolioWrites"]
    assert request("/v1/me", status=401)["code"] == "unauthorized"
    assert request("/v1/demo/sessions", method="POST", payload={"mode": "OTHER"}, status=400)
    assert request("/v1/auth/login", method="POST", payload={}, status=400)["code"] == "invalid_request"
    sessions = [
        request("/v1/demo/sessions", method="POST", payload={"mode": mode}, status=201)
        for mode in ("BEGINNER", "PRO")
    ]
    beginner, pro = [item["accessToken"] for item in sessions]
    assert beginner != pro and sessions[0]["profile"]["id"] != sessions[1]["profile"]["id"]
    assert request("/v1/me", token=beginner) == sessions[0]["profile"]
    assert request("/v1/me", token=pro)["mode"] == "PRO"
    if clarity:
        onboarding = "/v1/me/onboarding"
        risk = "/v1/me/risk-profile"
        assert request(risk, token=beginner, status=404)
        selected = {"mode": "BEGINNER", "experience": "OVER_ONE_YEAR"}
        assert request(onboarding, method="PUT", token=beginner, payload=selected)["experience"] == selected["experience"]
        answers = {"questionnaireVersion": "2", "answers": [{"questionId": "risk_preference", "optionId": "balanced"}]}
        assessment = request(risk, method="PUT", token=beginner, payload=answers)
        assert (assessment["level"], assessment["questionnaireVersion"]) == ("BALANCED", "2")
        interests = ["MOEX", "SPB", "CRYPTO"]
        settings = {"baseCurrency": "RUB", "theme": "SYSTEM", "markets": interests}
        preferences = request("/v1/me", method="PATCH", token=beginner, payload=settings)["preferences"]
        assert preferences["markets"] == interests

    overview = request("/v1/portfolio/overview", token=beginner)
    for key, amount in {
        "openValue": "248500.00", "costBasis": "224000.00",
        "unrealizedGain": "24500.00", "realizedGain": "0.00"
    }.items():
        assert overview[key]["currency"] == "RUB" and Decimal(overview[key]["amount"]) == Decimal(amount), overview[key]
    assert overview["unrealizedPercent"] == "10.94"
    assert {item["kind"]: str(round(Decimal(item["percent"]))) for item in overview["allocation"]} == {
        "STOCK": "62", "FUND": "26", "CRYPTO": "12"
    }
    assert overview["coverage"] == {"pricedPositions": count, "totalPositions": count}
    if clarity:
        assert overview["previousOpenValue"] == {"amount": "244600.00", "currency": "RUB"}
        assert overview["dailyGain"] == {"amount": "3900.00", "currency": "RUB"}
        assert overview["dailyPercent"] == "1.59" and overview["dailyBasis"] == "DEMO_REFERENCE"
    source = overview["source"]
    assert (source["kind"], source["timestamp"], source["freshness"]) == ("SYNTHETIC", AS_OF, "SNAPSHOT")

    positions = request("/v1/portfolio/positions", token=beginner)
    assert {
        item["instrument"]["id"]: (Decimal(item["quantity"]), Decimal(item["costBasis"]["amount"]),
                                   Decimal(item["value"]["amount"]))
        for item in positions
    } == {instrument: tuple(map(Decimal, values)) for instrument, values in expected.items()}
    btc = next(item for item in positions if item["instrument"]["symbol"] == "BTC/USD")
    assert btc["fxEvidence"] == {"fromCurrency": "USD", "toCurrency": "RUB", "rate": "100", "source": source}
    transactions = request("/v1/portfolio/transactions", token=beginner)
    assert len(transactions) == count and all(item["side"] == "BUY" for item in transactions)
    markets = {item["id"]: item["capabilities"] for item in request("/v1/markets", token=beginner)}
    assert markets["MOEX"] == {"quotes": True, "candles": True, "fx": False}
    assert markets["DEMOCRYPTO"]["fx"]
    catalog = {item["id"] for item in request("/v1/instruments", token=beginner)}
    assert catalog == set(POSITIONS["baseline"]) | set(expected)
    path = f"/v1/instruments/{SBER}"
    instrument = request(path, token=beginner)
    assert instrument["name"] == "Сбербанк" and Decimal(instrument["quantityIncrement"]) == 10
    quote = request(path + "/quote", token=beginner)
    assert Decimal(quote["price"]["amount"]) == 260 and quote["price"]["currency"] == "RUB"
    assert quote["previousClose"] == {"amount": "254.65", "currency": "RUB"}
    assert quote["changePercent"] == "2.10" and quote["source"] == source
    if clarity:
        order_book = path + "/order-book"
        assert request(order_book, status=401)["code"] == "unauthorized"
        for limit in ("0", "21", "x", "1&limit=2"):
            assert request(f"{order_book}?limit={limit}", token=beginner, status=400)["code"] == "invalid_request"
        assert request("/v1/instruments/MOEX:TQBR:OTHER/order-book", token=beginner, status=404)["code"] == "not_found"
        depth = request(order_book, token=beginner)
        assert depth["availability"] == "AVAILABLE" and depth["instrumentId"] == SBER
        book = depth["snapshot"]
        assert book["source"] == "DEMO_SYNTHETIC" and book["observedAt"].endswith("Z")
        assert book["freshness"] == "FRESH" and book["baseAsset"] == "SBER" and book["quoteAsset"] == "RUB"
        bids, asks = ([Decimal(level["price"]) for level in book[side]] for side in ("bids", "asks"))
        assert len(bids) == len(asks) == 10 and bids == sorted(set(bids), reverse=True) and asks == sorted(set(asks))
        assert Decimal(book["spread"]) == asks[0] - bids[0] > 0
        for pair in ("BTC", "ETH"):
            demo_crypto = request(f"/v1/instruments/DEMOCRYPTO:{pair}:USD/order-book", token=beginner)
            assert demo_crypto["unavailableReason"] == "UNSUPPORTED_INSTRUMENT" and "snapshot" not in demo_crypto
            request(f"/v1/instruments/KRAKEN:{pair}:USD/order-book", token=beginner, status=404)
        assert request(path + "/quote", token=beginner) == quote
    if clarity:
        previous_closes = {
            "MOEX:TQBR:VTBR": "120", "DEMO:FICTIONAL:BLB": "16.10",
            "DEMOCRYPTO:BTC:USD": "59000", "DEMOCRYPTO:ETH:USD": "3021",
        }
        for instrument_id, previous in previous_closes.items():
            observed = request(f"/v1/instruments/{instrument_id}/quote", token=beginner)
            assert Decimal(observed["previousClose"]["amount"]) == Decimal(previous), observed
    series = request(path + "/candles?interval=1D", token=beginner)
    assert series["source"] == source and len(series["candles"]) == 262
    timestamps = [candle["timestamp"] for candle in series["candles"]]
    assert timestamps == sorted(set(timestamps))
    unavailable = request(path + "/candles?interval=15M", token=beginner)
    assert unavailable["candles"] == [] and unavailable["source"]["freshness"] == "UNAVAILABLE"
    assert series["candles"][-1]["timestamp"] == AS_OF
    assert Decimal(series["candles"][-1]["close"]) == Decimal(quote["price"]["amount"])
    assert Decimal(series["candles"][-2]["close"]) == Decimal(quote["previousClose"]["amount"])
    assert request("/v1/instruments/MOEX:TQBR:OTHER/quote", token=beginner, status=404)

    conversations = "/v1/chat/conversations"
    conversation_id = str(uuid4())
    conversation = f"{conversations}/{conversation_id}/messages"
    context = {"kind": "INSTRUMENT", "instrumentId": SBER}
    created = request(conversations, method="POST", token=beginner,
                      payload={"id": conversation_id, "context": context}, status=201)
    assert created["context"] == context
    question = QUESTION if clarity else "Что изменилось у SBER за последнюю завершённую торговую сессию?"
    ask = {"id": str(uuid4()), "context": context, "text": question}
    if clarity:
        ask.update(mode="BEGINNER", chartRange="MONTH", sessionDate=SESSION_DATE)
    turn = request(conversation, method="POST", token=beginner, payload=ask, status=201)
    answer = turn["assistant"]
    assert answer["source"] == source and answer["mode"] == "BEGINNER" and answer["label"] == "DEMO"
    assert answer["answerText"] == answer["text"] and answer["status"] == "COMPLETE"
    evidence = {entry["period"]: entry for entry in answer["evidence"]}
    window = evidence["COMPLETED_DAILY_SESSIONS"]
    assert window["kind"] == "CANDLE" and window["asOf"] == AS_OF
    evidence_ids = {entry["id"] for entry in answer["evidence"]}
    assert answer["cards"] and all(
        card["evidenceRefs"] and set(card["evidenceRefs"]) <= evidence_ids for card in answer["cards"]
    )
    if clarity:
        session = evidence["COMPLETED_DAILY_SESSION"]
        assert (session["kind"], session["from"], session["through"]) == ("CANDLE", SESSION_DATE, SESSION_DATE)
        assert session["label"] == "DEMO" and session["source"]["kind"] == "SYNTHETIC"
        assert window["values"]["chartRange"] == "MONTH" and window["through"] == SESSION_DATE
        assert "PREVIOUS_CLOSE" not in evidence
    else:
        quote_evidence = evidence["PREVIOUS_CLOSE"]
        assert quote_evidence["kind"] == "QUOTE" and quote_evidence["asOf"] == AS_OF
    assert "260,00 ₽" in answer["text"] and "+2,10 %" in answer["text"]
    assert request(conversation, method="POST", token=beginner, payload=ask, status=201) == turn
    assert request(conversation, method="POST", token=beginner, payload={**ask, "text": "Новый вопрос?"}, status=409)
    if clarity:
        assert request(conversation, method="POST", token=beginner,
                       payload={**ask, "chartRange": "QUARTER"}, status=409)
    assert request(conversation, token=pro) == []
    pro_ask = {**ask, "mode": "PRO"} if clarity else ask
    pro_turn = request(conversation, method="POST", token=pro, payload=pro_ask, status=201)
    assert pro_turn["assistant"]["mode"] == "PRO" and pro_turn["assistant"]["source"] == source
    UUID(pro_turn["assistant"]["id"])
    profile = request("/v1/me", method="PATCH", token=beginner, payload={"mode": "PRO"})
    assert profile["mode"] == "PRO" and profile["id"] == sessions[0]["profile"]["id"]
    assert request(conversation, token=beginner) == [turn["user"], answer]
    if clarity:
        assert request(onboarding, token=beginner)["experience"] == selected["experience"]
        assert request(risk, token=beginner) == assessment
        assert profile["preferences"]["markets"] == interests

    ledger = "/v1/portfolio/transactions"
    trade = {"id": str(uuid4()), "instrumentId": SBER, "side": "SELL", "quantity": "20",
             "unitPrice": {"amount": "260", "currency": "RUB"}, "fee": {"amount": "0", "currency": "RUB"}}
    sale = request(ledger, method="POST", token=beginner, payload=trade, status=201)
    assert Decimal(sale["realizedGain"]["amount"]) == 400
    gross_proceeds = Decimal(sale["quantity"]) * Decimal(sale["unitPrice"]["amount"])
    assert gross_proceeds - Decimal(sale["fee"]["amount"]) == 5200
    assert request(ledger, method="POST", token=beginner, payload=trade, status=201) == sale
    assert request(ledger, method="POST", token=beginner, payload={**trade, "quantity": "30"}, status=409)
    assert request(ledger, method="POST", token=beginner, payload={**trade, "id": str(uuid4()), "quantity": "110"}, status=409)
    assert len(request(ledger, token=beginner)) == count + 1
    after_sale = request("/v1/portfolio/overview", token=beginner)
    assert Decimal(after_sale["openValue"]["amount"]) == 243300
    if clarity:
        assert Decimal(after_sale["dailyGain"]["amount"]) == 3793
    remaining = next(item for item in request("/v1/portfolio/positions", token=beginner)
                     if item["instrument"]["id"] == SBER)
    assert remaining["quantity"] == "100"
    assert request("/v1/portfolio/overview", token=pro) == overview
    buy = {**trade, "id": str(uuid4()), "side": "BUY", "quantity": "10"}
    purchase = request(ledger, method="POST", token=beginner, payload=buy, status=201)
    activity = request(ledger, token=beginner)
    assert len(activity) == count + 2 and {trade["id"], buy["id"]} == {item["id"] for item in activity[:2]}
    assert purchase["side"] == "BUY"
    assert Decimal(request("/v1/portfolio/overview", token=beginner)["openValue"]["amount"]) == 245900
    assert request("/v1/demo/reset", method="POST", token=beginner, status=204) == b""
    assert request(conversation, token=beginner) == []
    assert request(conversations, token=beginner) == []
    assert request(conversation, token=pro) == [pro_turn["user"], pro_turn["assistant"]]
    assert request("/v1/portfolio/overview", token=beginner) == overview
    print(f"Demo passed ({FIXTURE}): exact OpenAPI, {count} positions, 262 SBER bars, contextual turn, mode, ledger and owner isolation.")


if __name__ == "__main__":
    main()
