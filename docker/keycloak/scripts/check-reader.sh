#!/usr/bin/env bash
set -euo pipefail
. "$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

no_args "${0##*/}" \
    "Probes the admin endpoints Canarealm needs (need: 200), would like but cannot have read-only (limit: 403) and must
never use (deny: 403) with the canarealm-reader token, plus three content checks. Exits 1 on any unexpected result." \
    "$@"
require_tools

PROBE_ROLE="canarealm-probe-role-created-by-reader"
PROBE_USER="canarealm-probe-user-created-by-reader"
MISSING_ROLE="canarealm-probe-role-that-does-not-exist"
MAPPING_ROLE="customer"

probe_ok=0
probe_bad=0
check_ok=0
check_bad=0
mapping_preexisted=yes

row() { printf '%-5s %-6s %-58s %-4s %-4s %s\n' "$@"; }

cleanup() {
    local status=$? admin scope_id probe_role probe_user_id
    trap - EXIT INT TERM
    if ! admin=$(admin_token 2>/dev/null); then
        warn "cleanup could not get an admin token - check the realm for $PROBE_ROLE / $PROBE_USER by hand"
        exit "$status"
    fi
    probe_role=$(realm_role_json "$PROBE_ROLE" "$admin" 2>/dev/null || true)
    if [ -n "$probe_role" ]; then
        kc_api DELETE "/roles/$PROBE_ROLE" "$admin"
        printf 'Cleanup: deleted role %s (HTTP %s)\n' "$PROBE_ROLE" "$KC_STATUS"
    fi
    probe_user_id=$(user_id "$PROBE_USER" "$admin" 2>/dev/null || true)
    if [ -n "$probe_user_id" ]; then
        kc_api DELETE "/users/$probe_user_id" "$admin"
        printf 'Cleanup: deleted user %s (HTTP %s)\n' "$PROBE_USER" "$KC_STATUS"
    fi
    if [ "$mapping_preexisted" = no ] && scope_id=$(client_scope_id "$INCIDENT_CLIENT_SCOPE" "$admin" 2>/dev/null) &&
        (remove_scope_realm_role "$scope_id" "$MAPPING_ROLE" "$admin") 2>/dev/null; then
        printf 'Cleanup: removed %s from the %s scope mapping\n' "$MAPPING_ROLE" "$INCIDENT_CLIENT_SCOPE"
    fi
    exit "$status"
}

probe() {
    local kind="$1" method="$2" label="$3" path="$4" body="${5:-}" want result
    if [ -n "$body" ]; then
        kc_api_json "$method" "$path" "$READER" "$body"
    else
        kc_api "$method" "$path" "$READER"
    fi
    case "$kind" in
        need) want="200" ;;
        limit | deny) want="403" ;;
        *) die "unknown probe kind $kind" ;;
    esac
    if [ "$KC_STATUS" = "$want" ]; then
        result="ok"
        probe_ok=$((probe_ok + 1))
    else
        result="UNEXPECTED"
        probe_bad=$((probe_bad + 1))
    fi
    row "$kind" "$method" "$label" "$want" "$KC_STATUS" "$result"
}

check() {
    if [ "$2" = yes ]; then
        check_ok=$((check_ok + 1))
        row "check" "-" "$1" "-" "-" "ok ($3)"
    else
        check_bad=$((check_bad + 1))
        row "check" "-" "$1" "-" "-" "UNEXPECTED ($3)"
    fi
}

READER=$(reader_token)
ADMIN=$(admin_token)
trap cleanup EXIT
trap 'exit 130' INT TERM

claims=$(jwt_payload "$READER")
info "canarealm-reader @ $KC_URL realm '$KC_REALM'"
info "  realm-management roles in token: $(printf '%s' "$claims" | jq -r '(.resource_access["realm-management"].roles // []) | sort | join(", ")')"
info "  scope: $(printf '%s' "$claims" | jq -r '.scope // "-"')   aud: $(printf '%s' "$claims" | jq -r '[.aud] | flatten | join(", ")')"

api_id=$(client_uuid shop-api "$ADMIN")
canary_id=$(client_uuid "$CANARY_CLIENT_ID" "$ADMIN")
roles_scope_id=$(client_scope_id "$INCIDENT_CLIENT_SCOPE" "$ADMIN")
kc_api GET "/groups?search=support-team&exact=true" "$ADMIN"
expect_status "admin: find group support-team" 200
group_id=$(printf '%s' "$KC_BODY" | jq -r '.[0].id // empty')
[ -n "$group_id" ] || die "group support-team not found (was the realm imported from shop-realm.json?)"
alice_id=$(user_id alice "$ADMIN")
[ -n "$alice_id" ] || die "user alice not found"
scope_has_realm_role "$roles_scope_id" "$MAPPING_ROLE" "$ADMIN" || mapping_preexisted=no

kc_api GET /roles/customer "$ADMIN"
expect_status "admin: read role customer" 200
customer_role="$KC_BODY"
kc_api GET "/client-scopes/$roles_scope_id" "$ADMIN"
expect_status "admin: read client scope $INCIDENT_CLIENT_SCOPE" 200
roles_scope_rep="$KC_BODY"
kc_api GET "" "$ADMIN"
expect_status "admin: read realm" 200
realm_display_name=$(printf '%s' "$KC_BODY" | jq -c '{displayName}')

printf '\n'
row KIND METHOD "ENDPOINT (relative to /admin/realms/$KC_REALM)" WANT GOT RESULT
row ----- ------ ---------------------------------------------------------- ---- ---- ------

probe need GET "/ (realm settings)" ""
probe need GET "/clients" "/clients"
probe need GET "/clients/{shop-api}" "/clients/$api_id"
probe need GET "/clients/{shop-api}/roles" "/clients/$api_id/roles"
probe need GET "/clients/{shop-api}/protocol-mappers/models" "/clients/$api_id/protocol-mappers/models"
probe need GET "/clients/{shop-api}/default-client-scopes" "/clients/$api_id/default-client-scopes"
probe need GET "/clients/{shop-api}/optional-client-scopes" "/clients/$api_id/optional-client-scopes"
probe need GET "/clients/{shop-api}/scope-mappings" "/clients/$api_id/scope-mappings"
probe need GET "/client-scopes" "/client-scopes"
probe need GET "/client-scopes/{roles}" "/client-scopes/$roles_scope_id"
probe need GET "/client-scopes/{roles}/protocol-mappers/models" "/client-scopes/$roles_scope_id/protocol-mappers/models"
probe need GET "/client-scopes/{roles}/scope-mappings" "/client-scopes/$roles_scope_id/scope-mappings"
probe need GET "/client-scopes/{roles}/scope-mappings/realm" "/client-scopes/$roles_scope_id/scope-mappings/realm"
probe need GET "/client-scopes/{roles}/scope-mappings/clients/{shop-api}" "/client-scopes/$roles_scope_id/scope-mappings/clients/$api_id"
probe need GET "/default-default-client-scopes" "/default-default-client-scopes"
probe need GET "/default-optional-client-scopes" "/default-optional-client-scopes"
probe need GET "/roles" "/roles"
probe need GET "/roles/customer" "/roles/customer"
probe need GET "/roles/default-roles-$KC_REALM/composites" "/roles/default-roles-$KC_REALM/composites"
probe need GET "/admin-events" "/admin-events?max=5"
probe need GET "/events (login events - comes with view-events)" "/events?max=5"
probe need GET "/authentication/flows" "/authentication/flows"
probe need GET "/authentication/required-actions" "/authentication/required-actions"
probe need GET "/identity-provider/instances (view-identity-providers)" "/identity-provider/instances"
probe need GET "/components?type=...UserStorageProvider" "/components?type=org.keycloak.storage.UserStorageProvider"

probe limit GET "/groups (content needs view-users or FGAP v2)" "/groups"
probe limit GET "/groups/{support-team}" "/groups/$group_id"
probe limit GET "/groups/{support-team}/role-mappings" "/groups/$group_id/role-mappings"
probe limit POST "/partial-export?exportClients=true (needs manage-realm)" "/partial-export?exportClients=true"
probe limit POST "/partial-export?exportClients&exportGroupsAndRoles" "/partial-export?exportClients=true&exportGroupsAndRoles=true"

probe deny GET "/users" "/users"
probe deny GET "/users/count" "/users/count"
probe deny GET "/users/{alice}" "/users/$alice_id"
probe deny GET "/roles/customer/users (role members)" "/roles/customer/users"
probe deny GET "/groups/{support-team}/members" "/groups/$group_id/members"
probe deny GET "/clients/{canarealm-canary}/client-secret" "/clients/$canary_id/client-secret"
probe deny POST "/roles (create role)" "/roles" "$(jq -nc --arg n "$PROBE_ROLE" '{name: $n}')"
probe deny POST "/users (create user)" "/users" "$(jq -nc --arg n "$PROBE_USER" '{username: $n, enabled: false}')"
probe deny POST "/client-scopes/{roles}/scope-mappings/realm (= incident)" \
    "/client-scopes/$roles_scope_id/scope-mappings/realm" "$(printf '%s' "$customer_role" | jq -c '[{id, name}]')"
probe deny PUT "/ (realm, unchanged displayName)" "" "$realm_display_name"
probe deny PUT "/roles/customer (unchanged)" "/roles/customer" "$customer_role"
probe deny PUT "/client-scopes/{roles} (unchanged)" "/client-scopes/$roles_scope_id" "$roles_scope_rep"
probe deny DELETE "/roles/{missing role} (403 = no right, 404 = right)" "/roles/$MISSING_ROLE"

kc_api GET "" "$READER"
if [ "$KC_STATUS" = 200 ] && printf '%s' "$KC_BODY" | jq -e 'has("accessTokenLifespan") and has("smtpServer")' >/dev/null 2>&1; then
    check "GET realm returns the full representation" yes "$(printf '%s' "$KC_BODY" | jq -r 'keys | length') keys"
else
    check "GET realm returns the full representation" no "HTTP $KC_STATUS, keys: $(printf '%s' "$KC_BODY" | jq -r 'keys? | join(",")' 2>/dev/null || echo '?')"
fi
kc_api GET /clients "$READER"
if [ "$KC_STATUS" != 200 ] || ! printf '%s' "$KC_BODY" | jq -e 'type == "array"' >/dev/null 2>&1; then
    check "client secrets in GET /clients are masked" no "could not list clients: HTTP $KC_STATUS"
else
    leaked=$(printf '%s' "$KC_BODY" | jq -r '[.[] | select(.secret != null and .secret != "**********") | .clientId] | join(",")')
    if [ -z "$leaked" ]; then
        check "client secrets in GET /clients are masked" yes "all \"**********\""
    else
        check "client secrets in GET /clients are masked" no "readable for: $leaked"
    fi
fi
kc_api GET "/client-scopes/$roles_scope_id/scope-mappings/realm" "$READER"
check "scope mapping of '$INCIDENT_CLIENT_SCOPE' is readable as JSON list" \
    "$(printf '%s' "$KC_BODY" | jq -e 'type == "array"' >/dev/null 2>&1 && echo yes || echo no)" \
    "$(printf '%s' "$KC_BODY" | jq -r 'if type == "array" then "\(length) realm role(s)" else "not a list" end' 2>/dev/null || echo "not JSON")"

printf '\n'
if [ "$probe_bad" -eq 0 ] && [ "$check_bad" -eq 0 ]; then
    info "RESULT: PASS ($probe_ok probes and $check_ok content checks as expected)"
    exit 0
fi
info "RESULT: FAIL ($probe_bad of $((probe_ok + probe_bad)) probes and $check_bad of $((check_ok + check_bad)) content checks unexpected)"
exit 1
