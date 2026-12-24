#!/usr/bin/env bash
set -euo pipefail
. "$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

delete_role=no
for arg in "$@"; do
    case "$arg" in
        --delete-role) delete_role=yes ;;
        -h | --help)
            usage "${0##*/} [--delete-role]" \
                "Removes $INCIDENT_ROLE from the realm scope mapping of client scope '$INCIDENT_CLIENT_SCOPE' (idempotent).
--delete-role also deletes the realm role $INCIDENT_ROLE, and refuses if a user holds it.
Exits 2 if the scope still has other role scope mappings."
            ;;
        *) die "unknown argument '$arg' (try --help)" ;;
    esac
done
require_tools

info "fix-tokens: realm '$KC_REALM', role '$INCIDENT_ROLE', client scope '$INCIDENT_CLIENT_SCOPE'"
token=$(admin_token)
scope_id=$(client_scope_id "$INCIDENT_CLIENT_SCOPE" "$token")

if remove_scope_realm_role "$scope_id" "$INCIDENT_ROLE" "$token"; then
    info "  removed $INCIDENT_ROLE from the realm scope mapping of client scope '$INCIDENT_CLIENT_SCOPE'"
else
    info "  $INCIDENT_ROLE is not in the realm scope mapping of client scope '$INCIDENT_CLIENT_SCOPE' - nothing to remove"
fi

if [ "$delete_role" = yes ]; then
    role_json=$(realm_role_json "$INCIDENT_ROLE" "$token")
    if [ -z "$role_json" ]; then
        info "  realm role $INCIDENT_ROLE does not exist - nothing to delete"
    else
        role_path=$(realm_role_path "$INCIDENT_ROLE")
        kc_api GET "$role_path/users?first=0&max=1&briefRepresentation=true" "$token"
        expect_status "list holders of $INCIDENT_ROLE" 200
        printf '%s' "$KC_BODY" | jq -e 'length == 0' >/dev/null ||
            die "realm role $INCIDENT_ROLE is held by at least one user - not deleting it"
        kc_api DELETE "$role_path" "$token"
        expect_status "delete realm role $INCIDENT_ROLE" 204
        info "  deleted realm role $INCIDENT_ROLE"
    fi
fi

kc_api GET "/client-scopes/$scope_id/scope-mappings" "$token"
expect_status "read scope mappings of client scope $INCIDENT_CLIENT_SCOPE" 200
remaining=$(printf '%s' "$KC_BODY" | jq -r '
    [ (.realmMappings // [])[].name ] + [ (.clientMappings // {}) | to_entries[] | .key as $c | .value.mappings[] | "\($c)/\(.name)" ]
    | join(", ")')
if [ -n "$remaining" ]; then
    warn "client scope '$INCIDENT_CLIENT_SCOPE' still has role scope mappings ($remaining): it is applied only to users holding one of them"
    exit 2
fi
info "FIXED: client scope '$INCIDENT_CLIENT_SCOPE' has no role scope mappings - it applies to every user again."
