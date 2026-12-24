#!/usr/bin/env bash
set -euo pipefail
. "$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

no_args "${0##*/}" \
    "Logs in as alice, bob, carol and the canary and shows whether each new access token has realm_access, resource_access and an aud claim." \
    "$@"
require_tools

row() { printf '%-9s %-17s %-12s %-15s %-20s %-20s %s\n' "$@"; }

info "Access tokens from realm '$KC_REALM' at $KC_URL ($(date '+%Y-%m-%d %H:%M:%S'))"
row PRINCIPAL CLIENT REALM_ACCESS RESOURCE_ACCESS RESOURCE_ACCESS_KEYS AUD REALM_ROLES
row --------- ----------------- ------------ --------------- -------------------- -------------------- -----------
failures=0
for principal in $LAB_USERS canary; do
    if [ "$principal" = canary ]; then client="$CANARY_CLIENT_ID"; else client="$USER_LOGIN_CLIENT_ID"; fi
    if ! token=$(principal_token "$principal"); then
        row "$principal" "$client" "LOGIN FAILED" "-" "-" "-" "-"
        failures=$((failures + 1))
        continue
    fi
    payload=$(jwt_payload "$token")
    read_claims "$payload"
    row "$principal" "$client" "$CLAIM_REALM_ACCESS" "$CLAIM_RESOURCE_ACCESS" "$CLAIM_RESOURCE_KEYS" "$CLAIM_AUD" "$CLAIM_REALM_ROLES"
done
[ "$failures" -eq 0 ] || die "$failures login(s) failed - is the lab running? (docker/keycloak/scripts/wait-for-keycloak.sh)"
