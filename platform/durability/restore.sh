#!/bin/sh
# Restores the base backup in /archive/base and replays archived WAL up to
# TARGET_TIME. Runs as root only long enough to prepare PGDATA, then drops to
# the postgres user.
set -eu

: "${TARGET_TIME:?PITR_TARGET_TIME is required}"
test -d /archive/base || { echo "no base backup in /archive/base" >&2; exit 1; }

# PGDATA is a volume mount point, so clear its contents instead of removing it.
mkdir -p "$PGDATA"
find "$PGDATA" -mindepth 1 -maxdepth 1 -exec rm -rf {} +
cp -a /archive/base/. "$PGDATA"/
chown -R postgres:postgres "$PGDATA"
chmod 700 "$PGDATA"

touch "$PGDATA/recovery.signal"
cat >> "$PGDATA/postgresql.auto.conf" <<EOF
restore_command = 'cp /archive/%f %p'
recovery_target_time = '$TARGET_TIME'
recovery_target_action = 'promote'
EOF

echo "restoring to $TARGET_TIME"
exec su-exec postgres postgres -D "$PGDATA" -c listen_addresses='*'
