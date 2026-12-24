#!/usr/bin/env bash
set -euo pipefail
. "$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

WRITER_CLIENT_ID="${WRITER_CLIENT_ID:-canarealm-writer}"
WRITER_CLIENT_SECRET="${WRITER_CLIENT_SECRET:-canarealm-writer-lab-secret}"
WRITER_ROLES="${WRITER_ROLES:-manage-clients manage-realm manage-identity-providers}"
MASTER_API="$KC_URL/admin/realms/master"

SYNOPSIS="${0##*/} [--remove]"
DESCRIPTION="Creates the confidential client '$WRITER_CLIENT_ID' in the master realm for the Pro guided undo, with
the service-account roles '$WRITER_ROLES' of the master client '$KC_REALM-realm' and nothing else.
The realm '$KC_REALM' itself is not changed, so its snapshot hashes stay the same. Idempotent: a second run only
corrects the settings and roles and never changes the secret. --remove deletes the client again.

The lab configuration (docker/keycloak/canarealm/application-local.yml) already names this client and its lab
secret. Without a Canarealm Pro license, and in a build from the community source, Canarealm never uses it."

writer_mode=setup
while [ "$#" -gt 0 ]; do
    case "$1" in
        -h | --help) usage "$SYNOPSIS" "$DESCRIPTION" ;;
        --remove) writer_mode=remove ;;
        *) die "unknown argument '$1' (try --help)" ;;
    esac
    shift
done
require_tools

master_api() {
    local method="$1" path="$2"
    shift 2
    kc_call "$method" "$MASTER_API$path" -H "Authorization: Bearer $token" -H "Accept: application/json" "$@"
}

master_api_json() {
    master_api "$1" "$2" -H "Content-Type: application/json" --data-binary "$3"
}

writer_uuid() {
    master_api GET "/clients?clientId=$(urlencode "$WRITER_CLIENT_ID")"
    expect_status "find client $WRITER_CLIENT_ID in the master realm" 200
    printf '%s' "$KC_BODY" | jq -r '.[0].id // empty'
}

sync_roles() {
    local what="$1" path="$2" want="$3" current extra missing
    master_api GET "$path"
    expect_status "read $what" 200
    current="$KC_BODY"
    extra=$(printf '%s' "$current" | jq -c --argjson w "$want" '[.[] | select(.id as $i | ($w | map(.id) | index($i)) | not) | {id, name}]')
    missing=$(printf '%s' "$want" | jq -c --argjson c "$current" '[.[] | select(.id as $i | ($c | map(.id) | index($i)) | not)]')
    if [ "$extra" != "[]" ]; then
        master_api_json DELETE "$path" "$extra"
        expect_status "remove roles from $what" 204
        info "  $what: removed $(printf '%s' "$extra" | jq -r 'map(.name) | join(", ")')"
    fi
    if [ "$missing" != "[]" ]; then
        master_api_json POST "$path" "$missing"
        expect_status "add roles to $what" 204
        info "  $what: added $(printf '%s' "$missing" | jq -r 'map(.name) | join(", ")')"
    fi
    if [ "$extra" = "[]" ] && [ "$missing" = "[]" ]; then
        info "  $what: already $(printf '%s' "$want" | jq -r 'if length == 0 then "none" else map(.name) | join(", ") end') - nothing to do"
    fi
}

info "setup-writer: client '$WRITER_CLIENT_ID' in the master realm for realm '$KC_REALM', $writer_mode"
token=$(admin_token)
wc=$(writer_uuid)

if [ "$writer_mode" = remove ]; then
    if [ -z "$wc" ]; then
        info "  client '$WRITER_CLIENT_ID' does not exist - nothing to do"
    else
        master_api DELETE "/clients/$wc"
        expect_status "delete client $WRITER_CLIENT_ID" 204
        info "  deleted client '$WRITER_CLIENT_ID'"
    fi
    info "REMOVED: Canarealm Undo has no writer account in this lab"
    exit 0
fi

settings='{"enabled":true,"protocol":"openid-connect","publicClient":false,"bearerOnly":false,
"clientAuthenticatorType":"client-secret","serviceAccountsEnabled":true,"standardFlowEnabled":false,
"implicitFlowEnabled":false,"directAccessGrantsEnabled":false,"frontchannelLogout":false,"consentRequired":false,
"fullScopeAllowed":false,"attributes":{"oauth2.device.authorization.grant.enabled":"false",
"oidc.ciba.grant.enabled":"false"}}'
if [ -z "$wc" ]; then
    body=$(printf '%s' "$settings" | jq -c --arg id "$WRITER_CLIENT_ID" --arg s "$WRITER_CLIENT_SECRET" --arg r "$KC_REALM" \
        '. + {clientId: $id, secret: $s, name: "Canarealm writer (Undo)",
              description: ("Canarealm Undo: changes realm " + $r + " back after a risky change"),
              defaultClientScopes: ["kc-admin-api"], optionalClientScopes: []}')
    master_api_json POST /clients "$body"
    expect_status "create client $WRITER_CLIENT_ID" 201
    wc=$(writer_uuid)
    [ -n "$wc" ] || die "client $WRITER_CLIENT_ID was created but cannot be read back"
    info "  created client '$WRITER_CLIENT_ID' with the lab secret"
else
    master_api_json PUT "/clients/$wc" "$(printf '%s' "$settings" | jq -c .)"
    expect_status "update client $WRITER_CLIENT_ID" 204
    info "  client '$WRITER_CLIENT_ID' already exists - settings checked, secret not changed"
fi

master_api GET /client-scopes
expect_status "list client scopes of the master realm" 200
admin_scope=$(printf '%s' "$KC_BODY" | jq -r '[.[] | select(.name == "kc-admin-api") | .id][0] // empty')
if [ -n "$admin_scope" ]; then
    master_api GET "/clients/$wc/default-client-scopes"
    expect_status "read default client scopes of $WRITER_CLIENT_ID" 200
    if printf '%s' "$KC_BODY" | jq -e 'any(.[]; .name == "kc-admin-api")' >/dev/null; then
        info "  client scope kc-admin-api: already a default scope - nothing to do"
    else
        master_api PUT "/clients/$wc/default-client-scopes/$admin_scope"
        expect_status "add client scope kc-admin-api" 204
        info "  client scope kc-admin-api: now a default scope"
    fi
else
    warn "the master realm has no client scope kc-admin-api (Keycloak before 26.8.2) - not needed there"
fi

master_api GET "/clients/$wc/service-account-user"
expect_status "read the service account of $WRITER_CLIENT_ID" 200
wu=$(printf '%s' "$KC_BODY" | jq -r '.id // empty')
[ -n "$wu" ] || die "client $WRITER_CLIENT_ID has no service account user"

sync_roles "realm roles of the service account" "/users/$wu/role-mappings/realm" "[]"

master_api GET "/clients?clientId=$(urlencode "$KC_REALM-realm")"
expect_status "find client $KC_REALM-realm in the master realm" 200
rc=$(printf '%s' "$KC_BODY" | jq -r '.[0].id // empty')
[ -n "$rc" ] || die "the master realm has no client '$KC_REALM-realm' - does realm '$KC_REALM' exist?"

want="[]"
for role in $WRITER_ROLES; do
    master_api GET "/clients/$rc/roles/$(urlencode "$role")"
    expect_status "read role $role of client $KC_REALM-realm" 200
    want=$(printf '%s' "$want" | jq -c --argjson r "$(printf '%s' "$KC_BODY" | jq -c '{id, name}')" '. + [$r]')
done
sync_roles "$KC_REALM-realm roles of the service account" "/users/$wu/role-mappings/clients/$rc" "$want"
sync_roles "$KC_REALM-realm roles in the dedicated scope" "/clients/$wc/scope-mappings/clients/$rc" "$want"

writer_token=$(token_request master grant_type=client_credentials "client_id=$WRITER_CLIENT_ID" \
    "client_secret=$WRITER_CLIENT_SECRET")
kc_call GET "$KC_ADMIN_API/client-scopes" -H "Authorization: Bearer $writer_token" -H "Accept: application/json"
expect_status "read the client scopes of realm $KC_REALM with the writer token" 200
kc_call GET "$MASTER_API/clients" -H "Authorization: Bearer $writer_token" -H "Accept: application/json"
expect_status "the writer must not read the master realm" 403
info "  writer token: realm $KC_REALM readable (200), master realm refused (403)"

info "READY: Canarealm Undo can use client '$WRITER_CLIENT_ID' of the master realm (token at"
info "       $KC_URL/realms/master/protocol/openid-connect/token)"
