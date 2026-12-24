#!/usr/bin/env bash
set -euo pipefail
. "$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

RISKY_IDP_ALIAS="${RISKY_IDP_ALIAS:-lab-risky-idp}"
SHOP_API_CLIENT_SECRET="${SHOP_API_CLIENT_SECRET:-shop-api-lab-secret}"

SYNOPSIS="${0##*/} <rule> [--undo | --prepare | --fix]"
DESCRIPTION="Makes one risky change in realm '$KC_REALM' so that a Canarealm Pro risk rule opens a problem at the next
check, or undoes it with --undo. Name the rule by its number, its id or its short name. Every step is idempotent, and
after --undo the realm is back to the lab import.

  4  wildcard-redirect  wildcard-redirect-uri     adds '*' to the redirect URIs of client shop-web (DANGER)
  5  legacy-grants      legacy-grant-enabled      turns on direct access grants of client shop-api (WARNING)
  6  public-client      client-made-public        makes the confidential client shop-api public (DANGER);
                                                  --undo makes it confidential again with its lab secret
  7  brute-force        brute-force-off           turns brute-force detection off (DANGER). The lab import has it
                                                  off already, so run --prepare first (turns it on) and wait for one
                                                  check. --fix turns it on again, which fixes the problem. --undo
                                                  returns to the lab import, where it is off: when it was on, the next
                                                  check opens the problem again, so accept that one in the web
                                                  interface.
  8  long-tokens        lifetime-increased        gives shop-web its own access token lifespan of 2 hours (WARNING)
  9  admin-role         admin-role-granted        adds realm-management manage-users to default-roles-$KC_REALM, so
                                                  every user gets it (DANGER)
  10 otp-off            password-or-otp-weakened  disables 'Browser - Conditional 2FA' in the browser flow (WARNING)
  11 ssl-none           ssl-not-required          sets Require SSL to none (DANGER)
  12 new-idp            identity-provider         adds the OpenID Connect identity provider '$RISKY_IDP_ALIAS'
                                                  (WARNING); --undo deletes it

The Pro risk rules are part of the official image and need a Canarealm Pro license there. Without them,
for example in a build from the community source, Canarealm only lists these changes as change items."

risky_rule=""
risky_mode=change
while [ "$#" -gt 0 ]; do
    case "$1" in
        -h | --help) usage "$SYNOPSIS" "$DESCRIPTION" ;;
        --undo) risky_mode=undo ;;
        --prepare) risky_mode=prepare ;;
        --fix) risky_mode=fix ;;
        -*) die "unknown argument '$1' (try --help)" ;;
        *)
            [ -z "$risky_rule" ] || die "name one rule only (try --help)"
            risky_rule="$1"
            ;;
    esac
    shift
done
[ -n "$risky_rule" ] || die "name a rule (try --help)"

case "$risky_rule" in
    4 | wildcard-redirect | wildcard-redirect-uri) risky_rule=wildcard-redirect ;;
    5 | legacy-grants | legacy-grant-enabled) risky_rule=legacy-grants ;;
    6 | public-client | client-made-public) risky_rule=public-client ;;
    7 | brute-force | brute-force-off) risky_rule=brute-force ;;
    8 | long-tokens | lifetime-increased) risky_rule=long-tokens ;;
    9 | admin-role | admin-role-granted) risky_rule=admin-role ;;
    10 | otp-off | password-or-otp-weakened) risky_rule=otp-off ;;
    11 | ssl-none | ssl-not-required) risky_rule=ssl-none ;;
    12 | new-idp | identity-provider) risky_rule=new-idp ;;
    *) die "unknown rule '$risky_rule' (try --help)" ;;
esac
if { [ "$risky_mode" = prepare ] || [ "$risky_mode" = fix ]; } && [ "$risky_rule" != brute-force ]; then
    die "--$risky_mode is only needed for brute-force"
fi
require_tools

info "risky-change: realm '$KC_REALM', rule '$risky_rule', $risky_mode"
token=$(admin_token)

client_json() {
    kc_api GET "/clients/$1" "$token"
    expect_status "read client $1" 200
    printf '%s' "$KC_BODY"
}

put_client() {
    kc_api_json PUT "/clients/$1" "$token" "$2"
    expect_status "update client $1" 204
}

put_realm() {
    kc_api_json PUT "" "$token" "$1"
    expect_status "update realm $KC_REALM" 204
}

realm_value() {
    kc_api GET "" "$token"
    expect_status "read realm $KC_REALM" 200
    printf '%s' "$KC_BODY" | jq -c "$1"
}

set_client_field() {
    local client_id="$1" filter="$2" want="$3" id json
    id=$(client_uuid "$client_id" "$token")
    json=$(client_json "$id")
    if [ "$(printf '%s' "$json" | jq -c "$filter")" = "$want" ]; then
        info "  $client_id $filter: already $want - nothing to do"
        return 0
    fi
    put_client "$id" "$(printf '%s' "$json" | jq -c "$filter = $want")"
    info "  $client_id $filter: now $want"
}

set_realm_field() {
    local field="$1" want="$2"
    if [ "$(realm_value ".$field")" = "$want" ]; then
        info "  realm $field: already $want - nothing to do"
        return 0
    fi
    put_realm "{\"$field\":$want}"
    info "  realm $field: now $want"
}

wildcard_redirect() {
    local id json
    id=$(client_uuid shop-web "$token")
    json=$(client_json "$id")
    if [ "$1" = change ]; then
        if printf '%s' "$json" | jq -e '(.redirectUris // []) | index("*")' >/dev/null; then
            info "  shop-web already accepts the redirect URI '*' - nothing to do"
        else
            put_client "$id" "$(printf '%s' "$json" | jq -c '.redirectUris = ((.redirectUris // []) + ["*"])')"
            info "  added '*' to the redirect URIs of shop-web"
        fi
    elif printf '%s' "$json" | jq -e '(.redirectUris // []) | index("*")' >/dev/null; then
        put_client "$id" "$(printf '%s' "$json" | jq -c '.redirectUris -= ["*"]')"
        info "  removed '*' from the redirect URIs of shop-web"
    else
        info "  shop-web has no redirect URI '*' - nothing to do"
    fi
}

legacy_grants() {
    local on=true
    [ "$1" = change ] || on=false
    set_client_field shop-api .directAccessGrantsEnabled "$on"
}

public_client() {
    local id json
    if [ "$1" = change ]; then
        set_client_field shop-api .publicClient true
        return 0
    fi
    id=$(client_uuid shop-api "$token")
    json=$(client_json "$id")
    if printf '%s' "$json" | jq -e '.publicClient == false and ((.attributes // {}) | has("client.secret.creation.time") | not)' \
        >/dev/null; then
        info "  shop-api is confidential - nothing to do"
        return 0
    fi
    put_client "$id" "$(printf '%s' "$json" | jq -c --arg s "$SHOP_API_CLIENT_SECRET" \
        '.publicClient = false | .secret = $s | .attributes["client.secret.creation.time"] = ""')"
    info "  shop-api is confidential again, with its lab secret"
}

brute_force() {
    case "$1" in
        prepare)
            set_realm_field bruteForceProtected true
            info "  wait for one Canarealm check, then run ${0##*/} brute-force"
            ;;
        change)
            if [ "$(realm_value .bruteForceProtected)" = false ]; then
                warn "brute-force detection is already off. Canarealm only reports the change from on to off:"
                warn "run ${0##*/} brute-force --prepare, wait for one check, then run this again"
            fi
            set_realm_field bruteForceProtected false
            ;;
        fix)
            set_realm_field bruteForceProtected true
            info "  run ${0##*/} brute-force --undo afterwards to return to the lab import"
            ;;
        undo)
            if [ "$(realm_value .bruteForceProtected)" = true ]; then
                warn "the lab import has brute-force detection off, so returning to it turns it off: the next check"
                warn "opens the brute-force-off problem again; accept it in the web interface"
            fi
            set_realm_field bruteForceProtected false
            ;;
    esac
}

long_tokens() {
    local id json want=""
    if [ "$1" = change ]; then
        want=7200
    fi
    id=$(client_uuid shop-web "$token")
    json=$(client_json "$id")
    if [ "$(printf '%s' "$json" | jq -r '.attributes["access.token.lifespan"] // ""')" = "$want" ]; then
        info "  shop-web access.token.lifespan: already '$want' - nothing to do"
        return 0
    fi
    put_client "$id" "$(printf '%s' "$json" | jq -c --arg v "$want" '.attributes["access.token.lifespan"] = $v')"
    info "  shop-web access.token.lifespan: now '$want'"
}

admin_role() {
    local rm role mapping path
    rm=$(client_uuid realm-management "$token")
    kc_api GET "/clients/$rm/roles/manage-users" "$token"
    expect_status "read realm-management role manage-users" 200
    role=$(printf '%s' "$KC_BODY" | jq -c '[{id, name}]')
    path="$(realm_role_path "default-roles-$KC_REALM")/composites"
    kc_api GET "$path" "$token"
    expect_status "read the composites of default-roles-$KC_REALM" 200
    mapping=$(printf '%s' "$KC_BODY" | jq -r --arg c "$rm" 'any(.[]; .name == "manage-users" and .containerId == $c)')
    if [ "$1" = change ]; then
        if [ "$mapping" = true ]; then
            info "  default-roles-$KC_REALM already contains manage-users - nothing to do"
        else
            kc_api_json POST "$path" "$token" "$role"
            expect_status "add manage-users to default-roles-$KC_REALM" 204
            info "  added realm-management manage-users to default-roles-$KC_REALM"
        fi
    elif [ "$mapping" = true ]; then
        kc_api_json DELETE "$path" "$token" "$role"
        expect_status "remove manage-users from default-roles-$KC_REALM" 204
        info "  removed realm-management manage-users from default-roles-$KC_REALM"
    else
        info "  default-roles-$KC_REALM does not contain manage-users - nothing to do"
    fi
}

otp_off() {
    local want=DISABLED execution
    [ "$1" = change ] || want=CONDITIONAL
    kc_api GET /authentication/flows/browser/executions "$token"
    expect_status "read the executions of the browser flow" 200
    execution=$(printf '%s' "$KC_BODY" | jq -c '[.[] | select(.displayName == "Browser - Conditional 2FA")][0] // empty')
    [ -n "$execution" ] || die "the browser flow has no 'Browser - Conditional 2FA' step"
    if [ "$(printf '%s' "$execution" | jq -r .requirement)" = "$want" ]; then
        info "  'Browser - Conditional 2FA': already $want - nothing to do"
        return 0
    fi
    kc_api_json PUT /authentication/flows/browser/executions "$token" \
        "$(printf '%s' "$execution" | jq -c --arg r "$want" '.requirement = $r')"
    expect_status "update the browser flow" 202 204
    info "  'Browser - Conditional 2FA': now $want"
}

ssl_none() {
    if [ "$1" = change ]; then
        set_realm_field sslRequired '"none"'
    else
        set_realm_field sslRequired '"external"'
    fi
}

new_idp() {
    local alias_path body
    alias_path="/identity-provider/instances/$(urlencode "$RISKY_IDP_ALIAS")"
    kc_api GET "$alias_path" "$token"
    expect_status "read identity provider $RISKY_IDP_ALIAS" 200 404
    if [ "$1" = change ]; then
        if [ "$KC_STATUS" = 200 ]; then
            info "  identity provider '$RISKY_IDP_ALIAS' already exists - nothing to do"
            return 0
        fi
        body=$(jq -n --arg a "$RISKY_IDP_ALIAS" '{alias: $a, displayName: "Lab risky provider", providerId: "oidc",
            enabled: true, config: {clientId: "lab-risky-idp", clientSecret: "lab-risky-idp-secret",
            authorizationUrl: "https://idp.example.invalid/auth", tokenUrl: "https://idp.example.invalid/token",
            clientAuthMethod: "client_secret_post", defaultScope: "openid"}}')
        kc_api_json POST /identity-provider/instances "$token" "$body"
        expect_status "create identity provider $RISKY_IDP_ALIAS" 201
        info "  created identity provider '$RISKY_IDP_ALIAS'"
    elif [ "$KC_STATUS" = 200 ]; then
        kc_api DELETE "$alias_path" "$token"
        expect_status "delete identity provider $RISKY_IDP_ALIAS" 204
        info "  deleted identity provider '$RISKY_IDP_ALIAS'"
    else
        info "  identity provider '$RISKY_IDP_ALIAS' does not exist - nothing to do"
    fi
}

case "$risky_rule" in
    wildcard-redirect) wildcard_redirect "$risky_mode" ;;
    legacy-grants) legacy_grants "$risky_mode" ;;
    public-client) public_client "$risky_mode" ;;
    brute-force) brute_force "$risky_mode" ;;
    long-tokens) long_tokens "$risky_mode" ;;
    admin-role) admin_role "$risky_mode" ;;
    otp-off) otp_off "$risky_mode" ;;
    ssl-none) ssl_none "$risky_mode" ;;
    new-idp) new_idp "$risky_mode" ;;
esac

case "$risky_mode" in
    undo)
        if [ "$risky_rule" = brute-force ]; then
            info "UNDONE: the realm is back to the lab import"
        else
            info "UNDONE: the next Canarealm check sees the undo; with the Pro rules on, it closes the problem as fixed"
        fi
        ;;
    prepare) info "PREPARED: brute-force detection is on" ;;
    fix) info "FIXED: the next Canarealm check closes the brute-force-off problem as fixed" ;;
    *) info "DONE: the next Canarealm check sees the change" ;;
esac
