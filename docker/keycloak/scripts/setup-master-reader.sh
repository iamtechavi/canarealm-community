#!/usr/bin/env bash
set -euo pipefail
. "$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

MASTER_READER_CLIENT_ID="${MASTER_READER_CLIENT_ID:-canarealm-reader}"
MASTER_READER_CLIENT_SECRET="${MASTER_READER_CLIENT_SECRET:-canarealm-master-reader-lab-secret}"
MASTER_READER_ROLE="${MASTER_READER_ROLE:-canarealm-reader-realms}"
READER_REALMS="${READER_REALMS:-shop partners}"
READER_ROLES="view-realm view-clients view-events view-identity-providers"
MASTER_API="$KC_URL/admin/realms/master"

SYNOPSIS="${0##*/} [--add] [--discover] [--remove] [REALM...]"
DESCRIPTION="Creates the read-only client '$MASTER_READER_CLIENT_ID' in the master realm for watching several realms. Its service
account and its dedicated scope hold one master realm role, '$MASTER_READER_ROLE', whose associated roles are exactly
$READER_ROLES of the master client '<realm>-realm' of every realm named (default: $READER_REALMS; missing realms are skipped).
The named realms replace the earlier list; --add keeps the realms the role already covers and adds the named ones.
--discover also adds view-clients of 'master-realm', so that Canarealm can report realms the reader cannot read.
Idempotent; never changes an existing secret; does not touch the watched realms. --remove deletes the client and the role."

mode=setup
discover=no
add=no
realms=()
while [ "$#" -gt 0 ]; do
    case "$1" in
        -h | --help) usage "$SYNOPSIS" "$DESCRIPTION" ;;
        --remove) mode=remove ;;
        --discover) discover=yes ;;
        --add) add=yes ;;
        -*) die "unknown argument '$1' (try --help)" ;;
        *) realms+=("$1") ;;
    esac
    shift
done
[ "${#realms[@]}" -gt 0 ] || read -r -a realms <<<"$READER_REALMS"
require_tools

master_api() {
    local method="$1" rel="$2"
    shift 2
    kc_call "$method" "$MASTER_API$rel" -H "Authorization: Bearer $token" -H "Accept: application/json" "$@"
}

master_api_json() {
    master_api "$1" "$2" -H "Content-Type: application/json" --data-binary "$3"
}

master_client_uuid() {
    master_api GET "/clients?clientId=$(urlencode "$1")"
    expect_status "find client $1 in the master realm" 200
    printf '%s' "$KC_BODY" | jq -r '.[0].id // empty'
}

role_refs() {
    local client="$1" uuid role refs="[]"
    shift
    uuid=$(master_client_uuid "$client")
    [ -n "$uuid" ] || return 1
    for role in "$@"; do
        master_api GET "/clients/$uuid/roles/$(urlencode "$role")"
        expect_status "read role $role of client $client" 200
        refs=$(printf '%s' "$refs" | jq -c --argjson r "$(printf '%s' "$KC_BODY" | jq -c '{id, name}')" '. + [$r]')
    done
    printf '%s' "$refs"
}

sync_list() {
    local what="$1" rel="$2" want="$3" current extra missing
    master_api GET "$rel"
    expect_status "read $what" 200
    current="$KC_BODY"
    extra=$(printf '%s' "$current" | jq -c --argjson w "$want" '[.[] | select(.id as $i | ($w | map(.id) | index($i)) | not) | {id, name}]')
    missing=$(printf '%s' "$want" | jq -c --argjson c "$current" '[.[] | select(.id as $i | ($c | map(.id) | index($i)) | not)]')
    if [ "$extra" != "[]" ]; then
        master_api_json DELETE "$rel" "$extra"
        expect_status "remove roles from $what" 204
        info "  $what: removed $(printf '%s' "$extra" | jq -r '"\(length): " + (map(.name) | unique | join(", "))')"
    fi
    if [ "$missing" != "[]" ]; then
        master_api_json POST "$rel" "$missing"
        expect_status "add roles to $what" 204
        info "  $what: added $(printf '%s' "$missing" | jq -r '"\(length): " + (map(.name) | unique | join(", "))')"
    fi
    if [ "$extra" = "[]" ] && [ "$missing" = "[]" ]; then
        info "  $what: already as wanted ($(printf '%s' "$want" | jq 'length') roles) - nothing to do"
    fi
}

info "setup-master-reader: client '$MASTER_READER_CLIENT_ID' and role '$MASTER_READER_ROLE' in the master realm, $mode"
token=$(admin_token)
rc=$(master_client_uuid "$MASTER_READER_CLIENT_ID")

if [ "$mode" = remove ]; then
    if [ -n "$rc" ]; then
        master_api DELETE "/clients/$rc"
        expect_status "delete client $MASTER_READER_CLIENT_ID" 204
        info "  deleted client '$MASTER_READER_CLIENT_ID'"
    fi
    master_api GET "/roles/$(urlencode "$MASTER_READER_ROLE")"
    if [ "$KC_STATUS" = 200 ]; then
        master_api DELETE "/roles/$(urlencode "$MASTER_READER_ROLE")"
        expect_status "delete role $MASTER_READER_ROLE" 204
        info "  deleted role '$MASTER_READER_ROLE'"
    fi
    info "REMOVED: no master reader in this lab"
    exit 0
fi

settings='{"enabled":true,"protocol":"openid-connect","publicClient":false,"bearerOnly":false,
"clientAuthenticatorType":"client-secret","serviceAccountsEnabled":true,"standardFlowEnabled":false,
"implicitFlowEnabled":false,"directAccessGrantsEnabled":false,"frontchannelLogout":false,"consentRequired":false,
"fullScopeAllowed":false,"attributes":{"oauth2.device.authorization.grant.enabled":"false",
"oidc.ciba.grant.enabled":"false"}}'
if [ -z "$rc" ]; then
    body=$(printf '%s' "$settings" | jq -c --arg id "$MASTER_READER_CLIENT_ID" --arg s "$MASTER_READER_CLIENT_SECRET" \
        '. + {clientId: $id, secret: $s, name: "Canarealm reader (several realms)",
              description: "Canarealm: read-only access to the watched realms", defaultClientScopes: ["kc-admin-api"],
              optionalClientScopes: []}')
    master_api_json POST /clients "$body"
    expect_status "create client $MASTER_READER_CLIENT_ID" 201
    rc=$(master_client_uuid "$MASTER_READER_CLIENT_ID")
    info "  created client '$MASTER_READER_CLIENT_ID' with the lab secret"
else
    master_api_json PUT "/clients/$rc" "$(printf '%s' "$settings" | jq -c .)"
    expect_status "update client $MASTER_READER_CLIENT_ID" 204
    info "  client '$MASTER_READER_CLIENT_ID' already exists - settings checked, secret not changed"
fi

master_api GET /client-scopes
expect_status "list client scopes of the master realm" 200
admin_scope=$(printf '%s' "$KC_BODY" | jq -r '[.[] | select(.name == "kc-admin-api") | .id][0] // empty')
if [ -n "$admin_scope" ]; then
    master_api PUT "/clients/$rc/default-client-scopes/$admin_scope"
    expect_status "make kc-admin-api a default scope" 204
    info "  client scope kc-admin-api: default scope"
else
    warn "the master realm has no client scope kc-admin-api (Keycloak before 26.8.2) - not needed there"
fi

master_api GET "/roles/$(urlencode "$MASTER_READER_ROLE")"
if [ "$KC_STATUS" = 404 ]; then
    master_api_json POST /roles "$(jq -nc --arg n "$MASTER_READER_ROLE" '{name: $n, description: "Canarealm reader: read-only roles of the watched realms"}')"
    expect_status "create role $MASTER_READER_ROLE" 201
    info "  created master realm role '$MASTER_READER_ROLE'"
    master_api GET "/roles/$(urlencode "$MASTER_READER_ROLE")"
fi
expect_status "read role $MASTER_READER_ROLE" 200
reader_role=$(printf '%s' "$KC_BODY" | jq -c '[{id, name}]')

want="[]"
watched=()
if [ "$add" = yes ]; then
    master_api GET "/roles-by-id/$(printf '%s' "$reader_role" | jq -r '.[0].id')/composites"
    expect_status "read associated roles of $MASTER_READER_ROLE" 200
    want=$(printf '%s' "$KC_BODY" | jq -c '[.[] | {id, name}]')
fi
for realm in "${realms[@]}"; do
    [ "$realm" != master ] || die "watch the master realm with --discover and the roles of master-realm by hand, not through this list"
    if refs=$(role_refs "$realm-realm" $READER_ROLES); then
        want=$(jq -nc --argjson a "$want" --argjson b "$refs" '$a + $b')
        watched+=("$realm")
    else
        warn "realm '$realm' does not exist (no master client '$realm-realm') - skipped"
    fi
done
if [ "$discover" = yes ]; then
    want=$(jq -nc --argjson a "$want" --argjson b "$(role_refs master-realm view-clients)" '$a + $b')
fi
sync_list "associated roles of $MASTER_READER_ROLE" "/roles-by-id/$(printf '%s' "$reader_role" | jq -r '.[0].id')/composites" "$want"

master_api GET "/clients/$rc/service-account-user"
expect_status "read the service account of $MASTER_READER_CLIENT_ID" 200
su=$(printf '%s' "$KC_BODY" | jq -r '.id // empty')
[ -n "$su" ] || die "client $MASTER_READER_CLIENT_ID has no service account user"
sync_list "realm roles of the service account" "/users/$su/role-mappings/realm" "$reader_role"
master_api GET "/users/$su/role-mappings"
expect_status "read the role mappings of the service account" 200
direct=$(printf '%s' "$KC_BODY" | jq -c '[(.clientMappings // {}) | to_entries[] | {client: .key, id: .value.id, roles: [.value.mappings[] | {id, name}]}]')
printf '%s' "$direct" | jq -c '.[]' | while IFS= read -r entry; do
    master_api_json DELETE "/users/$su/role-mappings/clients/$(printf '%s' "$entry" | jq -r .id)" "$(printf '%s' "$entry" | jq -c .roles)"
    expect_status "remove direct client roles of the service account" 204
    info "  service account: removed direct roles of client $(printf '%s' "$entry" | jq -r .client)"
done
sync_list "realm roles in the dedicated scope" "/clients/$rc/scope-mappings/realm" "$reader_role"

reader=$(token_request master grant_type=client_credentials "client_id=$MASTER_READER_CLIENT_ID" \
    "client_secret=$MASTER_READER_CLIENT_SECRET")
kc_call GET "$KC_URL/admin/realms?briefRepresentation=true" -H "Authorization: Bearer $reader" -H "Accept: application/json"
if [ "${#watched[@]}" -gt 0 ]; then
    expect_status "list realms with the reader token" 200
fi
readable=$(printf '%s' "$KC_BODY" | jq -r '[.[]? | .realm] | sort | join(" ")' 2>/dev/null || true)
info "  reader token: readable realms: ${readable:-none}"
kc_call GET "$MASTER_API/users" -H "Authorization: Bearer $reader" -H "Accept: application/json"
expect_status "the reader must not read the users of the master realm" 403
info "READY: Canarealm can read realms '${watched[*]:-}' with client '$MASTER_READER_CLIENT_ID' of the master realm"
info "       (token at $KC_URL/realms/master/protocol/openid-connect/token)"
