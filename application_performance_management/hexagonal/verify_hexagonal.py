#!/usr/bin/env python3
"""Collect Hexagonal Architecture verification evidence: pure unit tests, import audit, live adapters."""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import time
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SERVICE_DIR = ROOT.parent / "vacancy-service"
DOMAIN_DIR = SERVICE_DIR / "src" / "main" / "java" / "edu" / "study" / "apm" / "vacancies" / "domain"
JAR_PATH = SERVICE_DIR / "target" / "vacancy-service-1.0.0.jar"
EVIDENCE_DIR = ROOT / "evidence"
PORT = 18095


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


def resolve_mvn_bin() -> str:
    for path in sorted((Path.home() / ".local/share/mise/installs/maven").glob("*/*/bin/mvn")):
        return str(path.resolve())
    found = shutil.which("mvn")
    if found:
        return found
    raise RuntimeError("Maven not found in PATH")


JAVA_BIN = resolve_java_bin()
JAVA_HOME = str(Path(JAVA_BIN).resolve().parent.parent)
MVN_BIN = resolve_mvn_bin()


def wait_health(port: int, timeout_s: float = 40.0) -> None:
    url = f"http://127.0.0.1:{port}/actuator/health"
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        try:
            with urllib.request.urlopen(url, timeout=2) as resp:
                if resp.status == 200:
                    return
        except Exception:
            time.sleep(0.3)
    raise RuntimeError(f"Service did not start on port {port}")


def http_json(method: str, url: str) -> dict | list:
    req = urllib.request.Request(url, method=method)
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read().decode("utf-8"))


def audit_domain_imports() -> dict:
    files_report = []
    violations = []
    for path in sorted(DOMAIN_DIR.rglob("*.java")):
        rel = str(path.relative_to(SERVICE_DIR))
        imports = []
        for line in path.read_text(encoding="utf-8").splitlines():
            trimmed = line.strip()
            if trimmed.startswith("import "):
                imp = trimmed[len("import "):].replace("static ", "").rstrip(";").strip()
                imports.append(imp)
                if not (imp.startswith("java.") or imp.startswith("edu.study.apm.vacancies.domain.")):
                    violations.append({"file": rel, "import": imp})
        files_report.append({"file": rel, "imports": imports})
    return {"checked_files": len(files_report), "violations": violations, "files": files_report}


def parse_surefire_reports(pattern: str) -> list[dict]:
    reports_dir = SERVICE_DIR / "target" / "surefire-reports"
    parsed = []
    for xml_path in sorted(reports_dir.glob(pattern)):
        tree = ET.parse(xml_path)
        suite = tree.getroot()
        parsed.append(
            {
                "name": suite.attrib["name"],
                "tests": int(suite.attrib["tests"]),
                "failures": int(suite.attrib["failures"]),
                "errors": int(suite.attrib["errors"]),
                "time_sec": float(suite.attrib["time"]),
            }
        )
    return parsed


def main() -> int:
    EVIDENCE_DIR.mkdir(parents=True, exist_ok=True)
    env = os.environ.copy()
    env.pop("M2_HOME", None)
    env.pop("MAVEN_HOME", None)
    env["JAVA_HOME"] = JAVA_HOME
    env["PATH"] = f"{JAVA_HOME}/bin:{Path(MVN_BIN).parent}:" + env.get("PATH", "")

    # 1) Pure domain import audit
    audit = audit_domain_imports()
    assert not audit["violations"], f"Found forbidden imports: {audit['violations']}"
    (EVIDENCE_DIR / "domain-imports-audit.json").write_text(
        json.dumps(audit, ensure_ascii=False, indent=2), encoding="utf-8"
    )

    # 2) Run pure domain tests WITHOUT Spring
    pure_cmd = [MVN_BIN, "-B", "test", "-Dtest=SalaryParserTest,VacancyAnalyticsCoreTest,DomainPurityTest"]
    pure_proc = subprocess.run(pure_cmd, cwd=str(SERVICE_DIR), env=env, capture_output=True, text=True, check=True)
    (EVIDENCE_DIR / "pure-domain-tests.log").write_text(pure_proc.stdout, encoding="utf-8")
    pure_suites = parse_surefire_reports("TEST-edu.study.apm.vacancies.domain.*.xml")

    # 3) Run full test suite (domain + Spring adapter integration tests)
    all_proc = subprocess.run([MVN_BIN, "-B", "test"], cwd=str(SERVICE_DIR), env=env, capture_output=True, text=True, check=True)
    (EVIDENCE_DIR / "all-tests.log").write_text(all_proc.stdout, encoding="utf-8")
    all_suites = parse_surefire_reports("TEST-edu.study.apm.vacancies.*.xml")

    # 4) Live adapter combination runs
    log_fh = open(EVIDENCE_DIR / "hexagonal-service.log", "w", encoding="utf-8")
    proc = subprocess.Popen(
        [
            JAVA_BIN,
            "-jar",
            str(JAR_PATH),
            f"--server.port={PORT}",
            "--vacancy.seed.count=20",
        ],
        cwd=str(SERVICE_DIR),
        stdout=log_fh,
        stderr=subprocess.STDOUT,
    )
    try:
        wait_health(PORT)
        base = f"http://127.0.0.1:{PORT}"
        runs = {
            "file_to_rest": http_json("POST", f"{base}/api/hexagonal/analyze?source=file&output=rest"),
            "file_to_db": http_json("POST", f"{base}/api/hexagonal/analyze?source=file&output=db"),
            "rest_to_rest": http_json("POST", f"{base}/api/hexagonal/analyze?source=rest&output=rest"),
            "db_to_db": http_json("POST", f"{base}/api/hexagonal/analyze?source=db&output=db"),
            "saved_db_reports": http_json("GET", f"{base}/api/hexagonal/reports"),
        }
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=8)
        except subprocess.TimeoutExpired:
            proc.kill()
        log_fh.close()

    summary = {
        "domain_purity_audit": {
            "checked_files": audit["checked_files"],
            "violations_count": len(audit["violations"]),
        },
        "pure_domain_suites": pure_suites,
        "all_suites": all_suites,
        "live_adapter_runs": runs,
    }
    (EVIDENCE_DIR / "hexagonal-evidence.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(json.dumps(summary["pure_domain_suites"], indent=2))
    print(json.dumps(summary["all_suites"], indent=2))
    print("Saved DB reports count:", len(runs["saved_db_reports"]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
