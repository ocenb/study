#!/usr/bin/env python3
"""Measure REST + Polling (500 ms) vs WebSocket delivery using headless Chromium CDP Network."""

from __future__ import annotations

import csv
import json
import os
import shutil
import statistics
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parent
SERVICE_DIR = ROOT.parent / "vacancy-service"
JAR_PATH = SERVICE_DIR / "target" / "vacancy-service-1.0.0.jar"
EVIDENCE_DIR = ROOT / "evidence"
PORT = 18085
BASE_URL = f"http://127.0.0.1:{PORT}"
MOCK_VACANCY_URL = f"{BASE_URL}/mock-habr/vacancies/1000150058"


def resolve_java_bin() -> str:
    if os.environ.get("JAVA_HOME"):
        candidate = Path(os.environ["JAVA_HOME"]) / "bin" / "java"
        if candidate.exists():
            return str(candidate.resolve())
    for path in sorted((Path.home() / ".local/share/mise/installs/java").glob("*/bin/java")):
        if path.is_file():
            return str(path.resolve())
    found = shutil.which("java")
    if found and "shims" not in found:
        return str(Path(found).resolve())
    raise RuntimeError("Java 21 not found in JAVA_HOME or PATH")


JAVA_BIN = resolve_java_bin()


def wait_health(url: str, timeout_s: float = 40.0) -> None:
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        try:
            with urllib.request.urlopen(url, timeout=2) as resp:
                if resp.status == 200:
                    return
        except Exception:
            time.sleep(0.3)
    raise RuntimeError(f"Service did not become healthy at {url}")


def ws_frame_overhead(payload_bytes: int, masked: bool) -> int:
    header = 2
    if payload_bytes >= 65536:
        header += 8
    elif payload_bytes >= 126:
        header += 2
    if masked:
        header += 4
    return header


def format_headers_bytes(headers: dict) -> int:
    if not headers:
        return 0
    return sum(len(f"{k}: {v}\r\n".encode("utf-8")) for k, v in headers.items()) + 2


class CdpNetworkRecorder:
    def __init__(self, cdp) -> None:
        self.cdp = cdp
        self.active = False
        self.reset()
        cdp.send("Network.enable")
        cdp.on("Network.requestWillBeSent", self._on_request)
        cdp.on("Network.requestWillBeSentExtraInfo", self._on_request_extra)
        cdp.on("Network.responseReceived", self._on_response)
        cdp.on("Network.responseReceivedExtraInfo", self._on_response_extra)
        cdp.on("Network.loadingFinished", self._on_finished)
        cdp.on("Network.webSocketWillSendHandshakeRequest", self._on_ws_handshake_req)
        cdp.on("Network.webSocketHandshakeResponseReceived", self._on_ws_handshake_resp)
        cdp.on("Network.webSocketFrameSent", self._on_ws_sent)
        cdp.on("Network.webSocketFrameReceived", self._on_ws_recv)

    def reset(self) -> None:
        self.requests: dict[str, dict] = {}
        self.ws_upgrades: list[dict] = []
        self.ws_frames: list[dict] = []

    def start(self) -> None:
        self.reset()
        self.active = True

    def stop(self) -> dict:
        self.active = False
        http_reqs = []
        http_req_bytes = 0
        http_resp_bytes = 0
        for req in self.requests.values():
            req_b = req["request_line_bytes"] + req["request_header_bytes"] + req["request_body_bytes"]
            resp_b = req["encoded_data_length"]
            if resp_b == 0:
                resp_b = req["response_header_bytes"]
            http_req_bytes += req_b
            http_resp_bytes += resp_b
            http_reqs.append(
                {
                    "method": req["method"],
                    "url": req["url"],
                    "status": req["status"],
                    "request_bytes": req_b,
                    "response_bytes": resp_b,
                }
            )

        ws_upgrade_req_bytes = sum(u["request_bytes"] for u in self.ws_upgrades)
        ws_upgrade_resp_bytes = sum(u["response_bytes"] for u in self.ws_upgrades)
        ws_sent_frames = [f for f in self.ws_frames if f["direction"] == "sent"]
        ws_recv_frames = [f for f in self.ws_frames if f["direction"] == "received"]
        ws_wire_bytes = sum(f["wire_bytes"] for f in self.ws_frames)
        ws_payload_bytes = sum(f["payload_bytes"] for f in self.ws_frames)

        total_http_requests = len(http_reqs) + len(self.ws_upgrades)
        total_wire_bytes = (
            http_req_bytes
            + http_resp_bytes
            + ws_upgrade_req_bytes
            + ws_upgrade_resp_bytes
            + ws_wire_bytes
        )

        return {
            "cdp_http_requests": total_http_requests,
            "cdp_http_api_requests": len(http_reqs),
            "cdp_ws_upgrades": len(self.ws_upgrades),
            "cdp_http_request_bytes": http_req_bytes + ws_upgrade_req_bytes,
            "cdp_http_response_bytes": http_resp_bytes + ws_upgrade_resp_bytes,
            "cdp_ws_frames_sent": len(ws_sent_frames),
            "cdp_ws_frames_received": len(ws_recv_frames),
            "cdp_ws_payload_bytes": ws_payload_bytes,
            "cdp_ws_wire_bytes": ws_wire_bytes,
            "cdp_total_wire_bytes": total_wire_bytes,
            "requests": http_reqs,
            "ws_frames": self.ws_frames,
        }

    def _on_request(self, params: dict) -> None:
        if not self.active:
            return
        req = params.get("request", {})
        url = req.get("url", "")
        if "/api/parse" not in url:
            return
        rid = params["requestId"]
        post_data = req.get("postData") or ""
        path = url.replace(BASE_URL, "") or "/"
        req_line = f"{req.get('method', 'GET')} {path} HTTP/1.1\r\n"
        self.requests[rid] = {
            "method": req.get("method", "GET"),
            "url": path,
            "status": 0,
            "request_line_bytes": len(req_line.encode("utf-8")),
            "request_header_bytes": format_headers_bytes(req.get("headers", {})),
            "request_body_bytes": len(post_data.encode("utf-8")),
            "response_header_bytes": 0,
            "encoded_data_length": 0,
        }

    def _on_request_extra(self, params: dict) -> None:
        if not self.active:
            return
        rid = params.get("requestId")
        if rid in self.requests:
            hdr_bytes = format_headers_bytes(params.get("headers", {}))
            if hdr_bytes > self.requests[rid]["request_header_bytes"]:
                self.requests[rid]["request_header_bytes"] = hdr_bytes

    def _on_response(self, params: dict) -> None:
        if not self.active:
            return
        rid = params.get("requestId")
        if rid in self.requests:
            resp = params.get("response", {})
            self.requests[rid]["status"] = resp.get("status", 0)
            hdr_text = resp.get("headersText")
            if hdr_text:
                self.requests[rid]["response_header_bytes"] = len(hdr_text.encode("utf-8"))
            else:
                self.requests[rid]["response_header_bytes"] = format_headers_bytes(resp.get("headers", {})) + 17

    def _on_response_extra(self, params: dict) -> None:
        if not self.active:
            return
        rid = params.get("requestId")
        if rid in self.requests:
            hdr_text = params.get("headersText")
            if hdr_text:
                self.requests[rid]["response_header_bytes"] = len(hdr_text.encode("utf-8"))

    def _on_finished(self, params: dict) -> None:
        if not self.active:
            return
        rid = params.get("requestId")
        if rid in self.requests:
            self.requests[rid]["encoded_data_length"] = int(params.get("encodedDataLength", 0))

    def _on_ws_handshake_req(self, params: dict) -> None:
        if not self.active:
            return
        req = params.get("request", {})
        hdr_bytes = format_headers_bytes(req.get("headers", {})) + len("GET /ws/parse HTTP/1.1\r\n")
        self.ws_upgrades.append(
            {
                "requestId": params.get("requestId"),
                "request_bytes": hdr_bytes,
                "response_bytes": 0,
                "status": 0,
            }
        )

    def _on_ws_handshake_resp(self, params: dict) -> None:
        if not self.active:
            return
        rid = params.get("requestId")
        resp = params.get("response", {})
        hdr_text = resp.get("headersText")
        resp_bytes = len(hdr_text.encode("utf-8")) if hdr_text else (
            format_headers_bytes(resp.get("headers", {})) + len("HTTP/1.1 101 Switching Protocols\r\n")
        )
        for u in self.ws_upgrades:
            if u["requestId"] == rid:
                u["status"] = resp.get("status", 101)
                u["response_bytes"] = resp_bytes
                return

    def _on_ws_sent(self, params: dict) -> None:
        if not self.active:
            return
        payload = params.get("response", {}).get("payloadData", "")
        plen = len(payload.encode("utf-8"))
        self.ws_frames.append(
            {
                "direction": "sent",
                "payload_bytes": plen,
                "wire_bytes": plen + ws_frame_overhead(plen, masked=True),
            }
        )

    def _on_ws_recv(self, params: dict) -> None:
        if not self.active:
            return
        payload = params.get("response", {}).get("payloadData", "")
        plen = len(payload.encode("utf-8"))
        self.ws_frames.append(
            {
                "direction": "received",
                "payload_bytes": plen,
                "wire_bytes": plen + ws_frame_overhead(plen, masked=False),
            }
        )


def run_trial(page, recorder: CdpNetworkRecorder, mode: str, delay_ms: int, fresh_ws: bool) -> dict:
    page.fill("#url-input", MOCK_VACANCY_URL)
    page.fill("#delay-input", str(delay_ms))
    if fresh_ws:
        page.check("#ws-fresh")
    else:
        page.uncheck("#ws-fresh")

    prev_len = page.evaluate("() => window.__runHistory.length")
    recorder.start()
    button_id = "#btn-polling" if mode == "polling" else "#btn-ws"
    page.click(button_id)
    page.wait_for_function(
        "(expected) => window.__runHistory.length >= expected",
        arg=prev_len + 1,
        timeout=max(15000, delay_ms + 10000),
    )
    time.sleep(0.08)
    cdp_stats = recorder.stop()
    app_metrics = page.evaluate("() => window.__lastRunMetrics")
    return {**app_metrics, **cdp_stats}


def summarize_group(name: str, runs: list[dict]) -> dict:
    def med(key: str) -> float:
        return round(statistics.median([r[key] for r in runs]), 2)

    def mean(key: str) -> float:
        return round(statistics.mean([r[key] for r in runs]), 2)

    return {
        "scenario": name,
        "runs": len(runs),
        "delay_ms": runs[0]["delayMs"],
        "http_requests_median": int(round(med("cdp_http_requests"))),
        "http_requests_mean": mean("cdp_http_requests"),
        "status_polls_median": int(round(med("statusPolls"))),
        "ws_frames_median": int(round(med("wsFrames"))),
        "payload_bytes_median": int(round(med("payloadBytes"))),
        "wire_bytes_median": int(round(med("cdp_total_wire_bytes"))),
        "wire_bytes_mean": mean("cdp_total_wire_bytes"),
        "server_duration_ms_median": med("serverDurationMs"),
        "client_duration_ms_median": med("clientDurationMs"),
        "client_duration_ms_mean": mean("clientDurationMs"),
        "delivery_overhead_ms_median": round(
            statistics.median([r["clientDurationMs"] - r["serverDurationMs"] for r in runs]), 2
        ),
    }


def main() -> int:
    EVIDENCE_DIR.mkdir(parents=True, exist_ok=True)
    if not JAR_PATH.exists():
        print(f"Missing JAR: {JAR_PATH}", file=sys.stderr)
        return 1

    log_file = open(EVIDENCE_DIR / "service.log", "w", encoding="utf-8")
    proc = subprocess.Popen(
        [
            JAVA_BIN,
            "-jar",
            str(JAR_PATH),
            f"--server.port={PORT}",
            "--vacancy.seed.count=20",
            "--spring.cache.type=caffeine",
        ],
        cwd=str(SERVICE_DIR),
        stdout=log_file,
        stderr=subprocess.STDOUT,
    )

    try:
        wait_health(f"{BASE_URL}/actuator/health")
        all_results: dict[str, list[dict]] = {}

        with sync_playwright() as pw:
            launch_kwargs: dict = {"headless": True}
            for candidate in (
                Path.home() / ".cache/ms-playwright/chromium-1248/chrome-linux64/chrome",
                Path.home() / ".cache/ms-playwright/chromium-1148/chrome-linux/chrome",
            ):
                if candidate.exists():
                    launch_kwargs["executable_path"] = str(candidate)
                    break
            browser = pw.chromium.launch(**launch_kwargs)
            context = browser.new_context(viewport={"width": 1200, "height": 1100})
            page = context.new_page()
            cdp = context.new_cdp_session(page)
            recorder = CdpNetworkRecorder(cdp)

            page.goto(BASE_URL, wait_until="networkidle")
            # Warmup runs (excluded from stats)
            run_trial(page, recorder, "polling", 0, True)
            run_trial(page, recorder, "websocket", 0, True)

            scenarios = [
                ("polling_0ms", "polling", 0, True, 5),
                ("ws_new_0ms", "websocket", 0, True, 5),
                ("ws_reused_0ms", "websocket", 0, False, 5),
                ("polling_5000ms", "polling", 5000, True, 3),
                ("ws_new_5000ms", "websocket", 5000, True, 3),
                ("ws_reused_5000ms", "websocket", 5000, False, 3),
            ]

            for name, mode, delay_ms, fresh_ws, count in scenarios:
                if name.startswith("ws_reused"):
                    # Ensure socket is already established before timed reused trials
                    run_trial(page, recorder, "websocket", 0, True)
                runs = []
                for idx in range(count):
                    res = run_trial(page, recorder, mode, delay_ms, fresh_ws)
                    runs.append(res)
                    print(
                        f"[{name} #{idx + 1}] http={res['cdp_http_requests']} "
                        f"ws_frames={res['wsFrames']} wire={res['cdp_total_wire_bytes']}B "
                        f"server={res['serverDurationMs']}ms client={res['clientDurationMs']:.1f}ms"
                    )
                all_results[name] = runs
                if name == "polling_5000ms":
                    page.screenshot(path=str(EVIDENCE_DIR / "ui-polling-5000ms.png"), full_page=True)
                elif name == "ws_new_5000ms":
                    page.screenshot(path=str(EVIDENCE_DIR / "ui-websocket-5000ms.png"), full_page=True)

            browser.close()

        summaries = [summarize_group(name, runs) for name, runs in all_results.items()]
        with open(EVIDENCE_DIR / "delivery-metrics.json", "w", encoding="utf-8") as fh:
            json.dump({"summaries": summaries, "raw": all_results}, fh, ensure_ascii=False, indent=2)

        with open(EVIDENCE_DIR / "delivery-summary.csv", "w", newline="", encoding="utf-8") as fh:
            writer = csv.DictWriter(fh, fieldnames=list(summaries[0].keys()))
            writer.writeheader()
            writer.writerows(summaries)

        print("\n=== SUMMARY ===")
        for s in summaries:
            print(json.dumps(s, ensure_ascii=False))
        return 0
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=8)
        except subprocess.TimeoutExpired:
            proc.kill()
        log_file.close()


if __name__ == "__main__":
    raise SystemExit(main())
