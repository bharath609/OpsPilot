#!/usr/bin/env python3
"""Rehearses the Prometheus/Alertmanager alert-delivery path locally.

The drill validates the checked-in rule files with promtool and amtool, then
starts a disposable Alertmanager and a disposable webhook receiver on a private
Docker network. It posts a synthetic critical alert through the Alertmanager
API and asserts that the receiver gets both the firing and resolved
notifications, including the runbook link that every alert is required to
carry.

No external receiver, credential, or paging service is involved. A pass proves
the wiring and the annotations; it does not prove that a production on-call
integration exists.

Usage:
    python scripts/alert-drill.py
    python scripts/alert-drill.py --timeout 30

Exit code 0 means every check passed. Exit code 1 lists the failed checks.
"""

from __future__ import annotations

import argparse
import json
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
ALERTMANAGER_IMAGE = "prom/alertmanager:v0.28.1"
PROMETHEUS_IMAGE = "prom/prometheus:v3.5.0"
RECEIVER_IMAGE = "python:3.13-alpine"
NETWORK = "opspilot-alert-drill-net"
RECEIVER_NAME = "opspilot-alert-drill-receiver"
ALERTMANAGER_NAME = "opspilot-alert-drill-am"

results: list[tuple[str, bool, str]] = []
failures: list[str] = []


def record(name: str, ok: bool, detail: str) -> None:
    results.append((name, ok, detail))
    print(f"{'PASS' if ok else 'FAIL'}  {name}: {detail}")
    if not ok:
        failures.append(f"{name}: {detail}")


def docker(*args: str, timeout: int = 180) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["docker", *args], capture_output=True, text=True, timeout=timeout
    )


def output(result: subprocess.CompletedProcess[str]) -> str:
    return (result.stdout + result.stderr).strip()


def mount(path: Path) -> str:
    # Docker Desktop on Windows accepts forward slashes for bind mounts.
    return str(path.resolve()).replace("\\", "/")


def free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        return int(sock.getsockname()[1])


def now_iso(offset_seconds: int = 0) -> str:
    stamp = datetime.now(timezone.utc) + timedelta(seconds=offset_seconds)
    return stamp.strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"


def github_slug(heading: str) -> str:
    slug = heading.strip().lower()
    slug = "".join(ch for ch in slug if ch.isalnum() or ch in {" ", "-", "_"})
    return slug.replace(" ", "-")


def alert_rules(path: Path) -> list[dict]:
    document = yaml.safe_load(path.read_text(encoding="utf-8"))
    alerts: list[dict] = []
    for group in document.get("groups", []):
        for rule in group.get("rules", []):
            if "alert" in rule:
                alerts.append(rule)
    return alerts


def wait_for(predicate, timeout: float, interval: float = 0.25):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = predicate()
        if value:
            return value
        time.sleep(interval)
    return None


def http_post(url: str, payload: dict, timeout: float = 10.0) -> int:
    body = json.dumps(payload).encode("utf-8")
    request = urllib.request.Request(
        url, data=body, method="POST", headers={"Content-Type": "application/json"}
    )
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return response.status


def http_get_ok(url: str, timeout: float = 2.0) -> bool:
    try:
        with urllib.request.urlopen(url, timeout=timeout) as response:
            return response.status == 200
    except (urllib.error.URLError, OSError):
        return False


RECEIVER_SOURCE = """\
import json
import os
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length)
        try:
            payload = json.loads(body)
        except ValueError:
            payload = {"raw": body.decode("utf-8", "replace")}
        with open("/data/events.jsonl", "a", encoding="utf-8") as handle:
            handle.write(json.dumps({"received_at": time.time(), "payload": payload}) + "\\n")
            handle.flush()
            os.chmod("/data/events.jsonl", 0o644)
        self.send_response(200)
        self.send_header("Content-Length", "2")
        self.end_headers()
        self.wfile.write(b"ok")

    def log_message(self, *args):
        pass


ThreadingHTTPServer(("0.0.0.0", 8088), Handler).serve_forever()
"""


def read_events(path: Path) -> list[dict]:
    if not path.exists():
        return []
    events = []
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line:
            try:
                events.append(json.loads(line))
            except ValueError:
                continue
    return events


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--timeout", type=float, default=30.0, help="seconds to wait for each notification"
    )
    args = parser.parse_args()

    alerts_path = ROOT / "platform/observability/alerts.yml"
    slo_path = ROOT / "platform/observability/slo.yml"
    config_path = ROOT / "platform/observability/alertmanager.yml"
    runbook_path = ROOT / "docs/runbook.md"

    # 1. Docker is reachable.
    version = docker("version", "--format", "{{.Server.Version}}", timeout=30)
    record(
        "docker server reachable",
        version.returncode == 0,
        output(version) or "no response",
    )

    # 2. The checked-in Alertmanager configuration is valid.
    checked = docker(
        "run",
        "--rm",
        "--entrypoint",
        "amtool",
        "-v",
        f"{mount(config_path)}:/tmp/alertmanager.yml:ro",
        ALERTMANAGER_IMAGE,
        "check-config",
        "/tmp/alertmanager.yml",
        timeout=300,
    )
    record("amtool check-config", checked.returncode == 0, output(checked))

    # 3. Both rule files are valid, and their alert counts are what we expect.
    for label, path, expected in (
        ("alerts.yml", alerts_path, 10),
        ("slo.yml", slo_path, 3),
    ):
        checked = docker(
            "run",
            "--rm",
            "--entrypoint",
            "promtool",
            "-v",
            f"{mount(path)}:/tmp/rules.yml:ro",
            PROMETHEUS_IMAGE,
            "check",
            "rules",
            "/tmp/rules.yml",
            timeout=300,
        )
        detail = output(checked)
        ok = checked.returncode == 0
        if ok:
            try:
                count = len(alert_rules(path))
                ok = count == expected
                detail = f"{detail}; {count} alerts (expected {expected})"
            except Exception as error:  # noqa: BLE001 - the drill reports any parse error
                ok = False
                detail = f"{detail}; could not parse: {error}"
        record(f"promtool accepts {label}", ok, detail)

    # 4. Every alert carries a severity and a resolvable runbook link.
    alerts = alert_rules(alerts_path) + alert_rules(slo_path)
    missing_severity = [a["alert"] for a in alerts if not a.get("labels", {}).get("severity")]
    record(
        "every alert declares severity",
        not missing_severity,
        f"{len(alerts)} alerts checked"
        + (f"; missing: {', '.join(missing_severity)}" if missing_severity else ""),
    )

    missing_runbook: list[str] = []
    bad_anchor: list[str] = []
    headings = {
        github_slug(line.lstrip("#").strip())
        for line in runbook_path.read_text(encoding="utf-8").splitlines()
        if line.startswith("#")
    }
    for alert in alerts:
        url = (alert.get("annotations") or {}).get("runbook_url", "")
        if not url:
            missing_runbook.append(alert["alert"])
            continue
        anchor = url.split("#", 1)[1] if "#" in url else ""
        if anchor not in headings:
            bad_anchor.append(f"{alert['alert']} -> {anchor or '(none)'}")
    record(
        "every alert annotates runbook_url",
        not missing_runbook,
        f"{len(alerts)} alerts checked"
        + (f"; missing: {', '.join(missing_runbook)}" if missing_runbook else ""),
    )
    record(
        "every runbook_url anchor exists",
        not bad_anchor,
        "; ".join(bad_anchor) if bad_anchor else f"{len(alerts)} anchors resolved in docs/runbook.md",
    )

    # 5. The checked-in configuration is honest about having no real receiver.
    config = yaml.safe_load(config_path.read_text(encoding="utf-8"))
    integrations = [
        receiver["name"]
        for receiver in config.get("receivers", [])
        if set(receiver) - {"name"}
    ]
    record(
        "checked-in config has no external receiver",
        not integrations,
        "drop receiver only (production gap is explicit)"
        if not integrations
        else f"unexpected integrations: {', '.join(integrations)}",
    )

    tempdir = Path(tempfile.mkdtemp(prefix="opspilot-alert-drill-"))
    # The Alertmanager image runs as nobody; a 0700 temp directory would make
    # its mounted config unreadable on Linux. Windows bind mounts ignore this,
    # so set the modes explicitly.
    tempdir.chmod(0o755)
    receiver_events = tempdir / "events.jsonl"
    host_port = free_port()
    started = False
    network_created = False

    try:
        receiver_script = tempdir / "receiver.py"
        receiver_script.write_text(RECEIVER_SOURCE, encoding="utf-8")
        receiver_script.chmod(0o644)
        webhook_url = "http://receiver:8088/alert"
        manager_config = tempdir / "alertmanager.yml"
        manager_config.write_text(
            "global:\n"
            "  resolve_timeout: 1m\n"
            "route:\n"
            "  receiver: drill\n"
            "  group_by: [alertname, severity]\n"
            "  group_wait: 1s\n"
            "  group_interval: 5s\n"
            "  repeat_interval: 1h\n"
            "receivers:\n"
            "  - name: drill\n"
            "    webhook_configs:\n"
            f"      - url: {webhook_url}\n"
            "        send_resolved: true\n",
            encoding="utf-8",
        )
        manager_config.chmod(0o644)

        docker("network", "rm", NETWORK, timeout=30)
        created = docker("network", "create", NETWORK, timeout=60)
        network_created = created.returncode == 0
        if not network_created:
            record("private drill network", False, output(created))
            return 1

        docker("rm", "-f", RECEIVER_NAME, timeout=30)
        receiver = docker(
            "run",
            "-d",
            "--rm",
            "--name",
            RECEIVER_NAME,
            "--network",
            NETWORK,
            "--network-alias",
            "receiver",
            "-v",
            f"{mount(tempdir)}:/data",
            "-w",
            "/data",
            RECEIVER_IMAGE,
            "python3",
            "receiver.py",
            timeout=300,
        )
        if receiver.returncode != 0:
            record("webhook receiver starts", False, output(receiver))
            return 1
        time.sleep(1)
        running = docker(
            "inspect", "-f", "{{.State.Running}}", RECEIVER_NAME, timeout=30
        )
        if output(running) != "true":
            logs = docker("logs", "--tail", "20", RECEIVER_NAME, timeout=30)
            record("webhook receiver starts", False, output(logs))
            return 1
        record("webhook receiver starts", True, f"python3 on {RECEIVER_NAME}")

        docker("rm", "-f", ALERTMANAGER_NAME, timeout=30)
        manager = docker(
            "run",
            "-d",
            "--rm",
            "--name",
            ALERTMANAGER_NAME,
            "--network",
            NETWORK,
            "-p",
            f"127.0.0.1:{host_port}:9093",
            "-v",
            f"{mount(tempdir)}:/etc/alertmanager:ro",
            ALERTMANAGER_IMAGE,
            "--config.file=/etc/alertmanager/alertmanager.yml",
            "--storage.path=/alertmanager",
            timeout=300,
        )
        if manager.returncode != 0:
            record("alertmanager starts", False, output(manager))
            return 1
        started = True

        base = f"http://127.0.0.1:{host_port}"
        ready = wait_for(lambda: http_get_ok(f"{base}/-/ready"), 60)
        if not ready:
            logs = docker("logs", "--tail", "40", ALERTMANAGER_NAME, timeout=30)
            record("alertmanager ready", False, output(logs))
            return 1
        record("alertmanager ready", True, base)

        # The first notification is delayed while the single-node cluster settles
        # gossip (~10s). Wait for that to finish so the latency measurement
        # reflects routing and group_wait, not startup.
        settled = wait_for(
            lambda: "gossip settled" in output(
                docker("logs", ALERTMANAGER_NAME, timeout=60)
            ),
            60,
        )
        if not settled:
            record("alertmanager gossip settled", False, "not settled after 60s")
            return 1

        starts_at = now_iso()
        alert = {
            "labels": {
                "alertname": "OpsPilotDrill",
                "severity": "critical",
                "job": "opspilot",
                "drill": "true",
            },
            "annotations": {
                "summary": "Synthetic alert delivery drill",
                "description": "Posted by scripts/alert-drill.py; safe to ignore.",
                "runbook_url": (
                    "https://github.com/bharath609/OpsPilot/blob/main/"
                    "docs/runbook.md#opspilotdown"
                ),
            },
            "startsAt": starts_at,
            "generatorURL": "https://github.com/bharath609/OpsPilot",
        }

        try:
            status = http_post(f"{base}/api/v2/alerts", [alert])
            accepted = status in (200, 202)
        except (urllib.error.URLError, OSError) as error:
            accepted = False
            status = repr(error)
        record("alertmanager accepts the synthetic alert", accepted, f"HTTP {status}")
        if not accepted:
            return 1
        accepted_at = time.time()

        def firing_event():
            for event in read_events(receiver_events):
                payload = event.get("payload") or {}
                if payload.get("status") == "firing" and any(
                    item.get("labels", {}).get("alertname") == "OpsPilotDrill"
                    for item in payload.get("alerts", [])
                ):
                    return event
            return None

        firing = wait_for(firing_event, args.timeout)
        record(
            "firing notification delivered",
            firing is not None,
            f"within {args.timeout:g}s"
            if firing
            else f"no firing payload after {args.timeout:g}s",
        )
        if not firing:
            logs = docker("logs", "--tail", "40", ALERTMANAGER_NAME, timeout=30)
            print(output(logs))
            return 1

        latency = firing["received_at"] - accepted_at
        payload = firing["payload"]
        delivered = payload["alerts"][0]
        labels = delivered.get("labels", {})
        annotations = delivered.get("annotations", {})
        record(
            "payload identifies alert and severity",
            labels.get("alertname") == "OpsPilotDrill" and labels.get("severity") == "critical",
            f"alertname={labels.get('alertname')} severity={labels.get('severity')}",
        )
        record(
            "payload carries summary and runbook link",
            bool(annotations.get("summary")) and "docs/runbook.md#" in annotations.get("runbook_url", ""),
            f"summary={annotations.get('summary')!r} runbook_url={annotations.get('runbook_url')}",
        )
        record(
            "delivery latency within 10s",
            latency < 10.0,
            f"{latency * 1000:.0f} ms from API accept to webhook (group_wait=1s)",
        )

        resolved_alert = dict(alert)
        resolved_alert["startsAt"] = now_iso(-10)
        resolved_alert["endsAt"] = now_iso(-1)
        try:
            status = http_post(f"{base}/api/v2/alerts", [resolved_alert])
            resolved_accepted = status in (200, 202)
        except (urllib.error.URLError, OSError) as error:
            resolved_accepted = False
            status = repr(error)
        record(
            "alertmanager accepts the resolution",
            resolved_accepted,
            f"HTTP {status}",
        )

        def resolved_event():
            for event in read_events(receiver_events):
                payload = event.get("payload") or {}
                if payload.get("status") == "resolved" and any(
                    item.get("labels", {}).get("alertname") == "OpsPilotDrill"
                    for item in payload.get("alerts", [])
                ):
                    return event
            return None

        resolved = wait_for(resolved_event, args.timeout) if resolved_accepted else None
        record(
            "resolved notification delivered",
            resolved is not None,
            f"within {args.timeout:g}s"
            if resolved
            else f"no resolved payload after {args.timeout:g}s",
        )

        return 0 if not failures else 1
    finally:
        if started:
            docker("rm", "-f", ALERTMANAGER_NAME, timeout=60)
        docker("rm", "-f", RECEIVER_NAME, timeout=60)
        if network_created:
            docker("network", "rm", NETWORK, timeout=60)
        shutil.rmtree(tempdir, ignore_errors=True)
        passed = sum(1 for _, ok, _ in results if ok)
        print(f"\n{passed}/{len(results)} checks passed")
        if failures:
            print("Failures:")
            for failure in failures:
                print(f"  - {failure}")


if __name__ == "__main__":
    sys.exit(main())
