#!/usr/bin/env bash
# Nightly database backup (visitor and staff photos live in the database too, so this covers everything).
# Cron (crontab -e):  30 2 * * * $HOME/sahvasa/backend/deploy/backup.sh >> $HOME/backups/backup.log 2>&1
# Optional off-server copy: configure an rclone remote (e.g. Oracle Object Storage, S3-compatible) and set
# RCLONE_REMOTE=remote:bucket/path in the crontab line before the command.
# Restore: docker compose exec -T db pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --clean < file.dump
set -euo pipefail
cd "$(dirname "$0")"

dir="${BACKUP_DIR:-$HOME/backups}"
keep_days="${KEEP_DAYS:-14}"
mkdir -p "$dir"
file="$dir/sahvasa-$(date +%F-%H%M).dump"

docker compose exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > "$file.part"
mv "$file.part" "$file"
find "$dir" -name 'sahvasa-*.dump' -mtime +"$keep_days" -delete

if [ -n "${RCLONE_REMOTE:-}" ]; then
  rclone copy "$file" "$RCLONE_REMOTE"
fi
echo "$(date -Is) backup ok: $file ($(du -h "$file" | cut -f1))"
