#!/usr/bin/env bash
set -euo pipefail

KC_URL="${KC_URL:-http://localhost:8180}"
KC_URL="${KC_URL%/}"
KC_MANAGEMENT_URL="${KC_MANAGEMENT_URL:-http://localhost:9100}"
KC_MANAGEMENT_URL="${KC_MANAGEMENT_URL%/}"
KC_REALM="${KC_REALM:-shop}"
KC_ADMIN_USERNAME="${KC_ADMIN_USERNAME:-admin}"
KC_ADMIN_PASSWORD="${KC_ADMIN_PASSWORD:-admin}"

USER_LOGIN_CLIENT_ID="${USER_LOGIN_CLIENT_ID:-shop-web}"
CANARY_CLIENT_ID="${CANARY_CLIENT_ID:-canarealm-canary}"
CANARY_CLIENT_SECRET="${CANARY_CLIENT_SECRET:-canarealm-canary-lab-secret}"
READER_CLIENT_ID="${READER_CLIENT_ID:-canarealm-reader}"
READER_CLIENT_SECRET="${READER_CLIENT_SECRET:-canarealm-reader-lab-secret}"

INCIDENT_ROLE="${INCIDENT_ROLE:-SALES_MANAGER}"
INCIDENT_CLIENT_SCOPE="${INCIDENT_CLIENT_SCOPE:-roles}"

LAB_USERS="alice bob carol"
KC_ADMIN_API="$KC_URL/admin/realms/$KC_REALM"
LAB_SCRIPTS_DIR="$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
LAB_NL='
'
LAB_TAB=$'\t'

info() { printf '%s\n' "$*"; }
warn() { printf 'WARN: %s\n' "$*" >&2; }
die() {
    printf 'ERROR: %s\n' "$*" >&2
    exit 1
}

usage() {
    printf 'Usage: %s\n%s\n' "$1" "$2"
    exit 0
}

no_args() {
    local synopsis="$1" description="$2"
    shift 2
    [ "$#" -eq 0 ] && return 0
    case "$1" in
        -h | --help) usage "$synopsis" "$description" ;;
        *) die "unknown argument '$1' (try --help)" ;;
    esac
}

require_tools() {
    local tool
    for tool in curl jq base64; do
        command -v "$tool" >/dev/null 2>&1 || die "'$tool' is required but not installed"
    done
}

kc_call() {
    local method="$1" url="$2" out
    shift 2
    if ! out=$(curl -sS --max-time 30 -X "$method" -w "${LAB_NL}%{http_code}" "$@" "$url" 2>&1); then
        out="${out%"${LAB_NL}000"}"
        KC_STATUS="000"
        KC_BODY="${out%"$LAB_NL"}"
        return 0
    fi
    KC_STATUS="${out##*"$LAB_NL"}"
    KC_BODY="${out%"$LAB_NL"*}"
    return 0
}

kc_api() {
    local method="$1" path="$2" token="$3"
    shift 3
    kc_call "$method" "$KC_ADMIN_API$path" -H "Authorization: Bearer $token" -H "Accept: application/json" "$@"
}

kc_api_json() {
    local method="$1" path="$2" token="$3" body="$4"
    kc_api "$method" "$path" "$token" -H "Content-Type: application/json" --data-binary "$body"
}

expect_status() {
    local what="$1" code
    shift
    for code in "$@"; do
        [ "$KC_STATUS" = "$code" ] && return 0
    done
    die "$what: expected HTTP $* but got $KC_STATUS: ${KC_BODY:0:400}"
}

urlencode() {
    jq -rn --arg v "$1" '$v | @uri'
}

token_request() {
    local realm="$1" field
    shift
    local -a form=()
    for field in "$@"; do
        form+=(--data-urlencode "$field")
    done
    kc_call POST "$KC_URL/realms/$realm/protocol/openid-connect/token" "${form[@]}"
    [ "$KC_STATUS" = "200" ] || die "token request to realm '$realm' failed (HTTP $KC_STATUS): ${KC_BODY:0:400}"
    printf '%s' "$KC_BODY" | jq -er '.access_token' || die "no access_token in the token response"
}

admin_token() {
    token_request master grant_type=password client_id=admin-cli \
        "username=$KC_ADMIN_USERNAME" "password=$KC_ADMIN_PASSWORD"
}

lab_password() {
    case "$1" in
        alice | bob | carol) printf '%s-lab-password' "$1" ;;
        *) die "no lab password known for user '$1'" ;;
    esac
}

user_token() {
    local user="$1" password="${2:-}"
    [ -n "$password" ] || password="$(lab_password "$user")"
    token_request "$KC_REALM" grant_type=password "client_id=$USER_LOGIN_CLIENT_ID" scope=openid \
        "username=$user" "password=$password"
}

client_token() {
    token_request "$KC_REALM" grant_type=client_credentials "client_id=$1" "client_secret=$2"
}

canary_token() { client_token "$CANARY_CLIENT_ID" "$CANARY_CLIENT_SECRET"; }
reader_token() { client_token "$READER_CLIENT_ID" "$READER_CLIENT_SECRET"; }

principal_token() {
    case "$1" in
        canary) canary_token ;;
        reader) reader_token ;;
        *) user_token "$1" ;;
    esac
}

b64url_decode() {
    local s
    s=$(printf '%s' "$1" | tr '_-' '/+')
    case $((${#s} % 4)) in
        0) ;;
        2) s="$s==" ;;
        3) s="$s=" ;;
        *) die "invalid base64url input (length ${#s})" ;;
    esac
    printf '%s' "$s" | base64 --decode 2>/dev/null || printf '%s' "$s" | base64 -D
}

jwt_payload() {
    local payload_part json
    payload_part=$(printf '%s' "$1" | cut -d. -f2)
    [ -n "$payload_part" ] || die "not a JWT"
    json=$(b64url_decode "$payload_part")
    printf '%s' "$json" | jq -e . >/dev/null 2>&1 || die "JWT payload is not JSON"
    printf '%s\n' "$json"
}

read_claims() {
    local tsv
    tsv=$(printf '%s' "$1" | jq -r '
        def csv: if length == 0 then "-" else join(",") end;
        [ (if has("realm_access") then "yes" else "no" end),
          (if has("resource_access") then "yes" else "no" end),
          ((.realm_access.roles // []) | sort | csv),
          ((.resource_access // {}) | keys | csv),
          ([.aud // empty] | flatten | csv) ]
        | @tsv') || die "cannot read the token claims"
    IFS="$LAB_TAB" read -r CLAIM_REALM_ACCESS CLAIM_RESOURCE_ACCESS CLAIM_REALM_ROLES CLAIM_RESOURCE_KEYS CLAIM_AUD <<EOF
$tsv
EOF
}

client_scope_id() {
    local name="$1" token="$2" id
    kc_api GET /client-scopes "$token"
    expect_status "list client scopes" 200
    id=$(printf '%s' "$KC_BODY" | jq -r --arg n "$name" '[.[] | select(.name == $n) | .id][0] // empty')
    [ -n "$id" ] || die "client scope '$name' not found in realm '$KC_REALM'"
    printf '%s' "$id"
}

client_uuid() {
    local client_id="$1" token="$2" query id
    query=$(urlencode "$client_id")
    kc_api GET "/clients?clientId=$query" "$token"
    expect_status "find client $client_id" 200
    id=$(printf '%s' "$KC_BODY" | jq -r '.[0].id // empty')
    [ -n "$id" ] || die "client '$client_id' not found in realm '$KC_REALM'"
    printf '%s' "$id"
}

user_id() {
    local username="$1" token="$2" query
    query=$(urlencode "$username")
    kc_api GET "/users?exact=true&username=$query" "$token"
    expect_status "find user $username" 200
    printf '%s' "$KC_BODY" | jq -r '.[0].id // empty'
}

realm_role_path() {
    local encoded
    encoded=$(urlencode "$1")
    printf '/roles/%s' "$encoded"
}

realm_role_json() {
    local name="$1" token="$2" path
    path=$(realm_role_path "$name")
    kc_api GET "$path" "$token"
    case "$KC_STATUS" in
        200) printf '%s' "$KC_BODY" ;;
        404) ;;
        *) expect_status "get realm role $name" 200 404 ;;
    esac
}

scope_has_realm_role() {
    local scope_id="$1" role="$2" token="$3"
    kc_api GET "/client-scopes/$scope_id/scope-mappings/realm" "$token"
    expect_status "read realm scope mappings of client scope $scope_id" 200
    printf '%s' "$KC_BODY" | jq -e --arg r "$role" 'any(.[]; .name == $r)' >/dev/null
}

remove_scope_realm_role() {
    local scope_id="$1" role="$2" token="$3" mapping
    kc_api GET "/client-scopes/$scope_id/scope-mappings/realm" "$token"
    expect_status "read realm scope mappings of client scope $scope_id" 200
    mapping=$(printf '%s' "$KC_BODY" | jq -c --arg r "$role" '[.[] | select(.name == $r) | {id, name}]')
    [ "$mapping" != "[]" ] || return 1
    kc_api_json DELETE "/client-scopes/$scope_id/scope-mappings/realm" "$token" "$mapping"
    expect_status "remove $role from the realm scope mapping of client scope $scope_id" 204
}
