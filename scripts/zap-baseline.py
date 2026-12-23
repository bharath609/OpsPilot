#!/usr/bin/env python3
"""Run an OWASP ZAP baseline scan against a running OpsPilot instance.

The baseline scan is passive: it spiders the unauthenticated surface, records the
HTTP responses, and applies ZAP's baseline rule set (security headers, cookie
flags, TLS, information disclosure, clickjacking, and a small set of active
checks). It does not log in and does not test the API's authenticated surface.

Defaults to the compose edge proxy so the scan runs against the same TLS and
limit configuration that the edge drill verifies:

    python scripts/zap-baseline.py

Point it at the public demo instead with:

    python scripts/zap-baseline.py --target https://opspilot-demo.tailbe4724.ts.net

Exit codes: 0 no high-risk findings, 1 high-risk findings or a failed scan,
2 the environment is not ready (Docker missing, target unreachable).
"""

from __future__ import annotations

import argparse
import json
import shutil
import ssl
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REPORT_DIR = ROOT / "docs" / "evidence" / "zap"
IMAGE = "zaproxy/zap-stable:2.16.0"
DEFAULT_TARGET = "https://host.docker.internal:8443"
RISK_NAMES = {0: "informational", 1: "low", 2: "medium", 3: "high"}


def run(command: list[str], timeout: float = 900) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        command,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
    )


def tail(text: str, lines: int = 25) -> str:
    return "\n".join((text or "").strip().splitlines()[-lines:])


def reachable(target: str) -> tuple[bool, str]:
    # The container reaches the host as host.docker.internal; this preflight runs
    # on the host, where the same listener is 127.0.0.1.
    target = target.replace("host.docker.internal", "127.0.0.1")
    context = ssl.create_default_context()
    context.check_hostname = False
    context.verify_mode = ssl.CERT_NONE
    request = urllib.request.Request(
        target, headers={"User-Agent": "opspilot-zap-preflight"}
    )
    try:
        with urllib.request.urlopen(request, timeout=20, context=context) as response:
            return True, f"{response.status} {response.reason}"
    except urllib.error.HTTPError as error:
        # Any HTTP answer proves the proxy is serving.
        return True, f"{error.code} {error.reason}"
    except Exception as error:  # noqa: BLE001 - report the reason verbatim
        return False, f"{type(error).__name__}: {error}"


def summarize(report: dict) -> list[dict[str, object]]:
    rows: list[dict[str, object]] = []
    for site in report.get("site", []):
        for alert in site.get("alerts", []):
            rows.append(
                {
                    "risk": RISK_NAMES.get(int(alert.get("riskcode", 0)), "informational"),
                    "confidence": alert.get("confidence", ""),
                    "plugin": alert.get("pluginid", ""),
                    "name": alert.get("name", alert.get("alert", "")),
                    "instances": len(alert.get("instances", [])),
                    "solution": " ".join(str(alert.get("solution", "")).split())[:200],
                }
            )
    order = {"high": 0, "medium": 1, "low": 2, "informational": 3}
    rows.sort(key=lambda row: (order[str(row["risk"])], str(row["name"])))
    return rows


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--target", default=DEFAULT_TARGET, help="URL to scan")
    parser.add_argument(
        "--spider-minutes", type=int, default=1, help="spider time budget"
    )
    parser.add_argument("--timeout", type=int, default=900, help="docker timeout (s)")
    args = parser.parse_args()

    if not shutil.which("docker"):
        print("FAIL docker is not available on PATH")
        return 2

    version = run(["docker", "version", "--format", "{{.Server.Version}}"], timeout=60)
    if version.returncode != 0:
        print(f"FAIL docker daemon is not reachable\n{tail(version.stderr)}")
        return 2
    print(f"PASS docker {version.stdout.strip()}")

    ok, detail = reachable(args.target)
    if not ok:
        print(f"FAIL target is not reachable: {args.target} ({detail})")
        print("     start the stack first: docker compose -f platform/docker/compose.yaml --profile edge up -d --build")
        return 2
    print(f"PASS target responds: {args.target} ({detail})")

    REPORT_DIR.mkdir(parents=True, exist_ok=True)
    for name in ("zap-baseline.html", "zap-baseline.json", "zap-baseline.md"):
        (REPORT_DIR / name).unlink(missing_ok=True)

    mount = str(REPORT_DIR).replace("\\", "/")
    command = [
        "docker",
        "run",
        "--rm",
        "-v",
        f"{mount}:/zap/wrk:rw",
        IMAGE,
        "zap-baseline.py",
        "-t",
        args.target,
        "-r",
        "zap-baseline.html",
        "-J",
        "zap-baseline.json",
        "-w",
        "zap-baseline.md",
        "-m",
        str(args.spider_minutes),
        "-I",
    ]
    print("RUN " + " ".join(command))
    started = time.monotonic()
    scan = run(command, timeout=args.timeout)
    elapsed = time.monotonic() - started

    report_path = REPORT_DIR / "zap-baseline.json"
    if not report_path.exists():
        print(f"FAIL ZAP wrote no JSON report (exit {scan.returncode})")
        print(tail(scan.stdout))
        print(tail(scan.stderr))
        return 1

    report = json.loads(report_path.read_text(encoding="utf-8"))
    rows = summarize(report)

    print(f"PASS scan finished in {elapsed:.0f}s; report at {report_path.relative_to(ROOT)}")
    print(f"\n{'risk':<14}{'confidence':<12}{'instances':<10}{'name'}")
    for row in rows:
        print(
            f"{row['risk']:<14}{str(row['confidence']):<12}{str(row['instances']):<10}{row['name']}"
        )
    if not rows:
        print("(no alerts)")

    counts = {name: sum(1 for row in rows if row["risk"] == name) for name in RISK_NAMES.values()}
    print(
        "\nTotals: "
        + ", ".join(f"{name}={count}" for name, count in counts.items())
    )

    # ZAP exits 1 when it raises FAIL-level alerts; that is a finding, not a scan
    # error, so report it rather than treating it as a broken run.
    if scan.returncode not in (0, 1):
        print(f"FAIL ZAP exited with {scan.returncode}")
        print(tail(scan.stdout))
        return 1

    if counts["high"]:
        print("\nFAIL high-risk findings need triage before this can be called clean")
        return 1

    print("\nPASS no high-risk findings")
    return 0


if __name__ == "__main__":
    sys.exit(main())
