#!/usr/bin/env python3
"""Loopback-only chart fixture over the real Clarity API, for local Android tests.

Start the backend with normal demo seed data. Write `0` to a temporary phase
file, then run this script with --upstream-port 18080 --listen-port 18084 and
--phase-file PATH. Configure the debug APK for http://10.0.2.2:18084/.
Open SBER's full chart, select 3М or 1Г, and wait for the close of 260,00 RUB. Keep the
route open and replace the phase file with `1` for 267,25 RUB on the same bar,
then `2` for a new daily bar closing at 275,50 RUB. Each step takes one refresh
cycle. The fixture keeps the last 40 seed rows so the append stays inside either range.
The fixture logs requests for this series without logging credentials.
"""

import argparse
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import socket
from urllib.parse import parse_qs, unquote, urlsplit


INSTRUMENT = "MOEX:TQBR:SBER"
SEED_CANDLE_TIME = "2026-10-30T15:40:00Z"
APPENDED_CANDLE_TIME = "2026-11-02T15:40:00Z"
HOP_HEADERS = {"connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
               "te", "trailer", "transfer-encoding", "upgrade"}


def snapshot(payload, phase):
    series = json.loads(payload)
    if (series.get("instrumentId") != INSTRUMENT or series.get("interval") != "1D"
            or series.get("source", {}).get("kind") != "SYNTHETIC"):
        return payload, None

    bars = series["candles"][-40:]
    series["candles"] = bars
    last = bars[-1]
    if last["timestamp"] != SEED_CANDLE_TIME or float(last["close"]) != 260:
        raise ValueError("Expected the original seeded SBER daily snapshot")

    source = series["source"]
    source["name"] = "Учебный тестовый поток Clarity"
    if phase >= 1:
        last.update(high="268.00", close="267.25", volume="56000")
        source.update(timestamp="2026-10-30T15:45:00Z", fetchedAt="2026-10-30T15:45:00Z")
    if phase == 2:
        bars.append({"timestamp": APPENDED_CANDLE_TIME, "sessionDate": "2026-11-02", "complete": True,
                     "open": "267.25", "high": "277.10", "low": "265.50", "close": "275.50", "volume": "63000"})
        source.update(timestamp=APPENDED_CANDLE_TIME, fetchedAt=APPENDED_CANDLE_TIME)
    return json.dumps(series, ensure_ascii=False).encode(), (len(bars), bars[-1]["timestamp"], bars[-1]["close"])


def proxy(upstream_port, phase_file):
    class ChartFixture(BaseHTTPRequestHandler):
        def forward(self):
            length = int(self.headers.get("Content-Length", "0"))
            body = self.rfile.read(length) if length else None
            headers = {key: value for key, value in self.headers.items()
                       if key.lower() not in HOP_HEADERS | {"host", "accept-encoding"}}
            headers["Accept-Encoding"] = "identity"
            upstream = http.client.HTTPConnection("127.0.0.1", upstream_port, timeout=20)
            try:
                upstream.request(self.command, self.path, body, headers)
                response = upstream.getresponse()
                payload = response.read()
                path = urlsplit(self.path)
                if (self.command == "GET" and response.status == 200 and "Authorization" in self.headers
                        and unquote(path.path) == f"/v1/instruments/{INSTRUMENT}/candles"
                        and parse_qs(path.query).get("interval", ["1D"]) == ["1D"]):
                    phase = int(phase_file.read_text().strip())
                    if phase not in (0, 1, 2):
                        raise ValueError("Phase must be 0, 1 or 2")
                    payload, evidence = snapshot(payload, phase)
                    if evidence:
                        count, timestamp, close = evidence
                        print(f"{self.log_date_time_string()} phase={phase} bars={count} last={timestamp} close={close}", flush=True)
                self.send_response(response.status)
                for key, value in response.getheaders():
                    if key.lower() not in HOP_HEADERS | {"content-length", "cache-control"}:
                        self.send_header(key, value)
                self.send_header("Content-Length", str(len(payload)))
                self.send_header("Cache-Control", "no-store")
                self.send_header("Connection", "close")
                self.end_headers()
                self.wfile.write(payload)
            except (BrokenPipeError, ConnectionResetError):
                return
            except (OSError, ValueError, IndexError, KeyError, http.client.HTTPException) as error:
                print(f"{self.log_date_time_string()} fixture error: {type(error).__name__}", flush=True)
                self.send_error(502, "Chart fixture could not read the upstream snapshot")
            finally:
                upstream.close()

        def log_message(self, *args):
            pass

        do_GET = do_POST = do_PUT = do_PATCH = do_DELETE = forward

    return ChartFixture


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream-port", type=int, required=True)
    parser.add_argument("--listen-port", type=int, default=18084)
    parser.add_argument("--phase-file", type=Path, required=True)
    args = parser.parse_args()
    if args.listen_port == args.upstream_port:
        parser.error("The fixture and upstream require different ports")
    with ThreadingHTTPServer(("127.0.0.1", args.listen_port), proxy(args.upstream_port, args.phase_file),
                             bind_and_activate=False) as server:
        if hasattr(socket, "SO_EXCLUSIVEADDRUSE"):
            server.allow_reuse_address = False
            server.socket.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        server.server_bind()
        server.server_activate()
        print(f"Chart fixture listening at http://127.0.0.1:{server.server_port}", flush=True)
        server.serve_forever()


if __name__ == "__main__":
    main()
