#!/bin/sh
# Exercise locally built images on a disposable internal network without .env.
set -eu
prefix="arvio-smoke-$(openssl rand -hex 8)"
network="$prefix-net"
docker network create --internal "$network" >/dev/null
cleanup() {
  docker rm -fv "$prefix-portal" "$prefix-cloud" "$prefix-db" >/dev/null 2>&1 || true
  docker network rm "$network" >/dev/null
}
trap cleanup EXIT
trap 'exit 1' INT TERM
wait_healthy() {
  count=0
  until [ "$(docker inspect -f '{{.State.Health.Status}}' "$1")" = healthy ]; do
    count=$((count+1))
    if [ "$count" -ge 60 ]; then
      docker logs --tail 30 "$1"
      exit 1
    fi
    sleep 2
  done
}
key() { openssl rand -hex 32; }
password=$(key)
anon=$(key)
docker run -d --name "$prefix-db" --network "$network" \
  --health-cmd='pg_isready -h 127.0.0.1 -U postgres' --health-interval=2s \
  -e POSTGRES_PASSWORD="$password" postgres:17-alpine >/dev/null
wait_healthy "$prefix-db"
docker run -d --name "$prefix-cloud" --network "$network" \
  -e ARVIO_DATABASE_URL="postgresql://postgres:$password@$prefix-db:5432/postgres" \
  -e ARVIO_AUTH_SECRET="$(key)" -e ARVIO_BLOB_ENCRYPTION_KEY="$(key)" \
  -e ARVIO_CREDENTIAL_ENCRYPTION_KEY="$(openssl rand -base64 32)" -e APP_ANON_KEY="$anon" \
  -e ARVIO_WEB_ORIGIN=https://arvio.example.org -e SITE_URL=https://arvio.example.org/portal \
  "${1:-localhost/arvio-cloud}" >/dev/null
docker run -d --name "$prefix-portal" --network "$network" \
  -e APP_ANON_KEY="$anon" -e ARVIO_WEB_ORIGIN=https://arvio.example.org \
  "${2:-localhost/arvio-portal}" >/dev/null
wait_healthy "$prefix-cloud"
wait_healthy "$prefix-portal"
for service in cloud portal; do
  docker exec "$prefix-$service" sh -ec 'test "$(id -u)" != 0 && test -s /app/licenses/NOTICE && test -s /app/licenses/LICENSE'
done
docker exec "$prefix-cloud" node -e '
  const packages = require("/app/licenses/npm.json");
  if (!packages.some(p => p.name === "pg")) process.exit(1);
  if (require("/app/licenses/npm-review.json").length) process.exit(1);
  console.log(packages.length, "packages,", require("/app/licenses/npm-review.json").length, "need notice review");
'
docker exec "$prefix-portal" sh -ec '
  for url in admin account/security oidc/callback tv-pair licenses/NOTICE licenses/LICENSE; do
    wget -q -O /dev/null "http://127.0.0.1:8080/$url"
  done
  wget -q -O - http://127.0.0.1:8080/portal-config.js | grep -q ARVIO_WEB_ORIGIN
'
echo "Cloud and portal smoke checks passed"
