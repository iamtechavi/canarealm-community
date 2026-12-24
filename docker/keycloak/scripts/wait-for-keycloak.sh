#!/usr/bin/env bash
set -euo pipefail
. "$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

case "${1:-}" in
    -h | --help)
        usage "${0##*/} [TIMEOUT_SECONDS]" \
            "Waits until Keycloak reports UP at $KC_MANAGEMENT_URL/health/ready and realm '$KC_REALM' is served. Default timeout: KC_WAIT_TIMEOUT or 180 s."
        ;;
esac
[ "$#" -le 1 ] || die "too many arguments (try --help)"
require_tools

timeout_seconds="${1:-${KC_WAIT_TIMEOUT:-180}}"
case "$timeout_seconds" in
    '' | *[!0-9]*) die "timeout must be a whole number of seconds, got '$timeout_seconds' (try --help)" ;;
esac

health_url="$KC_MANAGEMENT_URL/health/ready"
started=$(date +%s)
last_state="no answer yet"

printf 'Waiting for Keycloak at %s (timeout %ss) ' "$health_url" "$timeout_seconds"
while :; do
    kc_call GET "$health_url"
    if [ "$KC_STATUS" = "200" ] && printf '%s' "$KC_BODY" | jq -e '.status == "UP"' >/dev/null 2>&1; then
        printf ' UP after %ss\n' "$(($(date +%s) - started))"
        break
    fi
    if [ "$KC_STATUS" = "000" ]; then
        last_state="connection failed"
    else
        last_state="HTTP $KC_STATUS $(printf '%s' "$KC_BODY" | jq -r '.status? // empty' 2>/dev/null || true)"
    fi
    if [ $(($(date +%s) - started)) -ge "$timeout_seconds" ]; then
        printf '\n'
        die "Keycloak was not ready after ${timeout_seconds}s (last state: $last_state). Is the lab running?
  docker compose -f docker/keycloak/docker-compose.yml ps -a     (from the repo root)
  docker compose -f docker/keycloak/docker-compose.yml logs keycloak"
    fi
    printf '.'
    sleep 3
done

kc_call GET "$KC_URL/realms/$KC_REALM/.well-known/openid-configuration"
[ "$KC_STATUS" = "200" ] || die "Keycloak is UP but realm '$KC_REALM' is not served (HTTP $KC_STATUS) - was the realm imported? Try 'down -v' and 'up -d'."
info "Realm '$KC_REALM' is served at $KC_URL/realms/$KC_REALM"
