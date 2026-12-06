#!/usr/bin/env python3
"""Benchmark Caffeine vs Redis caching (miss/hit, wrk, 2-instance sharing, @CacheEvict)."""

from __future__ import annotations

import json
import os
import re
import shutil
import statistics
import subprocess
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SERVICE_DIR = ROOT.parent / "vacancy-service"
JAR_PATH = SERVICE_DIR / "target" / "vacancy-service-1.0.0.jar"
EVIDENCE_DIR = ROOT / "evidence"


def resolve_bin(name: str, extra_paths: tuple[Path, ...] = ()) -> str:
    found = shutil.which(name)
    if found:
        return found
    for p in extra_paths:
        if p.exists():
            return str(p)
    raise RuntimeError(f"Required binary not found: {name}")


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
REDIS_SERVER = resolve_bin("redis-server", (Path("/home/linuxbrew/.linuxbrew/bin/redis-server"),))
REDIS_CLI = resolve_bin("redis-cli", (Path("/home/linuxbrew/.linuxbrew/bin/redis-cli"),))
WRK_BIN = resolve_bin("wrk", (Path("/home/linuxbrew/.linuxbrew/bin/wrk"),))

REDIS_PORT = 16379
H2_TCP_PORT = 19092
INST1_PORT = 18091
INST2_PORT = 18092
SEED_COUNT = 4000
TARGET_VACANCY_ID = "1000150058"


def wait_health(port: int, timeout_s: float = 45.0) -> None:
    url = f"http://127.0.0.1:{port}/actuator/health"
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        try:
            with urllib.request.urlopen(url, timeout=2) as resp:
                if resp.status == 200:
                    return
        except Exception:
            time.sleep(0.3)
    raise RuntimeError(f"Instance on port {port} failed health check")


def wait_redis(port: int, timeout_s: float = 15.0) -> None:
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        res = subprocess.run([REDIS_CLI, "-p", str(port), "PING"], capture_output=True, text=True)
        if res.returncode == 0 and "PONG" in res.stdout:
            return
        time.sleep(0.2)
    raise RuntimeError(f"Redis on port {port} did not respond to PING")


def curl_timed(url: str) -> dict:
    proc = subprocess.run(
        ["curl", "-sS", "-w", "\n%{http_code} %{time_total} %{size_download}", url],
        capture_output=True,
        text=True,
        check=True,
    )
    lines = proc.stdout.rsplit("\n", 1)
    body = lines[0]
    code_s, time_s, size_s = lines[1].strip().split()
    return {
        "status": int(code_s),
        "time_ms": round(float(time_s) * 1000.0, 3),
        "size_bytes": int(size_s),
        "body": body,
    }


def http_json(method: str, url: str, payload: dict | None = None) -> dict:
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    headers = {"Content-Type": "application/json"} if payload is not None else {}
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read().decode("utf-8"))


def run_wrk(url: str, duration_s: int = 8, threads: int = 4, connections: int = 16) -> dict:
    proc = subprocess.run(
        [WRK_BIN, f"-t{threads}", f"-c{connections}", f"-d{duration_s}s", "--latency", url],
        capture_output=True,
        text=True,
        check=True,
    )
    out = proc.stdout
    rps_m = re.search(r"Requests/sec:\s+([\d.]+)", out)
    lat_avg_m = re.search(r"Latency\s+([\d.]+\w+)", out)
    p50_m = re.search(r"50%\s+([\d.]+\w+)", out)
    p99_m = re.search(r"99%\s+([\d.]+\w+)", out)
    err_m = re.search(r"Non-2xx or 3xx responses:\s+(\d+)", out)
    return {
        "requests_per_sec": float(rps_m.group(1)) if rps_m else 0.0,
        "latency_avg": lat_avg_m.group(1) if lat_avg_m else "",
        "latency_p50": p50_m.group(1) if p50_m else "",
        "latency_p99": p99_m.group(1) if p99_m else "",
        "non_2xx": int(err_m.group(1)) if err_m else 0,
        "raw": out,
    }


def start_instance(
    port: int,
    cache_type: str,
    host_h2: bool,
    db_name: str,
    log_path: Path,
) -> tuple[subprocess.Popen, object]:
    fh = open(log_path, "w", encoding="utf-8")
    ds_url = f"jdbc:h2:tcp://127.0.0.1:{H2_TCP_PORT}/mem:{db_name};DB_CLOSE_DELAY=-1"
    args = [
        JAVA_BIN,
        "-Xms256m",
        "-Xmx512m",
        "-jar",
        str(JAR_PATH),
        f"--server.port={port}",
        f"--spring.cache.type={cache_type}",
        f"--spring.data.redis.port={REDIS_PORT}",
        f"--spring.datasource.url={ds_url}",
        f"--vacancy.seed.count={SEED_COUNT if host_h2 else 0}",
    ]
    if host_h2:
        args.extend(
            [
                "--vacancy.h2.tcp-server.enabled=true",
                f"--vacancy.h2.tcp-server.port={H2_TCP_PORT}",
            ]
        )
    proc = subprocess.Popen(args, cwd=str(SERVICE_DIR), stdout=fh, stderr=subprocess.STDOUT)
    wait_health(port)
    return proc, fh


def stop_proc(proc: subprocess.Popen, fh: object) -> None:
    proc.terminate()
    try:
        proc.wait(timeout=8)
    except subprocess.TimeoutExpired:
        proc.kill()
    fh.close()


def redis_cmd(*args: str) -> str:
    res = subprocess.run([REDIS_CLI, "-p", str(REDIS_PORT), *args], capture_output=True, text=True, check=True)
    return res.stdout.strip()


def measure_miss_vs_hit(port: int, cache_type: str, trials: int = 5) -> dict:
    base = f"http://127.0.0.1:{port}"
    endpoints = {
        "analytics": f"{base}/api/vacancies/analytics",
        "vacancy_by_id": f"{base}/api/vacancies/{TARGET_VACANCY_ID}",
        "by_city": f"{base}/api/vacancies?city={urllib.parse.quote('Москва')}",
    }

    # JIT warmup (2 misses + 10 hits)
    for _ in range(2):
        http_json("POST", f"{base}/api/cache/clear")
        if cache_type == "redis":
            redis_cmd("FLUSHALL")
        for url in endpoints.values():
            curl_timed(url)
            curl_timed(url)

    results = {}
    for key, url in endpoints.items():
        misses_ms = []
        hits_ms = []
        for _ in range(trials):
            http_json("POST", f"{base}/api/cache/clear")
            if cache_type == "redis":
                redis_cmd("FLUSHALL")
            http_json("POST", f"{base}/api/cache/reset-stats")

            r_miss = curl_timed(url)
            stats_after_miss = http_json("GET", f"{base}/api/cache/stats")
            r_hit = curl_timed(url)
            stats_after_hit = http_json("GET", f"{base}/api/cache/stats")

            assert r_miss["status"] == 200 and r_hit["status"] == 200
            if cache_type != "none":
                assert stats_after_miss["dbReads"]["totalDbQueries"] == 1
                assert stats_after_hit["dbReads"]["totalDbQueries"] == 1
            misses_ms.append(r_miss["time_ms"])
            hits_ms.append(r_hit["time_ms"])

        results[key] = {
            "miss_ms_samples": misses_ms,
            "hit_ms_samples": hits_ms,
            "miss_ms_median": round(statistics.median(misses_ms), 3),
            "hit_ms_median": round(statistics.median(hits_ms), 3),
            "speedup": round(statistics.median(misses_ms) / max(statistics.median(hits_ms), 0.001), 2),
        }
        print(
            f"[{cache_type} single {key}] miss_med={results[key]['miss_ms_median']} ms "
            f"hit_med={results[key]['hit_ms_median']} ms speedup={results[key]['speedup']}x"
        )

    # Warm caches before wrk
    for url in endpoints.values():
        curl_timed(url)

    wrk_analytics = run_wrk(endpoints["analytics"], duration_s=8)
    wrk_by_id = run_wrk(endpoints["vacancy_by_id"], duration_s=8)
    (EVIDENCE_DIR / f"wrk-{cache_type}-analytics.txt").write_text(wrk_analytics["raw"], encoding="utf-8")
    (EVIDENCE_DIR / f"wrk-{cache_type}-by-id.txt").write_text(wrk_by_id["raw"], encoding="utf-8")
    print(
        f"[{cache_type} wrk] analytics={wrk_analytics['requests_per_sec']:.1f} req/s (p99={wrk_analytics['latency_p99']}), "
        f"by_id={wrk_by_id['requests_per_sec']:.1f} req/s (p99={wrk_by_id['latency_p99']})"
    )

    return {
        "curl": results,
        "wrk": {
            "analytics": {k: v for k, v in wrk_analytics.items() if k != "raw"},
            "vacancy_by_id": {k: v for k, v in wrk_by_id.items() if k != "raw"},
        },
    }


def measure_two_instances(cache_type: str, new_salary: str) -> dict:
    db_name = f"shared_{cache_type}"
    p1, f1 = start_instance(INST1_PORT, cache_type, True, db_name, EVIDENCE_DIR / f"inst1-{cache_type}.log")
    p2, f2 = start_instance(INST2_PORT, cache_type, False, db_name, EVIDENCE_DIR / f"inst2-{cache_type}.log")

    try:
        b1 = f"http://127.0.0.1:{INST1_PORT}"
        b2 = f"http://127.0.0.1:{INST2_PORT}"

        # Warmup JIT on both instances, then clear caches and stats
        for b in (b1, b2):
            curl_timed(f"{b}/api/vacancies/analytics")
            curl_timed(f"{b}/api/vacancies/{TARGET_VACANCY_ID}")
        http_json("POST", f"{b1}/api/cache/clear")
        http_json("POST", f"{b2}/api/cache/clear")
        if cache_type == "redis":
            redis_cmd("FLUSHALL")
        http_json("POST", f"{b1}/api/cache/reset-stats")
        http_json("POST", f"{b2}/api/cache/reset-stats")

        # --- Test 1: Cross-instance cache sharing on /api/vacancies/analytics ---
        t1_inst1_first = curl_timed(f"{b1}/api/vacancies/analytics")
        s1_after_1 = http_json("GET", f"{b1}/api/cache/stats")

        t1_inst1_second = curl_timed(f"{b1}/api/vacancies/analytics")
        s1_after_2 = http_json("GET", f"{b1}/api/cache/stats")

        t1_inst2_first = curl_timed(f"{b2}/api/vacancies/analytics")
        s2_after_1 = http_json("GET", f"{b2}/api/cache/stats")

        t1_inst2_second = curl_timed(f"{b2}/api/vacancies/analytics")
        s2_after_2 = http_json("GET", f"{b2}/api/cache/stats")

        # --- Test 2: Single-card cache & @CacheEvict invalidation across 2 instances ---
        card_inst1_before = curl_timed(f"{b1}/api/vacancies/{TARGET_VACANCY_ID}")
        card_inst2_before = curl_timed(f"{b2}/api/vacancies/{TARGET_VACANCY_ID}")
        s1_pre_update = http_json("GET", f"{b1}/api/cache/stats")
        s2_pre_update = http_json("GET", f"{b2}/api/cache/stats")

        redis_snapshot = {}
        if cache_type == "redis":
            keys = sorted(k for k in redis_cmd("KEYS", "vacancy-service::*").splitlines() if k)
            ttls = {k: int(redis_cmd("TTL", k)) for k in keys}
            sample_val = redis_cmd("GET", f"vacancy-service::vacancyById::{TARGET_VACANCY_ID}")
            redis_snapshot = {"keys_before_evict": keys, "ttls_sec": ttls, "sample_vacancy_json": sample_val}

        # Update vacancy on Instance 1 -> triggers @CacheEvict
        updated = http_json(
            "PUT",
            f"{b1}/api/vacancies/{TARGET_VACANCY_ID}",
            {"salary": new_salary},
        )
        redis_exists_after_evict = None
        if cache_type == "redis":
            redis_exists_after_evict = int(redis_cmd("EXISTS", f"vacancy-service::vacancyById::{TARGET_VACANCY_ID}"))
            redis_snapshot["exists_vacancy_key_right_after_put"] = redis_exists_after_evict
            redis_snapshot["keys_right_after_put"] = sorted(
                k for k in redis_cmd("KEYS", "vacancy-service::*").splitlines() if k
            )

        # Read back on Instance 1 and Instance 2
        card_inst1_after = curl_timed(f"{b1}/api/vacancies/{TARGET_VACANCY_ID}")
        card_inst2_after = curl_timed(f"{b2}/api/vacancies/{TARGET_VACANCY_ID}")
        analytics_inst2_after = curl_timed(f"{b2}/api/vacancies/analytics")
        s1_post_update = http_json("GET", f"{b1}/api/cache/stats")
        s2_post_update = http_json("GET", f"{b2}/api/cache/stats")

        result = {
            "cache_type": cache_type,
            "inst1_cache_manager": s1_after_1["cacheManagerClass"],
            "inst2_cache_manager": s2_after_1["cacheManagerClass"],
            "analytics_sharing": {
                "inst1_first_ms": t1_inst1_first["time_ms"],
                "inst1_db_queries_after_first": s1_after_1["dbReads"]["analyticsQueries"],
                "inst1_second_ms": t1_inst1_second["time_ms"],
                "inst1_db_queries_after_second": s1_after_2["dbReads"]["analyticsQueries"],
                "inst2_first_ms": t1_inst2_first["time_ms"],
                "inst2_db_queries_after_first": s2_after_1["dbReads"]["analyticsQueries"],
                "inst2_second_ms": t1_inst2_second["time_ms"],
                "inst2_db_queries_after_second": s2_after_2["dbReads"]["analyticsQueries"],
            },
            "invalidation": {
                "original_salary_inst1": json.loads(card_inst1_before["body"])["salary"],
                "original_salary_inst2": json.loads(card_inst2_before["body"])["salary"],
                "inst1_card_db_before_put": s1_pre_update["dbReads"]["vacancyByIdQueries"],
                "inst2_card_db_before_put": s2_pre_update["dbReads"]["vacancyByIdQueries"],
                "updated_salary_sent_to_inst1": updated["salary"],
                "salary_read_on_inst1_after_put": json.loads(card_inst1_after["body"])["salary"],
                "salary_read_on_inst2_after_put": json.loads(card_inst2_after["body"])["salary"],
                "inst1_card_db_after_put": s1_post_update["dbReads"]["vacancyByIdQueries"],
                "inst2_card_db_after_put": s2_post_update["dbReads"]["vacancyByIdQueries"],
                "inst2_analytics_avg_before_put": json.loads(t1_inst2_first["body"])["averageSalaryRub"],
                "inst2_analytics_avg_after_put": json.loads(analytics_inst2_after["body"])["averageSalaryRub"],
            },
        }
        if redis_snapshot:
            result["redis_inspection"] = redis_snapshot
            (EVIDENCE_DIR / "redis-keys.txt").write_text(
                json.dumps(redis_snapshot, ensure_ascii=False, indent=2),
                encoding="utf-8",
            )
        print(f"\n=== TWO INSTANCES ({cache_type}) ===")
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return result
    finally:
        stop_proc(p2, f2)
        stop_proc(p1, f1)


def main() -> int:
    EVIDENCE_DIR.mkdir(parents=True, exist_ok=True)
    if not JAR_PATH.exists():
        print(f"Missing JAR: {JAR_PATH}", file=sys.stderr)
        return 1

    redis_log = open(EVIDENCE_DIR / "redis.log", "w", encoding="utf-8")
    redis_proc = subprocess.Popen(
        [
            REDIS_SERVER,
            "--bind",
            "127.0.0.1",
            "--port",
            str(REDIS_PORT),
            "--save",
            "",
            "--appendonly",
            "no",
        ],
        stdout=redis_log,
        stderr=subprocess.STDOUT,
    )

    try:
        wait_redis(REDIS_PORT)
        redis_ver = subprocess.run([REDIS_SERVER, "--version"], capture_output=True, text=True).stdout.strip()

        single_results = {}
        for cache_type in ("none", "caffeine", "redis"):
            if cache_type == "redis":
                redis_cmd("FLUSHALL")
            p, f = start_instance(
                INST1_PORT,
                cache_type,
                True,
                f"single_{cache_type}",
                EVIDENCE_DIR / f"single-{cache_type}.log",
            )
            try:
                single_results[cache_type] = measure_miss_vs_hit(INST1_PORT, cache_type, trials=5)
            finally:
                stop_proc(p, f)

        two_caffeine = measure_two_instances("caffeine", "от 390 000 ₽")
        two_redis = measure_two_instances("redis", "от 410 000 ₽")

        report = {
            "seed_count": SEED_COUNT,
            "redis_version": redis_ver,
            "single_instance": single_results,
            "two_instances": {
                "caffeine": two_caffeine,
                "redis": two_redis,
            },
        }
        (EVIDENCE_DIR / "cache-metrics.json").write_text(
            json.dumps(report, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )
        return 0
    finally:
        redis_proc.terminate()
        try:
            redis_proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            redis_proc.kill()
        redis_log.close()


if __name__ == "__main__":
    raise SystemExit(main())
