#!/usr/bin/env bash
set -euo pipefail
. "$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

no_args "${0##*/}" \
    "Self-test of the incident: checks fresh tokens of alice, bob, carol and the canary before break-tokens.sh, after it
and after fix-tokens.sh. Always leaves the lab fixed and deletes $INCIDENT_ROLE if this run created it." \
    "$@"
require_tools

PRINCIPALS="$LAB_USERS canary"
pass_count=0
fail_count=0
pass() {
    pass_count=$((pass_count + 1))
    printf 'PASS  %s\n' "$*"
}
fail() {
    fail_count=$((fail_count + 1))
    printf 'FAIL  %s\n' "$*"
}
indent() { sed 's/^/      | /'; }

admin=$(admin_token)
role_json=$(realm_role_json "$INCIDENT_ROLE" "$admin")
fix_args=""
[ -n "$role_json" ] || fix_args="--delete-role"

restore_lab() {
    printf -- '----- Cleanup: fix-tokens.sh %s\n' "$fix_args"
    if "$LAB_SCRIPTS_DIR/fix-tokens.sh" ${fix_args:+"$fix_args"} 2>&1 | indent; then
        return 0
    fi
    fail "cleanup: fix-tokens.sh failed - run it by hand: $LAB_SCRIPTS_DIR/fix-tokens.sh --delete-role"
    return 1
}
on_exit() {
    local status=$?
    trap - EXIT INT TERM
    restore_lab || status=1
    exit "$status"
}
trap on_exit EXIT
trap 'exit 130' INT TERM

check_tokens() {
    local phase="$1" expect="$2" principal token payload
    for principal in $PRINCIPALS; do
        if ! token=$(principal_token "$principal" 2>&1); then
            fail "$phase: $principal: could not get a token: $token"
            continue
        fi
        if ! payload=$(jwt_payload "$token" 2>&1); then
            fail "$phase: $principal: $payload"
            continue
        fi
        read_claims "$payload"
        if [ "$expect" = present ]; then
            if [ "$CLAIM_REALM_ACCESS" = yes ] && [ "$CLAIM_RESOURCE_ACCESS" = yes ]; then
                pass "$phase: $principal has realm_access + resource_access (realm roles: $CLAIM_REALM_ROLES)"
            else
                fail "$phase: $principal realm_access=$CLAIM_REALM_ACCESS resource_access=$CLAIM_RESOURCE_ACCESS, expected both present"
            fi
        else
            if [ "$CLAIM_REALM_ACCESS" = no ] && [ "$CLAIM_RESOURCE_ACCESS" = no ]; then
                pass "$phase: $principal has NO realm_access and NO resource_access (incident reproduced)"
            else
                fail "$phase: $principal realm_access=$CLAIM_REALM_ACCESS resource_access=$CLAIM_RESOURCE_ACCESS, expected both absent"
            fi
        fi
    done
}

check_reader_during_incident() {
    local reader scope_id out
    if ! reader=$(reader_token 2>&1); then
        fail "broken: canarealm-reader could not get a token: $reader"
    elif ! scope_id=$(client_scope_id "$INCIDENT_CLIENT_SCOPE" "$reader" 2>&1); then
        fail "broken: canarealm-reader cannot list client scopes: $scope_id"
    elif out=$(scope_has_realm_role "$scope_id" "$INCIDENT_ROLE" "$reader" 2>&1); then
        pass "broken: canarealm-reader can still read the admin API and sees $INCIDENT_ROLE in the '$INCIDENT_CLIENT_SCOPE' scope mapping"
    else
        fail "broken: canarealm-reader could not see $INCIDENT_ROLE in the '$INCIDENT_CLIENT_SCOPE' scope mapping${out:+: $out}"
    fi
}

run_step() {
    local name="$1"
    shift
    printf -- '----- %s\n' "$name"
    if "$@" 2>&1 | indent; then
        return 0
    fi
    fail "$name exited with an error"
    return 1
}

info "Canarealm incident self-test against realm '$KC_REALM' at $KC_URL"
printf -- '----- Step 1/3: baseline\n'
check_tokens "baseline" present

if run_step "Step 2/3: break-tokens.sh" "$LAB_SCRIPTS_DIR/break-tokens.sh"; then
    check_tokens "broken" absent
    check_reader_during_incident
fi

if run_step "Step 3/3: fix-tokens.sh" "$LAB_SCRIPTS_DIR/fix-tokens.sh"; then
    check_tokens "fixed" present
fi

trap - EXIT
restore_lab || true
trap - INT TERM

printf -- '-----\n'
if [ "$fail_count" -eq 0 ]; then
    printf 'RESULT: PASS (%s checks passed)\n' "$pass_count"
    exit 0
fi
printf 'RESULT: FAIL (%s failed, %s passed)\n' "$fail_count" "$pass_count"
exit 1
