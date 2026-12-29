#!/usr/bin/env bash
set -euo pipefail
. "$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

SYNOPSIS="${0##*/} [--remove] [NAME]"
DESCRIPTION="Creates the small lab realm NAME (default: extra) at run time, with admin events on, two roles and one
confidential client, so that Canarealm can be shown finding a realm that appears while it runs. The realm gets no
reader roles: with a reader in the master realm, Canarealm cannot read it until setup-master-reader.sh --add NAME
gives them. Idempotent. --remove deletes the realm again."

mode=create
name=""
while [ "$#" -gt 0 ]; do
    case "$1" in
        -h | --help) usage "$SYNOPSIS" "$DESCRIPTION" ;;
        --remove) mode=remove ;;
        -*) die "unknown argument '$1' (try --help)" ;;
        *) name="$1" ;;
    esac
    shift
done
name="${name:-extra}"
case "$name" in
    shop | partners | staff | master) die "realm '$name' belongs to the lab files; choose another name" ;;
esac
require_tools

token=$(admin_token)
kc_call GET "$KC_URL/admin/realms/$(urlencode "$name")" -H "Authorization: Bearer $token"
exists="$KC_STATUS"

if [ "$mode" = remove ]; then
    if [ "$exists" = 200 ]; then
        kc_call DELETE "$KC_URL/admin/realms/$(urlencode "$name")" -H "Authorization: Bearer $token"
        expect_status "delete realm $name" 204
        info "REMOVED: realm '$name'"
    else
        info "realm '$name' does not exist - nothing to do"
    fi
    exit 0
fi

if [ "$exists" = 200 ]; then
    info "realm '$name' already exists - nothing to do"
    exit 0
fi
body=$(jq -nc --arg r "$name" '{
  realm: $r, displayName: ("Extra (Canarealm lab, created at run time)"), enabled: true, sslRequired: "external",
  eventsEnabled: true, adminEventsEnabled: true, adminEventsDetailsEnabled: true,
  roles: {realm: [{name: "member"}, {name: "manager"}]},
  clients: [{clientId: "extra-api", publicClient: false, secret: "extra-api-lab-secret", standardFlowEnabled: false,
    directAccessGrantsEnabled: false, serviceAccountsEnabled: false}]
}')
kc_call POST "$KC_URL/admin/realms" -H "Authorization: Bearer $token" -H "Content-Type: application/json" \
    --data-binary "$body"
expect_status "create realm $name" 201
info "CREATED: realm '$name' (no reader roles yet; give them with setup-master-reader.sh --add $name)"
