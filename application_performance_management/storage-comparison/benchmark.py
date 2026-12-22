#!/usr/bin/env python3
"""Run reproducible PostgreSQL 17 (JPA) vs MongoDB 8 (Spring Data MongoDB) benchmarks."""

from __future__ import annotations

import http.client
import json
import os
import re
import shutil
import statistics
import subprocess
import sys
import tempfile
import time
import urllib.parse
import urllib.request
from datetime import date, timedelta
from pathlib import Path

ROOT = Path(__file__).resolve().parent
JAR_PATH = ROOT / "target" / "storage-comparison-1.0.0.jar"
EVIDENCE_DIR = ROOT / "evidence"

APP_PORT = 18098
PG_PORT = 15432
MONGO_PORT = 27018
PG_DB = "vacancies_bench"
PG_USER = "bench"
PG_PASS = "bench"

REF_DATE = date(2026, 12, 22)
WEEK_FROM = REF_DATE - timedelta(days=6)  # 7-day inclusive window

CITIES = [
    "Москва",
    "Санкт-Петербург",
    "Казань",
    "Екатеринбург",
    "Новосибирск",
    "Нижний Новгород",
    "Самара",
    "Краснодар",
]
INDUSTRIES = ["FinTech", "E-Commerce", "Cloud", "Telecom", "Enterprise", "Gaming"]
EMP_RANGES = ["50-200", "200-500", "500-1000", "1000+"]
GRADES = ["Junior", "Middle", "Senior", "Lead"]
ALL_SKILLS = [
    "Java",
    "Spring Boot",
    "PostgreSQL",
    "MongoDB",
    "Redis",
    "Kafka",
    "Docker",
    "Kubernetes",
    "SQL",
    "Hibernate",
    "Linux",
    "Micrometer",
    "Prometheus",
    "WebSocket",
    "JUnit",
]


def resolve_java() -> str:
    if os.environ.get("JAVA_HOME"):
        candidate = Path(os.environ["JAVA_HOME"]) / "bin" / "java"
        if candidate.exists():
            return str(candidate.resolve())
    for p in sorted((Path.home() / ".local/share/mise/installs/java").glob("*/bin/java")):
        if p.is_file():
            return str(p.resolve())
    found = shutil.which("java")
    if found and "shims" not in found:
        return str(Path(found).resolve())
    raise RuntimeError("Java 21 not found")


def resolve_pg_dir() -> Path:
    candidates = [
        Path("/home/linuxbrew/.linuxbrew/opt/postgresql@17"),
        Path("/usr/lib/postgresql/17"),
        Path("/usr/lib/postgresql/16"),
    ]
    for c in candidates:
        if (c / "bin" / "postgres").exists():
            return c
    pg = shutil.which("postgres")
    if pg:
        return Path(pg).resolve().parent.parent
    raise RuntimeError("PostgreSQL binaries not found")


def resolve_mongod() -> Path:
    candidates = [
        Path.home() / ".local/opt/mongodb/bin/mongod",
        Path("/usr/bin/mongod"),
        Path("/home/linuxbrew/.linuxbrew/bin/mongod"),
    ]
    for c in candidates:
        if c.exists():
            return c
    found = shutil.which("mongod")
    if found:
        return Path(found)
    raise RuntimeError("mongod binary not found")


def resolve_wrk() -> str:
    found = shutil.which("wrk")
    if found:
        return found
    brew_wrk = Path("/home/linuxbrew/.linuxbrew/bin/wrk")
    if brew_wrk.exists():
        return str(brew_wrk)
    raise RuntimeError("wrk not found")


JAVA_BIN = resolve_java()
PG_DIR = resolve_pg_dir()
MONGOD_BIN = resolve_mongod()
WRK_BIN = resolve_wrk()


def pg_env() -> dict[str, str]:
    env = os.environ.copy()
    lib_dirs = [str(PG_DIR / "lib" / "postgresql"), str(PG_DIR / "lib"), "/home/linuxbrew/.linuxbrew/lib"]
    existing = env.get("LD_LIBRARY_PATH", "")
    env["LD_LIBRARY_PATH"] = ":".join(lib_dirs + ([existing] if existing else []))
    env["PGPASSWORD"] = PG_PASS
    return env


def build_vacancy(idx: int, prefix: str = "vac") -> dict:
    comp_idx = idx % 80
    comp_name = "FinTech Lab" if comp_idx == 0 else f"Company-{comp_idx:02d}"
    city = CITIES[idx % len(CITIES)]
    published = REF_DATE - timedelta(days=idx % 90)
    base_salary = 150_000 + (idx % 16) * 15_000
    skills = [ALL_SKILLS[(idx + offset * 3) % len(ALL_SKILLS)] for offset in range(5)]
    # Preserve unique skill order
    dedup_skills = list(dict.fromkeys(skills))
    extras = {"source": "career.habr.com", "englishLevel": "B2" if idx % 2 == 0 else "B1"}
    if idx % 3 == 0:
        extras["relocation"] = "available"
    if idx % 5 == 0:
        extras["signOnBonus"] = "100000 RUB"
    return {
        "id": f"{prefix}-{idx:06d}",
        "url": f"https://career.habr.com/vacancies/{1000000000 + idx}",
        "title": f"{GRADES[idx % len(GRADES)]} Java Engineer #{idx}",
        "company": {
            "name": comp_name,
            "industry": INDUSTRIES[comp_idx % len(INDUSTRIES)],
            "employeeRange": EMP_RANGES[comp_idx % len(EMP_RANGES)],
        },
        "city": city,
        "salary": {
            "raw": f"от {base_salary:,} до {base_salary + 60_000:,} ₽".replace(",", " "),
            "minRub": base_salary,
            "maxRub": base_salary + 60_000,
            "currency": "RUB",
        },
        "skills": dedup_skills,
        "remoteAllowed": idx % 2 == 0,
        "grade": GRADES[idx % len(GRADES)],
        "publishedAt": published.isoformat(),
        "extraAttributes": extras,
    }


def pct(sorted_vals: list[float], p: float) -> float:
    if not sorted_vals:
        return 0.0
    rank = int(round((p / 100.0) * (len(sorted_vals) - 1)))
    rank = max(0, min(rank, len(sorted_vals) - 1))
    return round(sorted_vals[rank], 3)


def summarize_latencies(samples_ms: list[float], total_items: int | None = None) -> dict:
    s = sorted(samples_ms)
    total_sec = sum(samples_ms) / 1000.0
    items = total_items if total_items is not None else len(samples_ms)
    return {
        "count": len(samples_ms),
        "min_ms": round(s[0], 3),
        "p50_ms": pct(s, 50),
        "p95_ms": pct(s, 95),
        "p99_ms": pct(s, 99),
        "max_ms": round(s[-1], 3),
        "mean_ms": round(statistics.mean(s), 3),
        "throughput_per_sec": round(items / total_sec, 1) if total_sec > 0 else 0.0,
    }


class KeepAliveClient:
    def __init__(self, host: str, port: int) -> None:
        self.host = host
        self.port = port
        self.conn = http.client.HTTPConnection(host, port, timeout=60)

    def request(self, method: str, path: str, body_bytes: bytes | None = None) -> tuple[int, bytes, float]:
        headers = {"Connection": "keep-alive"}
        if body_bytes is not None:
            headers["Content-Type"] = "application/json"
        t0 = time.perf_counter()
        self.conn.request(method, path, body=body_bytes, headers=headers)
        resp = self.conn.getresponse()
        data = resp.read()
        elapsed_ms = (time.perf_counter() - t0) * 1000.0
        return resp.status, data, elapsed_ms

    def close(self) -> None:
        self.conn.close()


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
    raise RuntimeError(f"Service failed health check at {url}")


def run_wrk(url: str, duration_s: int = 8, threads: int = 4, connections: int = 16, lua_script: Path | None = None) -> dict:
    cmd = [WRK_BIN, f"-t{threads}", f"-c{connections}", f"-d{duration_s}s", "--latency"]
    if lua_script is not None:
        cmd.extend(["-s", str(lua_script)])
    cmd.append(url)
    proc = subprocess.run(cmd, capture_output=True, text=True, check=True)
    out = proc.stdout
    rps_m = re.search(r"Requests/sec:\s+([\d.]+)", out)
    avg_m = re.search(r"Latency\s+([\d.]+\w+)", out)
    p50_m = re.search(r"50%\s+([\d.]+\w+)", out)
    p99_m = re.search(r"99%\s+([\d.]+\w+)", out)
    err_m = re.search(r"Non-2xx or 3xx responses:\s+(\d+)", out)
    return {
        "requests_per_sec": float(rps_m.group(1)) if rps_m else 0.0,
        "latency_avg": avg_m.group(1) if avg_m else "",
        "latency_p50": p50_m.group(1) if p50_m else "",
        "latency_p99": p99_m.group(1) if p99_m else "",
        "non_2xx": int(err_m.group(1)) if err_m else 0,
        "raw": out,
    }


def run_psql(sql: str) -> str:
    proc = subprocess.run(
        [
            str(PG_DIR / "bin" / "psql"),
            "-h",
            "127.0.0.1",
            "-p",
            str(PG_PORT),
            "-U",
            PG_USER,
            "-d",
            PG_DB,
            "-X",
            "-v",
            "ON_ERROR_STOP=1",
            "-c",
            sql,
        ],
        env=pg_env(),
        capture_output=True,
        text=True,
        check=True,
    )
    return proc.stdout


def start_postgres(tmp_dir: Path) -> Path:
    pgdata = tmp_dir / "pgdata"
    pwfile = tmp_dir / "pgpass"
    pwfile.write_text(f"{PG_PASS}\n", encoding="utf-8")
    env = pg_env()
    initdb_cmd = [
        str(PG_DIR / "bin" / "initdb"),
        "-D",
        str(pgdata),
        "-U",
        PG_USER,
        "--auth=scram-sha-256",
        f"--pwfile={pwfile}",
        "-E",
        "UTF8",
        "--no-locale",
    ]
    share_dir = PG_DIR / "share" / "postgresql"
    if (share_dir / "postgres.bki").exists():
        initdb_cmd.extend(["-L", str(share_dir)])
    subprocess.run(
        initdb_cmd,
        env=env,
        capture_output=True,
        text=True,
        check=True,
    )
    subprocess.run(
        [
            str(PG_DIR / "bin" / "pg_ctl"),
            "-D",
            str(pgdata),
            "-l",
            str(tmp_dir / "postgres.log"),
            "-o",
            f"-h 127.0.0.1 -p {PG_PORT} -k {tmp_dir}",
            "start",
        ],
        env=env,
        capture_output=True,
        text=True,
        check=True,
    )
    subprocess.run(
        [
            str(PG_DIR / "bin" / "createdb"),
            "-h",
            "127.0.0.1",
            "-p",
            str(PG_PORT),
            "-U",
            PG_USER,
            PG_DB,
        ],
        env=env,
        capture_output=True,
        text=True,
        check=True,
    )
    return pgdata


def stop_postgres(pgdata: Path) -> None:
    subprocess.run(
        [str(PG_DIR / "bin" / "pg_ctl"), "-D", str(pgdata), "-m", "fast", "stop"],
        env=pg_env(),
        capture_output=True,
        text=True,
    )


def start_mongo(tmp_dir: Path) -> subprocess.Popen:
    mdata = tmp_dir / "mongodata"
    mdata.mkdir()
    mlog = tmp_dir / "mongod.log"
    proc = subprocess.Popen(
        [
            str(MONGOD_BIN),
            "--dbpath",
            str(mdata),
            "--bind_ip",
            "127.0.0.1",
            "--port",
            str(MONGO_PORT),
            "--logpath",
            str(mlog),
        ],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    deadline = time.monotonic() + 25.0
    while time.monotonic() < deadline:
        try:
            import socket

            with socket.create_connection(("127.0.0.1", MONGO_PORT), timeout=1):
                return proc
        except OSError:
            time.sleep(0.2)
    raise RuntimeError("mongod did not start in time")


def main() -> int:
    EVIDENCE_DIR.mkdir(parents=True, exist_ok=True)
    if not JAR_PATH.exists():
        print(f"Missing JAR: {JAR_PATH}", file=sys.stderr)
        return 1

    tmp_dir = Path(tempfile.mkdtemp(prefix="apm_storage_bench_"))
    pgdata: Path | None = None
    mongo_proc: subprocess.Popen | None = None
    app_proc: subprocess.Popen | None = None
    app_log = open(tmp_dir / "app.log", "w", encoding="utf-8")

    try:
        print("Starting PostgreSQL 17 and MongoDB 8...")
        pgdata = start_postgres(tmp_dir)
        mongo_proc = start_mongo(tmp_dir)

        pg_version = subprocess.run(
            [str(PG_DIR / "bin" / "postgres"), "--version"], env=pg_env(), capture_output=True, text=True
        ).stdout.strip()
        mongo_version = subprocess.run(
            [str(MONGOD_BIN), "--version"], capture_output=True, text=True
        ).stdout.splitlines()[0].strip()
        print("DB versions:", pg_version, "|", mongo_version)

        app_proc = subprocess.Popen(
            [
                JAVA_BIN,
                "-Xms256m",
                "-Xmx512m",
                "-jar",
                str(JAR_PATH),
                f"--server.port={APP_PORT}",
                f"--PG_PORT={PG_PORT}",
                f"--MONGO_PORT={MONGO_PORT}",
            ],
            cwd=str(ROOT),
            stdout=app_log,
            stderr=subprocess.STDOUT,
        )
        wait_health(APP_PORT)
        client = KeepAliveClient("127.0.0.1", APP_PORT)

        engines = ["postgres", "mongo"]
        results: dict[str, dict] = {e: {} for e in engines}

        # --- Warmup ---
        print("Warming up JIT and connection pools...")
        warmup_batch = json.dumps([build_vacancy(i, prefix="warm") for i in range(500)]).encode("utf-8")
        for engine in engines:
            st, _, _ = client.request("DELETE", f"/api/storage/{engine}/vacancies")
            assert st == 204
            st, _, _ = client.request("POST", f"/api/storage/{engine}/vacancies/batch", warmup_batch)
            assert st == 201
            for i in range(30):
                st, _, _ = client.request("GET", f"/api/storage/{engine}/vacancies/warm-{i:06d}")
                assert st == 200
            for _ in range(10):
                city_q = urllib.parse.quote("Москва")
                st, _, _ = client.request(
                    "GET",
                    f"/api/storage/{engine}/vacancies?city={city_q}&from={WEEK_FROM.isoformat()}&to={REF_DATE.isoformat()}",
                )
                assert st == 200
            st, _, _ = client.request("DELETE", f"/api/storage/{engine}/vacancies")
            assert st == 204

        # --- 1) Single-record insert (200 records) ---
        print("Benchmark 1: Single-record INSERT (200 sequential)...")
        single_payloads = [json.dumps(build_vacancy(i, prefix="sng")).encode("utf-8") for i in range(200)]
        for engine in engines:
            st, _, _ = client.request("DELETE", f"/api/storage/{engine}/vacancies")
            assert st == 204
            samples = []
            for payload in single_payloads:
                st, _, ms = client.request("POST", f"/api/storage/{engine}/vacancies", payload)
                assert st == 201, f"{engine} insertOne failed with {st}"
                samples.append(ms)
            results[engine]["insert_one"] = summarize_latencies(samples)
            print(f"  [{engine}] insert_one: p50={results[engine]['insert_one']['p50_ms']}ms "
                  f"p95={results[engine]['insert_one']['p95_ms']}ms rps={results[engine]['insert_one']['throughput_per_sec']}")

        # --- 2) Batch insert: 100 records x 10 trials ---
        print("Benchmark 2a: Batch INSERT (100 records x 10 batches)...")
        batches_100 = [
            json.dumps([build_vacancy(b * 100 + i, prefix="b100") for i in range(100)]).encode("utf-8")
            for b in range(10)
        ]
        for engine in engines:
            st, _, _ = client.request("DELETE", f"/api/storage/{engine}/vacancies")
            assert st == 204
            samples = []
            for payload in batches_100:
                st, _, ms = client.request("POST", f"/api/storage/{engine}/vacancies/batch", payload)
                assert st == 201
                samples.append(ms)
            results[engine]["insert_batch_100"] = summarize_latencies(samples, total_items=1000)
            print(f"  [{engine}] batch_100: p50={results[engine]['insert_batch_100']['p50_ms']}ms "
                  f"rec/s={results[engine]['insert_batch_100']['throughput_per_sec']}")

        # --- 2b) Batch insert: 1,000 records x 10 trials (= 10,000 dataset for read tests) ---
        print("Benchmark 2b: Batch INSERT (1,000 records x 10 batches = 10,000 rows)...")
        batches_1000 = [
            json.dumps([build_vacancy(b * 1000 + i, prefix="vac") for i in range(1000)]).encode("utf-8")
            for b in range(10)
        ]
        for engine in engines:
            st, _, _ = client.request("DELETE", f"/api/storage/{engine}/vacancies")
            assert st == 204
            samples = []
            for payload in batches_1000:
                st, _, ms = client.request("POST", f"/api/storage/{engine}/vacancies/batch", payload)
                assert st == 201
                samples.append(ms)
            results[engine]["insert_batch_1000"] = summarize_latencies(samples, total_items=10000)
            st, data, _ = client.request("GET", f"/api/storage/{engine}/stats")
            assert st == 200
            results[engine]["dataset_stats"] = json.loads(data.decode("utf-8"))
            print(f"  [{engine}] batch_1000: p50={results[engine]['insert_batch_1000']['p50_ms']}ms "
                  f"rec/s={results[engine]['insert_batch_1000']['throughput_per_sec']} stats={results[engine]['dataset_stats']}")

        # Refresh PostgreSQL planner statistics after bulk load
        run_psql("ANALYZE companies; ANALYZE pg_vacancies; ANALYZE pg_vacancy_skills;")

        # --- 3) Read by key (300 sequential + wrk cycling 1,000 keys) ---
        print("Benchmark 3: Read single record by primary key (10,000 dataset)...")
        sample_ids = [f"vac-{(i * 31) % 10000:06d}" for i in range(300)]
        for engine in engines:
            samples = []
            for vid in sample_ids:
                st, data, ms = client.request("GET", f"/api/storage/{engine}/vacancies/{vid}")
                assert st == 200
                samples.append(ms)
            results[engine]["read_by_id_seq"] = summarize_latencies(samples)

            lua_path = tmp_dir / f"by_id_{engine}.lua"
            lua_path.write_text(
                f"""
local counter = 0
request = function()
  counter = (counter + 1) % 1000
  local id = string.format("vac-%06d", counter * 9)
  return wrk.format("GET", "/api/storage/{engine}/vacancies/" .. id)
end
""",
                encoding="utf-8",
            )
            wrk_res = run_wrk(f"http://127.0.0.1:{APP_PORT}", duration_s=8, lua_script=lua_path)
            (EVIDENCE_DIR / f"wrk-{engine}-by-id.txt").write_text(wrk_res["raw"], encoding="utf-8")
            results[engine]["read_by_id_wrk"] = {k: v for k, v in wrk_res.items() if k != "raw"}
            print(f"  [{engine}] by_id: seq p50={results[engine]['read_by_id_seq']['p50_ms']}ms | "
                  f"wrk={wrk_res['requests_per_sec']} req/s (p99={wrk_res['latency_p99']})")

        # --- 4) Filtered list: City + Last 7 days ---
        print("Benchmark 4: Filtered list (city=Москва, last 7 days)...")
        city_q = urllib.parse.quote("Москва")
        city_path_tpl = "/api/storage/{engine}/vacancies?city=" + city_q + f"&from={WEEK_FROM.isoformat()}&to={REF_DATE.isoformat()}"
        city_counts = {}
        for engine in engines:
            path = city_path_tpl.format(engine=engine)
            samples = []
            returned_len = 0
            for _ in range(60):
                st, data, ms = client.request("GET", path)
                assert st == 200
                returned_len = len(json.loads(data.decode("utf-8")))
                samples.append(ms)
            city_counts[engine] = returned_len
            results[engine]["filter_city_week_seq"] = {
                **summarize_latencies(samples),
                "matched_records": returned_len,
            }
            wrk_res = run_wrk(f"http://127.0.0.1:{APP_PORT}{path}", duration_s=8)
            (EVIDENCE_DIR / f"wrk-{engine}-city-week.txt").write_text(wrk_res["raw"], encoding="utf-8")
            results[engine]["filter_city_week_wrk"] = {k: v for k, v in wrk_res.items() if k != "raw"}
            print(f"  [{engine}] city+week ({returned_len} rows): seq p50={results[engine]['filter_city_week_seq']['p50_ms']}ms | "
                  f"wrk={wrk_res['requests_per_sec']} req/s (p99={wrk_res['latency_p99']})")
        assert city_counts["postgres"] == city_counts["mongo"], f"Mismatch city+week counts: {city_counts}"

        # --- 5) Filtered list: Skill + Last 7 days (JOIN + EXISTS vs multikey array index) ---
        print("Benchmark 5: Filtered list (skill=Redis, last 7 days)...")
        skill_path_tpl = f"/api/storage/{{engine}}/vacancies/by-skill?skill=Redis&from={WEEK_FROM.isoformat()}&to={REF_DATE.isoformat()}"
        skill_counts = {}
        for engine in engines:
            path = skill_path_tpl.format(engine=engine)
            samples = []
            returned_len = 0
            for _ in range(60):
                st, data, ms = client.request("GET", path)
                assert st == 200
                returned_len = len(json.loads(data.decode("utf-8")))
                samples.append(ms)
            skill_counts[engine] = returned_len
            results[engine]["filter_skill_week_seq"] = {
                **summarize_latencies(samples),
                "matched_records": returned_len,
            }
            wrk_res = run_wrk(f"http://127.0.0.1:{APP_PORT}{path}", duration_s=8)
            (EVIDENCE_DIR / f"wrk-{engine}-skill-week.txt").write_text(wrk_res["raw"], encoding="utf-8")
            results[engine]["filter_skill_week_wrk"] = {k: v for k, v in wrk_res.items() if k != "raw"}
            print(f"  [{engine}] skill+week ({returned_len} rows): seq p50={results[engine]['filter_skill_week_seq']['p50_ms']}ms | "
                  f"wrk={wrk_res['requests_per_sec']} req/s (p99={wrk_res['latency_p99']})")
        assert skill_counts["postgres"] == skill_counts["mongo"], f"Mismatch skill+week counts: {skill_counts}"

        # --- 6) Relational-strength check: Update Company Industry (1 row vs ~125 embedded docs) ---
        print("Benchmark 6: Update company industry (20 companies)...")
        for engine in engines:
            samples = []
            modified_counts = []
            for c_idx in range(1, 21):
                comp = f"Company-{c_idx:02d}"
                payload = json.dumps({"industry": f"UpdatedIndustry-{c_idx}"}).encode("utf-8")
                st, data, ms = client.request("PUT", f"/api/storage/{engine}/companies/{comp}/industry", payload)
                assert st == 200
                resp_obj = json.loads(data.decode("utf-8"))
                samples.append(ms)
                modified_counts.append(resp_obj["modifiedRecords"])
            results[engine]["update_company"] = {
                **summarize_latencies(samples),
                "modified_records_per_update": modified_counts[0],
            }
            print(f"  [{engine}] update_company: p50={results[engine]['update_company']['p50_ms']}ms "
                  f"modified_per_call={modified_counts[0]}")

        # --- 7) Capture real EXPLAIN ANALYZE (PostgreSQL) and executionStats (MongoDB) ---
        print("Capturing PostgreSQL EXPLAIN ANALYZE and MongoDB explain(executionStats)...")
        pg_plans = {
            "by_id": run_psql(
                "EXPLAIN (ANALYZE, BUFFERS) "
                "SELECT v.id, v.title, c.name, s.skill "
                "FROM pg_vacancies v "
                "JOIN companies c ON c.id = v.company_id "
                "LEFT JOIN pg_vacancy_skills s ON s.vacancy_id = v.id "
                "WHERE v.id = 'vac-000100';"
            ),
            "city_and_week": run_psql(
                "EXPLAIN (ANALYZE, BUFFERS) "
                "SELECT DISTINCT v.id, v.published_at, c.name, s.skill "
                "FROM pg_vacancies v "
                "JOIN companies c ON c.id = v.company_id "
                "LEFT JOIN pg_vacancy_skills s ON s.vacancy_id = v.id "
                f"WHERE v.city = 'Москва' AND v.published_at >= '{WEEK_FROM.isoformat()}' AND v.published_at <= '{REF_DATE.isoformat()}' "
                "ORDER BY v.published_at DESC, v.id ASC;"
            ),
            "skill_and_week": run_psql(
                "EXPLAIN (ANALYZE, BUFFERS) "
                "SELECT DISTINCT v.id, v.published_at, c.name, s.skill "
                "FROM pg_vacancies v "
                "JOIN companies c ON c.id = v.company_id "
                "LEFT JOIN pg_vacancy_skills s ON s.vacancy_id = v.id "
                f"WHERE v.published_at >= '{WEEK_FROM.isoformat()}' AND v.published_at <= '{REF_DATE.isoformat()}' "
                "AND EXISTS (SELECT 1 FROM pg_vacancy_skills s2 WHERE s2.vacancy_id = v.id AND s2.skill = 'Redis') "
                "ORDER BY v.published_at DESC, v.id ASC;"
            ),
            "table_sizes": run_psql(
                "SELECT relname AS table_name, "
                "pg_size_pretty(pg_relation_size(relid)) AS data_size, "
                "pg_size_pretty(pg_indexes_size(relid)) AS index_size, "
                "pg_size_pretty(pg_total_relation_size(relid)) AS total_size "
                "FROM pg_catalog.pg_statio_user_tables ORDER BY pg_total_relation_size(relid) DESC;"
            ),
        }
        (EVIDENCE_DIR / "postgres-explain.txt").write_text(
            "\n\n".join(f"=== {k} ===\n{v}" for k, v in pg_plans.items()),
            encoding="utf-8",
        )

        st, explain_raw, _ = client.request(
            "GET",
            f"/api/storage/mongo/explain?sampleId=vac-000100&city={city_q}&skill=Redis&from={WEEK_FROM.isoformat()}&to={REF_DATE.isoformat()}",
        )
        assert st == 200
        mongo_explain = json.loads(explain_raw.decode("utf-8"))
        (EVIDENCE_DIR / "mongo-explain.json").write_text(
            json.dumps(mongo_explain, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )

        client.close()

        summary = {
            "versions": {
                "postgres": pg_version,
                "mongo": mongo_version,
            },
            "window": {
                "from": WEEK_FROM.isoformat(),
                "to": REF_DATE.isoformat(),
            },
            "results": results,
        }
        (EVIDENCE_DIR / "storage-metrics.json").write_text(
            json.dumps(summary, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )
        print("All benchmarks completed successfully.")
        return 0
    finally:
        if app_proc is not None:
            app_proc.terminate()
            try:
                app_proc.wait(timeout=8)
            except subprocess.TimeoutExpired:
                app_proc.kill()
        app_log.close()
        if mongo_proc is not None:
            mongo_proc.terminate()
            try:
                mongo_proc.wait(timeout=8)
            except subprocess.TimeoutExpired:
                mongo_proc.kill()
        if pgdata is not None:
            stop_postgres(pgdata)
        shutil.rmtree(tmp_dir, ignore_errors=True)


if __name__ == "__main__":
    raise SystemExit(main())
