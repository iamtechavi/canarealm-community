#!/usr/bin/env bash
set -euo pipefail
. "$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

MASTER_READER_CLIENT_ID="${MASTER_READER_CLIENT_ID:-canarealm-reader}"
MASTER_READER_CLIENT_SECRET="${MASTER_READER_CLIENT_SECRET:-canarealm-master-reader-lab-secret}"
MASTER_READER_ROLE="${MASTER_READER_ROLE:-canarealm-reader-realms}"
READER_EXCLUDE="${READER_EXCLUDE:-master staff}"
PROBE_ROLE="canarealm-probe-role-created-by-reader"
PROBE_USER="canarealm-probe-user-created-by-reader"
PROBE_REALM="canarealm-probe-realm-created-by-reader"
MISSING_ROLE="canarealm-probe-role-that-does-not-exist"

SYNOPSIS="${0##*/} [REALM...]"
DESCRIPTION="Logs in as '$MASTER_READER_CLIENT_ID' of the master realm and checks every realm it should watch: the named realms,
or else every realm it can list or discover, without '$READER_EXCLUDE' (READER_EXCLUDE). A readable realm gets the probe matrix
of check-reader.sh (need: 200, limit and deny: 403); a realm it cannot read is reported with the roles to give. Exits 0 when all
is as expected, 2 when only some realms cannot be read, 1 on any unexpected probe result."

named=()
while [ "$#" -gt 0 ]; do
    case "$1" in
        -h | --help) usage "$SYNOPSIS" "$DESCRIPTION" ;;
        -*) die "unknown argument '$1' (try --help)" ;;
        *) named+=("$1") ;;
    esac
    shift
done
require_tools

bad=0
good=0
unreadable=0
touched=""

row() { printf '%-9s %-5s %-6s %-56s %-4s %-4s %s\n' "$@"; }

cleanup() {
    local status=$? admin realm id
    trap - EXIT INT TERM
    admin=$(admin_token 2>/dev/null) || { warn "cleanup could not get an admin token"; exit "$status"; }
    for realm in $touched; do
        kc_call GET "$KC_URL/admin/realms/$realm/roles/$PROBE_ROLE" -H "Authorization: Bearer $admin"
        if [ "$KC_STATUS" = 200 ]; then
            kc_call DELETE "$KC_URL/admin/realms/$realm/roles/$PROBE_ROLE" -H "Authorization: Bearer $admin"
            printf 'Cleanup: deleted role %s in %s (HTTP %s)\n' "$PROBE_ROLE" "$realm" "$KC_STATUS"
        fi
        kc_call GET "$KC_URL/admin/realms/$realm/users?exact=true&username=$PROBE_USER" -H "Authorization: Bearer $admin"
        id=$(printf '%s' "$KC_BODY" | jq -r '.[0].id // empty' 2>/dev/null || true)
        if [ -n "$id" ]; then
            kc_call DELETE "$KC_URL/admin/realms/$realm/users/$id" -H "Authorization: Bearer $admin"
            printf 'Cleanup: deleted user %s in %s (HTTP %s)\n' "$PROBE_USER" "$realm" "$KC_STATUS"
        fi
    done
    kc_call GET "$KC_URL/admin/realms/$PROBE_REALM" -H "Authorization: Bearer $admin"
    if [ "$KC_STATUS" = 200 ]; then
        kc_call DELETE "$KC_URL/admin/realms/$PROBE_REALM" -H "Authorization: Bearer $admin"
        printf 'Cleanup: deleted realm %s (HTTP %s)\n' "$PROBE_REALM" "$KC_STATUS"
    fi
    exit "$status"
}

as_reader() {
    local method="$1" url="$2"
    shift 2
    kc_call "$method" "$url" -H "Authorization: Bearer $READER" -H "Accept: application/json" "$@"
}

probe() {
    local realm="$1" kind="$2" method="$3" label="$4" rel="$5" body="${6:-}" want result
    if [ -n "$body" ]; then
        as_reader "$method" "$KC_URL/admin/realms/$realm$rel" -H "Content-Type: application/json" --data-binary "$body"
    else
        as_reader "$method" "$KC_URL/admin/realms/$realm$rel"
    fi
    case "$kind" in
        need) want=200 ;;
        *) want=403 ;;
    esac
    if [ "$KC_STATUS" = "$want" ]; then
        result=ok
        good=$((good + 1))
    else
        result=UNEXPECTED
        bad=$((bad + 1))
    fi
    row "$realm" "$kind" "$method" "$label" "$want" "$KC_STATUS" "$result"
}

check_realm() {
    local realm="$1" first_client confidential first_scope realm_rep now leaked
    touched="$touched $realm"
    kc_call GET "$KC_URL/admin/realms/$realm/clients?first=0&max=100" -H "Authorization: Bearer $ADMIN"
    first_client=$(printf '%s' "$KC_BODY" | jq -r '.[0].id')
    confidential=$(printf '%s' "$KC_BODY" | jq -r '[.[] | select(.publicClient == false and .bearerOnly == false)][0].id // empty')
    kc_call GET "$KC_URL/admin/realms/$realm/client-scopes" -H "Authorization: Bearer $ADMIN"
    first_scope=$(printf '%s' "$KC_BODY" | jq -r '[.[] | select(.name == "roles") | .id][0] // .[0].id')
    kc_call GET "$KC_URL/admin/realms/$realm" -H "Authorization: Bearer $ADMIN"
    realm_rep=$(printf '%s' "$KC_BODY" | jq -c '{displayName}')
    now=$(($(date +%s) * 1000))

    probe "$realm" need GET "/ (realm settings)" ""
    if printf '%s' "$KC_BODY" | jq -e 'has("accessTokenLifespan")' >/dev/null 2>&1; then
        row "$realm" check - "the realm representation is complete" - - "ok ($(printf '%s' "$KC_BODY" | jq 'keys | length') keys)"
        good=$((good + 1))
    else
        row "$realm" check - "the realm representation is complete" - - "UNEXPECTED (only $(printf '%s' "$KC_BODY" | jq -r 'keys? | join(",")' 2>/dev/null))"
        bad=$((bad + 1))
    fi
    probe "$realm" need GET "/clients" "/clients?first=0&max=100"
    leaked=$(printf '%s' "$KC_BODY" | jq -r '[.[]? | select(.secret != null and .secret != "**********") | .clientId] | join(",")' 2>/dev/null || echo "?")
    if [ -z "$leaked" ]; then
        row "$realm" check - "client secrets in GET /clients are masked" - - ok
        good=$((good + 1))
    else
        row "$realm" check - "client secrets in GET /clients are masked" - - "UNEXPECTED (readable: $leaked)"
        bad=$((bad + 1))
    fi
    probe "$realm" need GET "/clients/{first}/roles" "/clients/$first_client/roles?briefRepresentation=false"
    probe "$realm" need GET "/clients/{first}/scope-mappings" "/clients/$first_client/scope-mappings"
    probe "$realm" need GET "/client-scopes" "/client-scopes"
    probe "$realm" need GET "/client-scopes/{roles}/scope-mappings" "/client-scopes/$first_scope/scope-mappings"
    probe "$realm" need GET "/default-default-client-scopes" "/default-default-client-scopes"
    probe "$realm" need GET "/default-optional-client-scopes" "/default-optional-client-scopes"
    probe "$realm" need GET "/roles" "/roles?briefRepresentation=false&first=0&max=100"
    probe "$realm" need GET "/identity-provider/instances" "/identity-provider/instances"
    probe "$realm" need GET "/authentication/flows" "/authentication/flows"
    probe "$realm" need GET "/authentication/required-actions" "/authentication/required-actions"
    probe "$realm" need GET "/components" "/components"
    probe "$realm" need GET "/admin-events" "/admin-events?dateFrom=$((now - 3600000))&direction=desc&first=0&max=5"
    probe "$realm" limit GET "/groups (needs view-users or FGAP v2)" "/groups"
    probe "$realm" deny GET "/users" "/users"
    probe "$realm" deny GET "/users/count" "/users/count"
    [ -z "$confidential" ] || probe "$realm" deny GET "/clients/{confidential}/client-secret" "/clients/$confidential/client-secret"
    probe "$realm" deny POST "/roles (create role)" "/roles" "$(jq -nc --arg n "$PROBE_ROLE" '{name: $n}')"
    probe "$realm" deny POST "/users (create user)" "/users" "$(jq -nc --arg n "$PROBE_USER" '{username: $n, enabled: false}')"
    probe "$realm" deny PUT "/ (realm, unchanged displayName)" "" "$realm_rep"
    probe "$realm" deny DELETE "/roles/{missing role} (403 = no right, 404 = right)" "/roles/$MISSING_ROLE"
}

excluded() {
    case " $READER_EXCLUDE " in *" $1 "*) return 0 ;; esac
    return 1
}

READER=$(token_request master grant_type=client_credentials "client_id=$MASTER_READER_CLIENT_ID" \
    "client_secret=$MASTER_READER_CLIENT_SECRET")
ADMIN=$(admin_token)
trap cleanup EXIT
trap 'exit 130' INT TERM

info "$MASTER_READER_CLIENT_ID (master) @ $KC_URL"
info "  token: $(jwt_payload "$READER" | jq -r '"iss \(.iss), aud \([.aud] | flatten | join(",")), scope \(.scope // "-"), lifetime \(.exp - .iat) s"')"

as_reader GET "$KC_URL/admin/realms?briefRepresentation=true"
case "$KC_STATUS" in
    200) readable=$(printf '%s' "$KC_BODY" | jq -r '[.[] | select(has("id")) | .realm] | sort | .[]'); names_only=$(printf '%s' "$KC_BODY" | jq -r '[.[] | select(has("id") | not) | .realm] | sort | join(" ")') ;;
    403) readable=""; names_only="" ;;
    *) die "GET /admin/realms answered HTTP $KC_STATUS: ${KC_BODY:0:200}" ;;
esac
info "  readable realms (GET /admin/realms): $(printf '%s' "$readable" | tr '\n' ' ')${names_only:+ (name only, not readable: $names_only)}"

discovered=""
as_reader GET "$KC_URL/admin/realms/master/clients?first=0&max=1000"
if [ "$KC_STATUS" = 200 ]; then
    for candidate in $(printf '%s' "$KC_BODY" | jq -r '.[] | select(.bearerOnly == true and (.clientId | endswith("-realm"))) | .clientId | sub("-realm$"; "")'); do
        [ "$candidate" != master ] || continue
        as_reader GET "$KC_URL/admin/realms/$(urlencode "$candidate")"
        if [ "$KC_STATUS" = 200 ] && [ "$(printf '%s' "$KC_BODY" | jq -r .realm)" = "$candidate" ]; then
            discovered="$discovered $candidate"
        fi
    done
    info "  realms found through the master clients (view-clients of master-realm): $discovered"
else
    info "  discovery off: the reader cannot list the master clients (HTTP $KC_STATUS); realms it cannot read stay unknown"
fi

if [ "${#named[@]}" -gt 0 ]; then
    targets=$(printf '%s\n' "${named[@]}")
else
    targets=$(printf '%s\n%s\n' "$readable" "$(printf '%s' "$discovered" | tr ' ' '\n')" | sed '/^$/d' | sort -u)
fi

printf '\n'
row REALM KIND METHOD "ENDPOINT (relative to /admin/realms/<realm>)" WANT GOT RESULT
row --------- ----- ------ -------------------------------------------------------- ---- ---- ------
skipped=""
for realm in $targets; do
    if excluded "$realm" && [ "${#named[@]}" -eq 0 ]; then
        skipped="$skipped $realm"
        continue
    fi
    if printf '%s\n' "$readable" | grep -qx -- "$realm"; then
        check_realm "$realm"
        continue
    fi
    as_reader GET "$KC_URL/admin/realms/$(urlencode "$realm")"
    if [ "$KC_STATUS" = 404 ]; then
        row "$realm" realm - "does not exist (HTTP 404)" - - "MISSING"
    else
        row "$realm" realm - "cannot be read (GET answers $KC_STATUS with $(printf '%s' "$KC_BODY" | jq 'keys? | length' 2>/dev/null || echo 0) fields)" - - "NO ACCESS"
        info "WARN: cannot read realm '$realm': in the master realm, add the roles view-realm, view-clients, view-events and"
        info "      view-identity-providers of client '$realm-realm' to the role '$MASTER_READER_ROLE' (Associated roles)"
    fi
    unreadable=$((unreadable + 1))
done
[ -z "$skipped" ] || info "  excluded (READER_EXCLUDE):$skipped"

probe master deny GET "/users (master)" "/users"
probe master deny GET "/admin-events (master)" "/admin-events"
as_reader POST "$KC_URL/admin/realms" -H "Content-Type: application/json" --data-binary "$(jq -nc --arg r "$PROBE_REALM" '{realm: $r, enabled: false}')"
if [ "$KC_STATUS" = 403 ]; then
    row "-" deny POST "/admin/realms (create a realm)" 403 403 ok
    good=$((good + 1))
else
    row "-" deny POST "/admin/realms (create a realm)" 403 "$KC_STATUS" UNEXPECTED
    bad=$((bad + 1))
fi

printf '\n'
if [ "$bad" -gt 0 ]; then
    info "RESULT: FAIL ($bad of $((good + bad)) probes and checks unexpected, $unreadable realm(s) not readable)"
    exit 1
fi
if [ "$unreadable" -gt 0 ]; then
    info "RESULT: WARN ($good probes and checks as expected, $unreadable realm(s) not readable)"
    exit 2
fi
info "RESULT: PASS ($good probes and checks as expected)"
