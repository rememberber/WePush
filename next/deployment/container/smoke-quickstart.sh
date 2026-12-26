#!/bin/sh
# CI only: unique project and ephemeral host port, never uses an existing deployment.
set -eu
cd "$(dirname "$0")"
export COMPOSE_PROJECT_NAME="wepush-smoke-$$"
export WEPUSH_SERVICE_IMAGE="${1:?pass local service image tag}"
export WEPUSH_BOOTSTRAP_TOKEN="$(openssl rand -hex 32)"
export WEPUSH_HTTP_PORT=0
compose() { docker compose -f compose.quickstart.yaml "$@"; }
cleanup() { compose down --volumes --remove-orphans >/dev/null 2>&1 || true; }
trap cleanup EXIT HUP INT TERM
compose config --quiet
compose up --no-build --pull never -d
port=$(compose port service 18990 | awk -F: '{print $NF}')
test -n "$port"
base="http://127.0.0.1:$port"
ready() {
  for attempt in $(seq 1 90); do
    if curl --fail --silent "$base/actuator/health/readiness" | grep -q '"status":"UP"'; then return 0; fi
    sleep 2
  done
  echo "Service did not become ready" >&2
  return 1
}
ready
curl --fail --silent "$base/actuator/health/installation" | grep -q '"status":"UP"'
curl --fail --silent "$base/actuator/prometheus" | grep -q 'jvm_'
curl --fail --silent "$base/" | grep -q 'favicon.ico'
curl --fail --silent "$base/api/v1/system/info" | grep -Fq "\"version\":\"${WEPUSH_IMAGE_VERSION:?set image version}\""
test "$(curl --silent --output /dev/null --write-out '%{http_code}' "$base/api/v1/session")" = 401
curl --fail --silent -H "Authorization: Bearer $WEPUSH_BOOTSTRAP_TOKEN" "$base/api/v1/session" | grep -q '"systemAdministrator":true'
# The volume must survive recreation; this does not expose the key contents.
compose exec -T service sh -c 'test "$(id -u)" = 10001 && test -s /var/lib/wepush-next/secrets/master-key.json && test -s /var/lib/wepush-next/data/wepush-next.db && touch /var/lib/wepush-next/.smoke-marker'
compose up --force-recreate --no-build --pull never -d
port=$(compose port service 18990 | awk -F: '{print $NF}')
base="http://127.0.0.1:$port"
ready
compose exec -T service sh -c 'test -f /var/lib/wepush-next/.smoke-marker'
echo "Container health, metrics, authenticated API, UI, non-root UID and persistent data verified"
