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
CONTRACT = Path(__file__).resolve().parents[1] / "openapi" / "openapi.yaml"
SBER = "MOEX:TQBR:SBER"
AS_OF = "2026-10-30T15:40:00Z"
REQUEST_ID = str(uuid4())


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
    assert overview["coverage"] == {"pricedPositions": 4, "totalPositions": 4}
    source = overview["source"]
    assert (source["kind"], source["timestamp"], source["freshness"]) == ("SYNTHETIC", AS_OF, "SNAPSHOT")

    positions = request("/v1/portfolio/positions", token=beginner)
    expected = {
        SBER: ("120", "28800.00", "31200.00"),
        "MOEX:TQBR:LKOH": ("20", "107200.00", "122300.00"),
        "MOEX:TQTF:DEMOFUND": ("4000", "60000.00", "65000.00"),
        "DEMOCRYPTO:BTC:USD": ("0.005", "28000.00", "30000.00")
    }
    assert {
        item["instrument"]["id"]: (Decimal(item["quantity"]), Decimal(item["costBasis"]["amount"]),
                                   Decimal(item["value"]["amount"]))
        for item in positions
    } == {instrument: tuple(map(Decimal, values)) for instrument, values in expected.items()}
    btc = next(item for item in positions if item["instrument"]["symbol"] == "BTC/USD")
    assert btc["fxEvidence"] == {"fromCurrency": "USD", "toCurrency": "RUB", "rate": "100", "source": source}
    transactions = request("/v1/portfolio/transactions", token=beginner)
    assert len(transactions) == 4 and all(item["side"] == "BUY" for item in transactions)
    ledger = "/v1/portfolio/transactions"
    trade = {"id": str(uuid4()), "instrumentId": SBER, "side": "SELL", "quantity": "20",
             "unitPrice": {"amount": "260", "currency": "RUB"}, "fee": {"amount": "0", "currency": "RUB"}}
    sale = request(ledger, method="POST", token=beginner, payload=trade, status=201)
    assert Decimal(sale["realizedGain"]["amount"]) == 400
    assert request(ledger, method="POST", token=beginner, payload=trade, status=201) == sale
    assert request(ledger, method="POST", token=beginner, payload={**trade, "quantity": "30"}, status=409)
    after_sale = request("/v1/portfolio/overview", token=beginner)
    assert Decimal(after_sale["openValue"]["amount"]) == 243300
    assert next(item for item in request("/v1/portfolio/positions", token=beginner)
                if item["instrument"]["id"] == SBER)["quantity"] == "100"
    assert request("/v1/portfolio/overview", token=pro) == overview
    buy = {**trade, "id": str(uuid4()), "side": "BUY", "quantity": "10"}
    request(ledger, method="POST", token=beginner, payload=buy, status=201)
    assert Decimal(request("/v1/portfolio/overview", token=beginner)["openValue"]["amount"]) == 245900
    assert len(request("/v1/markets", token=beginner)) == 2
    assert len(request("/v1/instruments", token=beginner)) == 4
    path = f"/v1/instruments/{SBER}"
    instrument = request(path, token=beginner)
    assert instrument["name"] == "Сбербанк" and Decimal(instrument["quantityIncrement"]) == 10
    quote = request(path + "/quote", token=beginner)
    assert Decimal(quote["price"]["amount"]) == 260 and quote["price"]["currency"] == "RUB"
    assert quote["previousClose"] == {"amount": "254.65", "currency": "RUB"}
    assert quote["changePercent"] == "2.10" and quote["source"] == source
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
    ask = {"id": str(uuid4()), "context": context,
           "text": "Что изменилось у SBER за последнюю завершённую торговую сессию?"}
    turn = request(conversation, method="POST", token=beginner, payload=ask, status=201)
    answer = turn["assistant"]
    assert answer["source"] == source and answer["mode"] == "BEGINNER" and answer["label"] == "DEMO"
    assert answer["answerText"] == answer["text"] and answer["status"] == "COMPLETE"
    evidence = {entry["kind"]: entry for entry in answer["evidence"]}
    assert evidence["QUOTE"]["period"] == "PREVIOUS_CLOSE" and evidence["QUOTE"]["asOf"] == AS_OF
    assert evidence["CANDLE"]["period"] == "COMPLETED_DAILY_SESSIONS" and evidence["CANDLE"]["asOf"] == AS_OF
    assert answer["cards"][0]["evidenceRefs"] == [evidence["QUOTE"]["id"]]
    assert "260,00 ₽" in answer["text"] and "+2,10 %" in answer["text"]
    assert request(conversation, method="POST", token=beginner, payload=ask, status=201) == turn
    assert request(conversation, method="POST", token=beginner, payload={**ask, "text": "Новый вопрос?"}, status=409)
    assert request(conversation, token=pro) == []
    pro_turn = request(conversation, method="POST", token=pro, payload=ask, status=201)
    assert pro_turn["assistant"]["mode"] == "PRO" and pro_turn["assistant"]["source"] == source
    UUID(pro_turn["assistant"]["id"])
    assert request("/v1/demo/reset", method="POST", token=beginner, status=204) == b""
    assert request(conversation, token=beginner) == []
    assert request(conversations, token=beginner) == []
    assert request(conversation, token=pro) == [pro_turn["user"], pro_turn["assistant"]]
    assert request("/v1/portfolio/overview", token=beginner) == overview
    print("Demo passed: exact OpenAPI and local docs, snapshot and 262 SBER bars, buy/sell, evidence, retries and owner isolation.")


if __name__ == "__main__":
    main()
