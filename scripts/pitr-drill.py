#!/usr/bin/env python3
"""PostgreSQL WAL-archiving and point-in-time-recovery drill.

Creates a disposable PostgreSQL 16 stack with archive_mode=on, takes a base
backup, writes rows, records a target timestamp, deletes a row, and restores a
second instance to the target. Asserts that the deleted row is back and that
rows written after the target are absent.

Usage:
    python scripts/pitr-drill.py

Exit code 0 means every check passed. The stack and its volumes are removed at
the end. This proves the mechanism on a local Docker volume; it is not a
provider PITR certification.
"""

from __future__ import annotations

import os
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
COMPOSE_FILE = ROOT / "platform" / "durability" / "compose.yaml"
PASSWORD = "pitr-drill-password"

failures: list[str] = []
results: list[tuple[str, bool, str]] = []


def record(name: str, ok: bool, detail: str) -> None:
    results.append((name, ok, detail))
    print(f"{'PASS' if ok else 'FAIL'}  {name}: {detail}")
    if not ok:
        failures.append(f"{name}: {detail}")


def compose(*args: str, check: bool = True, extra_env: dict[str, str] | None = None) -> subprocess.CompletedProcess:
    env = os.environ.copy()
    env.update(extra_env or {})
    return subprocess.run(
        ["docker", "compose", "-f", str(COMPOSE_FILE), *args],
        capture_output=True,
        text=True,
        check=check,
        env=env,
        timeout=300,
    )


def psql(sql: str, service: str = "source", check: bool = True) -> subprocess.CompletedProcess:
    # The postgres image trusts local socket connections.
    return compose(
        "exec",
        "-T",
        service,
        "psql",
        "-v",
        "ON_ERROR_STOP=1",
        "-U",
        "opspilot",
        "-d",
        "opspilot",
        "-Atc",
        sql,
        check=check,
    )


def scalar(sql: str, service: str = "source") -> str:
    return psql(sql, service).stdout.strip()


def wait_for_source(timeout: float = 90) -> bool:
    deadline = time.time() + timeout
    while time.time() < deadline:
        result = psql("select 1", check=False)
        if result.returncode == 0 and result.stdout.strip() == "1":
            return True
        time.sleep(2)
    return False


def wait_for_restore(timeout: float = 180) -> bool:
    deadline = time.time() + timeout
    while time.time() < deadline:
        result = compose("exec", "-T", "restore", "pg_isready", "-U", "opspilot", "-d", "opspilot", check=False)
        if result.returncode == 0:
            return True
        time.sleep(3)
    return False


def main() -> int:
    print(f"PITR drill using {COMPOSE_FILE}")
    try:
        compose("--profile", "restore", "down", "-v", "--remove-orphans", check=False)
        up = compose("up", "-d", "--wait", "source", check=False)
        if up.returncode != 0:
            record("source starts", False, (up.stderr or up.stdout)[-400:])
            return 1
        if not wait_for_source():
            record("source is ready", False, "pg_isready timed out")
            return 1
        record("source is ready", True, "PostgreSQL 16 accepting connections")

        mode = scalar("show archive_mode")
        record("WAL archiving enabled", mode == "on", f"archive_mode={mode}")

        psql(
            "drop table if exists restore_probe; "
            "create table restore_probe (id integer primary key, note text not null); "
            "insert into restore_probe values (1, 'before backup'), (2, 'before backup'), (3, 'before backup');"
        )
        record("seed rows written", scalar("select count(*) from restore_probe") == "3", "rows=3")

        backup = compose(
            "exec", "-T", "-e", f"PGPASSWORD={PASSWORD}", "--user", "postgres", "source",
            "pg_basebackup", "-h", "127.0.0.1", "-U", "opspilot",
            "-D", "/archive/base", "-Fp", "-Xs", "-c", "fast",
            check=False,
        )
        record("base backup", backup.returncode == 0,
               f"exit={backup.returncode} {((backup.stderr or backup.stdout).strip()[-300:])}")

        psql("insert into restore_probe values (4, 'after backup, before target');")
        target = scalar("select now()")
        record("target timestamp", bool(target), target)
        time.sleep(1)

        switched = scalar("select pg_switch_wal()")
        archived = ""
        deadline = time.time() + 90
        while time.time() < deadline:
            archived = scalar("select coalesce(last_archived_wal, '') from pg_stat_archiver")
            if archived and archived >= switched:
                break
            time.sleep(2)
        record("WAL up to the target archived", bool(archived) and archived >= switched,
               f"switched={switched} last_archived={archived}")

        psql("delete from restore_probe where id = 1; insert into restore_probe values (6, 'after target');")
        scalar("select pg_switch_wal()")
        live = scalar("select string_agg(id::text, ',' order by id) from restore_probe")
        record("live rows after delete", live == "2,3,4,6", live)

        compose("stop", "source")
        restore = compose(
            "--profile", "restore", "up", "-d", "restore",
            check=False,
            extra_env={"PITR_TARGET_TIME": target},
        )
        if restore.returncode != 0:
            record("restore starts", False, (restore.stderr or restore.stdout)[-400:])
            print(compose("logs", "--no-color", "restore", check=False).stdout[-3000:])
            return 1
        if not wait_for_restore():
            record("restore is ready", False, "pg_isready timed out")
            print(compose("ps", "-a", check=False).stdout)
            print(compose("logs", "--no-color", "restore", check=False).stdout[-3000:])
            return 1
        record("restore is ready", True, "promoted and accepting connections")

        recovered = scalar("select string_agg(id::text, ',' order by id) from restore_probe", "restore")
        record("deleted row is restored", recovered == "1,2,3,4", f"ids={recovered}")
        after = scalar("select count(*) from restore_probe where id = 6", "restore")
        record("rows after the target are absent", after == "0", f"id=6 count={after}")
        in_recovery = scalar("select pg_is_in_recovery()", "restore")
        record("restore promoted", in_recovery in ("f", "false", "0"), f"pg_is_in_recovery={in_recovery}")

        logs = compose("logs", "--no-color", "restore").stdout
        evidence_lines = [
            line for line in logs.splitlines()
            if any(marker in line for marker in ("redo starts", "consistent recovery state", "redo done", "recovery stopping", "database system is ready"))
        ]
        record("recovery log shows a completed replay", any("redo done" in line for line in evidence_lines),
               f"{len(evidence_lines)} recovery log lines")
        print("\nRecovery log excerpt:")
        for line in evidence_lines:
            print(f"  {line}")
    finally:
        compose("--profile", "restore", "down", "-v", "--remove-orphans", check=False)

    print()
    passed = sum(1 for _, ok, _ in results if ok)
    print(f"Summary: {passed}/{len(results)} checks passed")
    if failures:
        print("Failed checks:")
        for failure in failures:
            print(f"  - {failure}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
