# WS3 evidence - PostgreSQL point-in-time recovery

Recorded: 2026-12-14. Relates to [`production-readiness.md`](../production-readiness.md) WS3 and M3.

This is a local database-level drill. It uses a probe table, Docker volumes, and
`archive_command` copying WAL to a local directory. It proves the recovery mechanics, not provider
PITR, off-host durability, or a restored OpsPilot schema.

## Control

`platform/durability/compose.yaml` starts a disposable PostgreSQL 16 instance with
`wal_level=replica`, `archive_mode=on`, and `archive_command` copying completed WAL segments to an
archive volume. The drill (`scripts/pitr-drill.py`):

1. seeds rows 1–3 and takes a base backup with `pg_basebackup -Fp -Xs`;
2. inserts row 4 and records a target timestamp;
3. switches WAL and waits until the target segment is archived;
4. deletes row 1 and inserts row 6, then switches WAL again;
5. stops the source and starts a second container that restores the base backup, replays archived
   WAL with `recovery_target_time`, and promotes;
6. asserts that row 1 is back, rows 2–4 are present, row 6 is absent, and the instance is no longer
   in recovery.

The target is after row 4's commit and before the delete/insert-6 transaction, so a correct restore
must resurrect the deleted row and exclude the later write.

## Environment

| Item | Value |
| --- | --- |
| Date | 2026-12-14 |
| Source snapshot | commit `d61f665` plus the WS3 drill added in this change |
| Docker server | 29.10.1 |
| Python | 3.14.7 |
| PostgreSQL image | `postgres:16-alpine`, `sha256:81e77a4833487b8132fe4b00bedd39dc3f74b8641e387f19312a48f7de218c2e` |
| Storage | Named Docker volumes `data`, `archive`, `restore`; removed at the end |
| Ports | source `127.0.0.1:55432`, restore `127.0.0.1:55434` |

## Recorded run

```text
$ python scripts\pitr-drill.py
PITR drill using C:\Users\ybhar\Downloads\opspilot\platform\durability\compose.yaml
PASS  source is ready: PostgreSQL 16 accepting connections
PASS  WAL archiving enabled: archive_mode=on
PASS  seed rows written: rows=3
PASS  base backup: exit=0
PASS  target timestamp: 2026-12-14 05:50:50.012305+00
PASS  WAL up to the target archived: switched=0/4000240 last_archived=000000010000000000000004
PASS  live rows after delete: 2,3,4,6
PASS  restore is ready: promoted and accepting connections
PASS  deleted row is restored: ids=1,2,3,4
PASS  rows after the target are absent: id=6 count=0
PASS  restore promoted: pg_is_in_recovery=f
PASS  recovery log shows a completed replay: 6 recovery log lines

Recovery log excerpt:
  restore-1  | 2026-12-14 05:51:00.497 UTC [22] LOG:  redo starts at 0/3000028
  restore-1  | 2026-12-14 05:51:00.625 UTC [22] LOG:  consistent recovery state reached at 0/3000100
  restore-1  | 2026-12-14 05:51:00.626 UTC [22] LOG:  recovery stopping before commit of transaction 734, time 2026-12-14 05:50:52.751975+00
  restore-1  | 2026-12-14 05:51:00.626 UTC [22] LOG:  redo done at 0/50000E8 system usage: CPU: user: 0.00 s, system: 0.00 s, elapsed: 0.12 s
  restore-1  | 2026-12-14 05:51:00.626 UTC [1] LOG:  database system is ready to accept read-only connections
  restore-1  | 2026-12-14 05:51:01.094 UTC [1] LOG:  database system is ready to accept connections

Summary: 12/12 checks passed
```

The `recovery stopping before commit` line names the delete/insert-6 transaction, and the restored
table contains `1,2,3,4`. That is the acceptance condition: a restore to a point before a deliberate
delete brings the deleted row back and leaves later writes out.

## Defects found while recording

- `restore.sh` tried to `rm -rf` the `PGDATA` path, which is a volume mount point, and failed with
  `Resource busy`. It now clears the directory contents with
  `find "$PGDATA" -mindepth 1 -maxdepth 1 -exec rm -rf {} +`.
- `docker compose down -v` without the `restore` profile left the profiled restore container (and
  therefore the archive volume) behind. A second run then failed its base backup because
  `/archive/base` already existed. Both teardown paths now use `--profile restore`.
- The promotion assertion compared `pg_is_in_recovery()` to `false`; psql prints `f`. The check
  now accepts `f`, `false`, or `0`.

## What this proves, and what it does not

Proven locally:

- Completed WAL segments are archived and the target segment is on disk before the restore.
- A base backup plus archived WAL restores to a timestamp and promotes.
- The row deleted after the target is present in the restored copy.
- A row written after the target is absent.
- Recovery logs show a consistent state, a target stop, and completed redo.

Not proven / not implemented:

- Provider PITR, object-storage or off-host WAL archives, encryption, retention, and a backup
  catalog. The archive is a local Docker volume on the same host.
- A restore of a seeded OpsPilot schema or of data written through the application. The drill uses a
  probe table; repeat it against the real schema during staging validation.
- RPO/RTO under production volume, concurrent write load, or a crash during the backup.
- Automatic backup verification, alerting on archive failures, and restore rehearsals on a schedule.
- Redis persistence/failover and Kafka or secret-store backups.

## Reproduce

```powershell
python scripts\pitr-drill.py
```

The script removes its containers and volumes on success or failure. For debugging, comment out the
`finally` block and inspect with:

```powershell
docker compose -f platform/durability/compose.yaml --profile restore ps -a
docker compose -f platform/durability/compose.yaml --profile restore logs --no-color restore
```
