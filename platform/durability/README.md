# Durability drills

Disposable stacks for the data-durability workstream. Nothing here is a backup product or a
provider PITR certification.

## PostgreSQL point-in-time recovery

`compose.yaml` runs PostgreSQL 16 with `archive_mode=on` and an `archive_command` that copies
completed WAL segments to a Docker volume. `restore.sh` restores a base backup and replays WAL to
`TARGET_TIME`.

`scripts/pitr-drill.py` drives the whole drill and asserts the result:

```powershell
python scripts\pitr-drill.py
```

It seeds rows, takes a base backup, records a target timestamp, deletes a row, inserts another row,
restores to the target, and verifies that the deleted row is back and the later row is absent. The
script removes its containers and volumes afterwards.

Ports are bound to `127.0.0.1`: the source on `55432`, the restore on `55434`. Credentials are a
drill-only password (`pitr-drill-password`), never used outside this stack.

Evidence: [`docs/evidence/ws3-pitr.md`](../../docs/evidence/ws3-pitr.md).

### Limitations

- WAL and the base backup live on the same Docker host. A lost host loses both.
- No encryption, retention policy, backup catalog, or object storage.
- The probe table is not the OpsPilot schema. A staging restore of seeded application data is still
  required.
- `recovery_target_time` is the only target mode exercised; named restore points and LSN targets are
  not.

### Debugging

```powershell
docker compose -f platform/durability/compose.yaml --profile restore ps -a
docker compose -f platform/durability/compose.yaml --profile restore logs --no-color restore
```

`docker compose down` without `--profile restore` leaves the restore container (and its volume)
behind. Always include `--profile restore` when tearing down.

## Redis high availability

Not implemented yet. The plan is a master/replica pair with three sentinels, Spring Boot's
`spring.data.redis.sentinel.*` properties, a master kill, and a check that authentication rate
limiting keeps working without an API restart.
