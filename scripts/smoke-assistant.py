#!/usr/bin/env python3
"""Проверка ответа Clarity через Ktor. Создаёт один учебный диалог с вопросом о SBER."""
import argparse
import getpass
import json
import os
import re
import sys
import uuid
from urllib import error, parse, request


class NoRedirect(request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://127.0.0.1:18080")
    parser.add_argument("--demo", action="store_true", help="Создать демо-сессию на локальном API")
    parser.add_argument("--require-model", action="store_true", help="Требовать ответ через удалённую модель")
    parser.add_argument("--instrument", default="MOEX:TQBR:SBER", help="Полный идентификатор доступного инструмента")
    args = parser.parse_args()
    base = args.url.rstrip("/")
    url = parse.urlsplit(base)
    loopback = url.hostname in ("127.0.0.1", "localhost", "::1")
    if url.scheme not in ("http", "https") or not url.hostname or url.username or url.password or url.query or url.fragment:
        parser.error("Укажите адрес API без учётных данных и параметров.")
    if url.scheme != "https" and not loopback:
        parser.error("Для размещённого API требуется HTTPS.")
    if args.demo and not loopback:
        parser.error("Создание тестового демо разрешено только на локальном API.")
    client = request.build_opener(NoRedirect())
    token = None

    def post(path, body):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        req = request.Request(base + path, json.dumps(body).encode(), headers, method="POST")
        with client.open(req, timeout=15) as result:
            return json.load(result)

    if args.demo:
        token = post("/v1/demo/sessions", {"mode": "BEGINNER"})["accessToken"]
    else:
        token = os.environ.get("CLARITY_SMOKE_ACCESS_TOKEN")
        if not token:
            if not sys.stdin.isatty():
                parser.error("В автоматическом запуске передайте CLARITY_SMOKE_ACCESS_TOKEN из хранилища секретов.")
            token = getpass.getpass("Токен тестового аккаунта Clarity: ")
        if not token.strip():
            parser.error("Требуется токен тестового аккаунта.")
    conversation = str(uuid.uuid4())
    ctx = {"kind": "INSTRUMENT", "instrumentId": args.instrument}
    path = "/v1/chat/conversations"
    post(path, {"id": conversation, "context": ctx})
    turn = post(f"{path}/{conversation}/messages", {
        "id": str(uuid.uuid4()), "text": "Объясни дневное изменение цены и покажи данные графика.",
        "instrumentId": args.instrument, "context": ctx, "chartRange": "MONTH", "mode": "BEGINNER",
    })
    answer = turn["assistant"]
    mode = answer.get("providerMode")
    status = answer.get("providerStatus")
    russian = bool(re.search("[А-Яа-яЁё]{3,}", answer.get("answerText", "")))
    if mode not in {"OPENAI_COMPATIBLE", "OLLAMA", "DETERMINISTIC"} or status not in {
        "DISABLED", "CONFIGURED", "MISCONFIGURED", "READY", "FALLBACK", "NOT_ENTITLED", "OPT_IN_REQUIRED", "NO_EVIDENCE",
    }:
        raise ValueError()
    print(f"API доступен. Режим {mode}. Статус {status}. Русский ответ: {'да' if russian else 'нет'}.")
    ready = mode == "OPENAI_COMPATIBLE" and status == "READY"
    return 0 if russian and (not args.require_model or ready) else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except error.HTTPError as exc:
        sys.exit(f"Проверка остановлена. HTTP {exc.code}.")
    except (error.URLError, OSError, ValueError, KeyError, TypeError):
        sys.exit("Проверка не завершена. Проверьте адрес, соединение и формат ответа Ktor.")
