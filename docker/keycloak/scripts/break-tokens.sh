#!/usr/bin/env bash
set -euo pipefail
. "$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

no_args "${0##*/}" \
    "Reproduces the incident: creates realm role $INCIDENT_ROLE if it is missing (nobody holds it) and adds it to the
realm scope mapping of client scope '$INCIDENT_CLIENT_SCOPE'. New tokens then have no realm_access and no resource_access.
Idempotent. Undo with fix-tokens.sh." \
    "$@"
require_tools

info "break-tokens: realm '$KC_REALM', role '$INCIDENT_ROLE', client scope '$INCIDENT_CLIENT_SCOPE'"
token=$(admin_token)
role_path=$(realm_role_path "$INCIDENT_ROLE")

role_json=$(realm_role_json "$INCIDENT_ROLE" "$token")
if [ -z "$role_json" ]; then
    body=$(jq -n --arg n "$INCIDENT_ROLE" \
        '{name: $n, description: "Canarealm lab: role held by nobody, used by break-tokens.sh to reproduce the incident."}')
    kc_api_json POST /roles "$token" "$body"
    expect_status "create realm role $INCIDENT_ROLE" 201
    info "  created realm role $INCIDENT_ROLE"
    role_json=$(realm_role_json "$INCIDENT_ROLE" "$token")
    [ -n "$role_json" ] || die "role $INCIDENT_ROLE was created but cannot be read back"
else
    info "  realm role $INCIDENT_ROLE already exists - not created again"
fi

kc_api GET "$role_path/users?first=0&max=100&briefRepresentation=true" "$token"
expect_status "list holders of $INCIDENT_ROLE" 200
holders=$(printf '%s' "$KC_BODY" | jq -r 'length')
if [ "$holders" = "0" ]; then
    info "  users holding $INCIDENT_ROLE directly: 0 (as in the incident)"
else
    warn "$holders user(s) hold $INCIDENT_ROLE directly - those users will still get the $INCIDENT_CLIENT_SCOPE scope"
fi

scope_id=$(client_scope_id "$INCIDENT_CLIENT_SCOPE" "$token")
if scope_has_realm_role "$scope_id" "$INCIDENT_ROLE" "$token"; then
    info "  $INCIDENT_ROLE is already in the realm scope mapping of client scope '$INCIDENT_CLIENT_SCOPE' - nothing to do"
else
    mapping=$(printf '%s' "$role_json" | jq -c '[{id, name}]')
    kc_api_json POST "/client-scopes/$scope_id/scope-mappings/realm" "$token" "$mapping"
    expect_status "add $INCIDENT_ROLE to the scope mapping of client scope $INCIDENT_CLIENT_SCOPE" 204
    info "  added $INCIDENT_ROLE to the realm scope mapping of client scope '$INCIDENT_CLIENT_SCOPE' (id $scope_id)"
fi

info "BROKEN: new tokens of users without $INCIDENT_ROLE no longer get the '$INCIDENT_CLIENT_SCOPE' scope"
info "        (no realm_access / resource_access). See show-tokens.sh; undo with fix-tokens.sh."
