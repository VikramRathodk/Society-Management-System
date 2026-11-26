#!/usr/bin/env bash
# Pull the latest master of both repos, rebuild what changed and restart. Used by hand and by the
# GitHub Actions deploy workflows. Flyway migrates the database when the backend starts.
set -euo pipefail
# Everything sits in main(), so bash has read the whole script before git replaces this file.
main() {
cd "$(dirname "$0")"

for repo in .. ../../web; do
  git -C "$repo" fetch --quiet origin master
  git -C "$repo" checkout --quiet master
  git -C "$repo" reset --quiet --hard origin/master
done

docker compose up -d --build --remove-orphans
docker image prune -f > /dev/null

echo "==> Waiting for the backend"
for _ in $(seq 1 60); do
  if docker compose exec -T web wget -qO- http://backend:8080/actuator/health 2> /dev/null | grep -q UP; then
    echo "Backend is UP."
    exit 0
  fi
  sleep 3
done
echo "Backend did not report UP within 3 minutes. Last log lines:" >&2
docker compose logs --tail 80 backend >&2
exit 1
}
main "$@"
