# Token canary

The token canary is a Canarealm Pro feature of the official image. It needs a Canarealm Pro license;
without one it stays off, and the startup log says so. A build from the community source does not contain
it.

The canary logs in as a dedicated client with the client_credentials grant, verifies the token it gets,
and checks that the token still carries what applications rely on: roles, audiences and claims. The
realm snapshot shows *what* changed in the configuration; the canary shows whether tokens are *broken*
right now, whatever the cause. Keycloak reports no error when a token loses its roles, so without a test
login the first sign is usually an application that rejects its users.

The canary also catches breakages that no free rule reports (see
[changes-and-rules.md](changes-and-rules.md#the-risk-rules)), for example a role taken off the canary's
service account (role grants are not part of the snapshot), "Full scope allowed" turned off,
lightweight access tokens turned on, or service accounts turned off and on again, which gives the client
a new service-account user without the old roles.

## Setting up the canary client in Keycloak

This is a Pro setup step, on top of the reader client of
[install.md](install.md#step-1-create-the-reader-client-in-keycloak). Without a Pro license Canarealm
does not need this client and never logs in with it. With a license the canary is on by default, and
Canarealm refuses to start until the client's secret is set (see step 4); set
`CANAREALM_CANARY_ENABLED=false` to use the other Pro features without the canary.

The canary needs a client of its own in the watched realm. It only logs in; it needs no admin role and
never calls an API with its token. The steps below use the Keycloak 26 admin console of the watched
realm and the names of the lab (`canarealm-canary`, `canarealm-canary-role`, the API client `shop-api`);
use your own names.

1. **Create the client.** *Clients > Create client*:
   - Client type `OpenID Connect`, Client ID `canarealm-canary`.
   - *Client authentication* on, *Authorization* off. Under *Authentication flow*, keep only *Service
     accounts roles*; turn *Standard flow* and *Direct access grants* off.
   - Save. On the *Credentials* tab keep the authenticator *Client Id and Secret* and copy the client
     secret. Canarealm sends it with HTTP Basic client authentication.

   Or create it from the command line, with `KC_URL`, `KC_REALM`, `KC_ADMIN_REALM`, `KC_ADMIN_USER` and
   `KC_ADMIN_PASSWORD` set as in the first two lines of the `kcadm.sh` block of
   [install.md](install.md#one-copy-paste-block-with-kcadmsh). Each block below stops without a change
   when the client exists already, and prints the secret. With `kcadm.sh` in a throw-away Keycloak
   container (only Docker needed):

   ```bash
   docker run --rm -i -e KC_URL -e KC_REALM -e KC_ADMIN_REALM -e KC_ADMIN_USER -e KC_ADMIN_PASSWORD \
     --entrypoint bash quay.io/keycloak/keycloak:26.8.3 -s <<'EOF'
   set -euo pipefail
   kc() { /opt/keycloak/bin/kcadm.sh "$@" --config /tmp/kcadm.config; }
   kc config credentials --server "$KC_URL" --realm "$KC_ADMIN_REALM" --user "$KC_ADMIN_USER" --password "$KC_ADMIN_PASSWORD"
   if [ -n "$(kc get clients -r "$KC_REALM" -q clientId=canarealm-canary --fields id --format csv --noquotes)" ]; then
     echo "The client canarealm-canary already exists in realm $KC_REALM: nothing was changed" >&2
     exit 1
   fi
   canary=$(kc create clients -r "$KC_REALM" -i -s clientId=canarealm-canary -s 'name=Canarealm canary' \
     -s publicClient=false -s serviceAccountsEnabled=true -s standardFlowEnabled=false \
     -s directAccessGrantsEnabled=false -s implicitFlowEnabled=false)
   echo "Canary client secret: $(kc get "clients/$canary/client-secret" -r "$KC_REALM" --fields value --format csv --noquotes)"
   EOF
   unset KC_ADMIN_PASSWORD
   ```

   Or with `curl` and `jq`:

   ```bash
   (
   set -euo pipefail
   admin="$KC_URL/admin/realms/$KC_REALM"
   token=$(printf '%s' "$KC_ADMIN_PASSWORD" | curl -fsS --data-urlencode grant_type=password \
     --data-urlencode client_id=admin-cli --data-urlencode "username=$KC_ADMIN_USER" --data-urlencode password@- \
     "$KC_URL/realms/$KC_ADMIN_REALM/protocol/openid-connect/token" | jq -r .access_token)
   api() { curl -fsS -H "Authorization: Bearer $token" -H 'Content-Type: application/json' "$@"; }
   if [ "$(api "$admin/clients?clientId=canarealm-canary" | jq length)" != 0 ]; then
     echo "The client canarealm-canary already exists in realm $KC_REALM: nothing was changed" >&2
     exit 1
   fi
   api -X POST "$admin/clients" -d '{"clientId": "canarealm-canary", "name": "Canarealm canary",
     "publicClient": false, "serviceAccountsEnabled": true, "standardFlowEnabled": false,
     "directAccessGrantsEnabled": false, "implicitFlowEnabled": false}'
   canary=$(api "$admin/clients?clientId=canarealm-canary" | jq -r '.[0].id')
   echo "Canary client secret: $(api "$admin/clients/$canary/client-secret" | jq -r .value)"
   )
   unset KC_ADMIN_PASSWORD
   ```
2. **Give the service account two roles.**
   - A realm role of its own, held by nobody else: *Realm roles > Create role*, for example
     `canarealm-canary-role`. Every service account also gets the realm's default roles, so a role that
     only the canary holds is the one worth checking: when it is missing, the canary's grant or the
     `roles` scope broke.
   - One client role of an API that your applications call, so that the token also gets
     `resource_access` and the API as audience (`aud`). Take a read-only role, or create a role on that
     API client just for the canary that grants nothing.
   - Assign both on the client's *Service accounts roles* tab (*Assign role*; the dialog filters by realm
     roles or by clients). Do not assign any `realm-management` role.
3. **Leave the token settings as your applications have them**, so that the canary sees what they see:
   - *Client scopes* tab: `roles` must be assigned as *Default*, which it is for a new client, together
     with the other scopes your applications rely on (for example `basic`, `profile`, `email`, `acr`,
     `web-origins`).
   - *Client scopes > canarealm-canary-dedicated > Scope*: Keycloak's default is *Full scope allowed* on,
     so the token holds every role of the service account. If your clients run with it off, assign the
     canary's two roles on that tab as well; otherwise its token carries no roles at all.
   - *Advanced* tab: keep *Always use lightweight access token* off, and leave *Access Token Lifespan*
     empty unless your application clients set one.
4. **Configure Canarealm.** Set the client's secret and the expectations (explained
   [below](#expectations)): as lines without `export` in `canarealm.env` with Docker Compose, as the
   lines below for a plain `java -jar`, or with Helm as the Secret key `canary-client-secret` plus
   `extraEnv` (see [kubernetes.md](kubernetes.md#create-the-secret)). `CANAREALM_KEYCLOAK_CANARY_CLIENTID`
   is needed only for a Client ID other than `canarealm-canary`. While the canary is on, a missing secret
   stops the start and names the setting (see [Other settings](#other-settings)).

   ```bash
   export CANAREALM_KEYCLOAK_CANARY_CLIENTID=canarealm-canary
   export CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET=...
   export CANAREALM_CANARY_EXPECT_REALMROLES=canarealm-canary-role
   export CANAREALM_CANARY_EXPECT_CLIENTROLES_0_CLIENT=shop-api
   export CANAREALM_CANARY_EXPECT_CLIENTROLES_0_ROLE=orders:read
   export CANAREALM_CANARY_EXPECT_AUDIENCE=shop-api
   export CANAREALM_CANARY_EXPECT_MAXLIFETIME=PT10M
   ```

5. **Look at the token once by hand (optional).** This is the login Canarealm makes. `read -rs` keeps the
   secret out of the shell history; replace the URL and the realm with yours:

   ```bash
   read -rs CANARY_SECRET
   curl -s -u "canarealm-canary:$CANARY_SECRET" -d grant_type=client_credentials \
     https://sso.example.com/realms/shop/protocol/openid-connect/token \
     | jq -r .access_token \
     | jq -R 'split(".")[1] | gsub("-";"+") | gsub("_";"/") | @base64d | fromjson | {iss, azp, aud, realm_access, resource_access}'
   ```

   Called at the address in `canarealm.keycloak.url`, `iss` must be `<url>/realms/<realm>`. If Keycloak
   writes another address into its tokens (a fixed public hostname while Canarealm calls an internal
   one), set `canarealm.canary.expect.issuer` to that value. Keycloak's generated secrets contain only
   letters and digits; Canarealm form-encodes the client id and secret, so other characters work there
   too, but `curl -u` would need them encoded by hand.

When the realm stores login events, every canary run adds one `CLIENT_LOGIN` event (about 288 a day at
the default interval), which expires with the realm's other events. A canary login creates no session.

## When it runs

- Every `canarealm.canary.interval` (default 5 minutes), the first run `canarealm.canary.initial-delay`
  (30 seconds) after startup.
- Right after every check that stored a change, so a change that breaks tokens is confirmed within
  seconds. Keycloak applies a change to the very next token. This includes the check that follows an undo
  ([undo.md](undo.md)), so the canary confirms that the undo brought the tokens back.
- Runs never overlap. A run that is requested while one is going on is done once, right after it, with
  the trigger of that request (`after-change` wins when both were asked for).
- When a failed run opens a DANGER problem and the canary has passed before, it first checks the realm
  once (waiting up to 60 seconds when a check is already running). So the alert can name the change even
  when the canary was faster than the scheduled check, or when the last check caught only part of what an
  administrator changed. When a passed run closes a DANGER problem and no change was recorded since the
  last failing run, it checks the realm once as well, so the "fixed" message can name the fix.

With the default intervals, a change that breaks tokens is reported within 5 minutes: by the next check
(which runs the canary at once) or by the next canary run (which checks the realm itself), whichever
comes first. Either one wakes the alert senders right away instead of waiting for their next run.

## Several realms (Pro)

With several watched realms (see [realms.md](realms.md)), the canary above belongs to the first realm.
Another realm gets a canary only when you configure one for it, with a canary client of its own created in
that realm the same way as above:

```bash
CANAREALM_CANARY_REALMS_0_REALM=partners
CANAREALM_CANARY_REALMS_0_CLIENTSECRET=...
CANAREALM_CANARY_REALMS_0_EXPECT_REALMROLES=canarealm-canary-role
CANAREALM_CANARY_REALMS_0_EXPECT_AUDIENCE=partner-api
```

Each realm's canary runs on the same schedule, runs again after a stored change of its own realm, and keeps
its own runs and problems. `realm-access` and `max-lifetime` carry over from `canarealm.canary.expect`;
roles, audiences and claims do not, so each realm lists what its tokens must contain. The expected issuer is
the realm's own URL. A realm without an entry has no canary, and its token canary page says what to add.
[realms.md](realms.md#token-canary-in-several-realms) has the full list of settings.

With several realms the canary log lines name the realm, for example `Canary 4 of client 'canarealm-canary'
in realm 'partners' (scheduled): passed, token lifetime 300 s, 41 ms`. The canary of a realm Canarealm does
not watch at the moment pauses (`Token canary of realm 'partners' paused: …`) and keeps its earlier runs.

## What a run does

1. **Login.** `POST <url>/realms/<realm>/protocol/openid-connect/token` with `grant_type=client_credentials`
   and HTTP Basic client authentication (`canarealm.keycloak.canary.client-id` and `client-secret`). The
   token is fetched fresh every run and is never cached, logged or stored.
2. **Signature.** The token must be a signed JWT. The algorithm must be one of
   `canarealm.canary.algorithms` (RS256, RS384, RS512, PS256, PS384, PS512, ES256, ES384 and ES512 by
   default; `none` and HMAC algorithms are never accepted). The key is taken from the realm's key set
   (`/realms/<realm>/protocol/openid-connect/certs`) by key id, key type and use `sig`; the algorithm in
   the token header is never trusted on its own. RSA keys need at least 2048 bits.
3. **Key cache.** Keycloak sends the key set without caching headers, so Canarealm caches it itself for
   `canarealm.canary.keys-cache` (10 minutes). A token signed with an unknown key id reloads the key set
   once per run; that covers key rotation and algorithm switches, which change the key id on the very
   next token. After the cache time the set is read again, so a disabled or deleted key stops being
   accepted.
4. **Issuer and times.** `iss` must equal `<canarealm.keycloak.url>/realms/<realm>`, or
   `canarealm.canary.expect.issuer` when it is set. `azp`, when present, must be the canary client. `exp`
   must be after `iat`, the token must not be expired, and `iat` must be within 60 seconds of Canarealm's
   clock.
5. **Expectations.** The token content is checked against `canarealm.canary.expect.*` (below). Only the
   presence and value of what is configured is checked, never the exact claim set: Keycloak adds claims
   such as `client_id` and `clientHost` when the client's representation is saved in the admin console.

## Passed, failed, error

| Outcome | Meaning | Examples |
|---|---|---|
| `passed` | A verified token meets every expectation | the normal case |
| `failed` | Keycloak issued a token with a valid signature, but it breaks at least one expectation. This is the incident | `realm_access` missing, a role missing, the audience missing, a lifetime longer than allowed |
| `error` | No token could be obtained or verified, so nothing can be said about its content | Keycloak unreachable or answering 5xx, login refused (wrong secret, client disabled, service accounts off), the key set unreadable, an unknown key id, a bad signature, an unexpected issuer or clocks that differ while the content is fine |

Failed and error are reported differently: a single `failed` run opens a DANGER problem at once, while
`error` runs open a WARNING only after `canarealm.canary.errors-before-warning` (3) of them in a row,
about 10 minutes at the default interval (see [Problems and alerts](#problems-and-alerts)).

An unexpected issuer is an error, not a failure: it usually means that Canarealm calls Keycloak at an
internal address while Keycloak writes a fixed public hostname into its tokens. Set
`canarealm.canary.expect.issuer` to that issuer. An unexpected issuer or a clock difference never hides
a broken token: once the signature is verified against the realm's own keys, the content is checked
anyway, and a token that breaks an expectation is `failed`. Only a token whose content is fine is
reported as an `issuer` or `clock` error.

### Error kinds

| `error_kind` | The WARNING title ends with | Typical causes |
|---|---|---|
| `unreachable` | Keycloak is not reachable | connection refused, unknown host, connect or read timeout, Keycloak still starting (for example `EOFException`); also when the key set cannot be fetched for these reasons |
| `server-error` | Keycloak answers with an internal error | HTTP 5xx from the token endpoint, for example while Keycloak's database is down |
| `login-refused` | the login is refused | HTTP 4xx from the token endpoint: `invalid_client` (client unknown or disabled), `unauthorized_client` (wrong secret, or service accounts off), `invalid_request` (the service-account user is disabled), `invalid_scope` |
| `bad-response` | the token answer is not usable | HTTP 404 (wrong realm or URL), a redirect, an unreadable answer or no `access_token`, a token that is not a JWT, `azp` naming another client, no numeric `exp` or `iat` |
| `keys` | the realm's keys cannot be read | the key set answers with an HTTP error or a redirect, is empty, or is not a JSON key set |
| `signature` | the token signature cannot be verified | an algorithm outside `canarealm.canary.algorithms`, no `kid`, no matching key even after reloading the key set, a signature that does not verify, critical header extensions |
| `issuer` | the token issuer does not match | `iss` differs from the expected issuer, and the content is fine |
| `clock` | the clocks of Keycloak and Canarealm differ | `iat` more than 60 seconds in the future or the past, or a token that had already expired, and the content is fine |

Each WARNING says how to fix its kind, for example "Check canarealm.keycloak.canary.client-id and
canarealm.keycloak.canary.client-secret, and that client 'canarealm-canary' is enabled, is confidential
and has service accounts turned on."

### The failed sentences

A failed run stores one plain sentence per broken expectation. The sentences name only what was expected;
they never repeat a value from the token. For the lab incident (`break-tokens.sh`) they are:

```
realm_access is missing from the token
realm role canarealm-canary-role is missing from the token
client role orders:read of client 'shop-api' is missing from the token
audience 'shop-api' is missing from the token
```

Other sentences: `claim 'tenant' is missing from the token`, `claim 'tenant' does not have the expected
value`, `the token lifetime is 36000 seconds, longer than the allowed 3600 seconds`.

## Expectations

| Property | Default | Meaning |
|---|---|---|
| `canarealm.canary.expect.realm-access` | `true` | The token must have a `realm_access` claim |
| `canarealm.canary.expect.realm-roles` | empty | Realm roles that must be in `realm_access.roles` |
| `canarealm.canary.expect.client-roles` | empty | A list of `client` and `role` pairs that must be in `resource_access.<client>.roles` |
| `canarealm.canary.expect.audience` | empty | Values that must be in `aud` (a string or a list) |
| `canarealm.canary.expect.claims` | empty | A list of `name` and optional `value`: the claim must exist, and equal the value when one is given (or contain it, for a list). The `scope` claim is a space-separated list whose order changes between tokens, so its value is compared as a set of words: every configured word must be present. A dotted name such as `org.unit` also finds nested claims |
| `canarealm.canary.expect.max-lifetime` | `PT1H` | Longest allowed token lifetime (`exp - iat`). Set it a little above the lifespan your realm really uses, so that a raised lifespan is noticed |
| `canarealm.canary.expect.issuer` | empty | The issuer to expect instead of `<url>/realms/<realm>` |

With the defaults the canary only checks that `realm_access` exists. Give the canary client a realm role
of its own (the lab uses `canarealm-canary-role`) and name it, plus one client role and the audience of an
API, so that the canary sees what real applications see. Keycloak's default access token lifespan is 5
minutes (capped by *SSO Session Max*), so `PT10M` notices a lifespan raised above 10 minutes.

In YAML, with the lab values (the `local` profile sets exactly these):

```yaml
canarealm:
  canary:
    expect:
      realm-roles:
        - canarealm-canary-role
      client-roles:
        - client: shop-api
          role: orders:read
      audience:
        - shop-api
      max-lifetime: PT10M
```

Claim checks, here the service account's username and a claim of your own protocol mapper (`tenant`),
which only has to exist because it has no `value`:

```yaml
canarealm:
  canary:
    expect:
      claims:
        - name: preferred_username
          value: service-account-canarealm-canary
        - name: tenant
```

With environment variables, lists are comma-separated, and the entries of `client-roles` and `claims`
are numbered:

```bash
export CANAREALM_CANARY_EXPECT_REALMROLES=canarealm-canary-role
export CANAREALM_CANARY_EXPECT_CLIENTROLES_0_CLIENT=shop-api
export CANAREALM_CANARY_EXPECT_CLIENTROLES_0_ROLE=orders:read
export CANAREALM_CANARY_EXPECT_AUDIENCE=shop-api
export CANAREALM_CANARY_EXPECT_CLAIMS_0_NAME=preferred_username
export CANAREALM_CANARY_EXPECT_CLAIMS_0_VALUE=service-account-canarealm-canary
export CANAREALM_CANARY_EXPECT_MAXLIFETIME=PT10M
```

## Other settings

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.canary.enabled` | `CANAREALM_CANARY_ENABLED` | `true` | `false` turns the canary off even with a license; then the canary client and its secret are not needed, and the startup log says `Token canary is off (canarealm.canary.enabled=false); no canary client is needed` |
| `canarealm.canary.interval` | `CANAREALM_CANARY_INTERVAL` | `PT5M` | Time between two scheduled runs (a fixed rate). At least 10 seconds |
| `canarealm.canary.initial-delay` | `CANAREALM_CANARY_INITIALDELAY` | `PT30S` | Time from startup to the first run |
| `canarealm.canary.errors-before-warning` | `CANAREALM_CANARY_ERRORSBEFOREWARNING` | `3` | Runs in a row that must end in `error` before a WARNING problem opens. At least 1 |
| `canarealm.canary.keys-cache` | `CANAREALM_CANARY_KEYSCACHE` | `PT10M` | How long the realm's key set is kept. At least 10 seconds |
| `canarealm.canary.algorithms` | `CANAREALM_CANARY_ALGORITHMS` | all nine asymmetric JWS algorithms | Signature algorithms the canary accepts, from RS256, RS384, RS512, PS256, PS384, PS512, ES256, ES384 and ES512 |

The canary uses the client in `canarealm.keycloak.canary.*` (see [configuration.md](configuration.md))
and the same HTTP settings as the reader: the JDK client over HTTP/1.1, `spring.http.clients.*` timeouts,
redirects not followed. The scheduled runs need the scheduler (`canarealm.scheduler.enabled`). Invalid
canary settings, and a canary that is on without `canarealm.keycloak.canary.client-secret`, stop the
application at startup with a report such as:

```
Description:
Invalid Canarealm Pro configuration (canarealm.canary): canarealm.canary.interval must be at least PT10S
```

## Problems and alerts

A canary that does not pass becomes a problem in the same lifecycle as the change rules (see
[changes-and-rules.md](changes-and-rules.md#problems)), with rule id `token-canary` and subject key
`canary:<client id>`. At most one canary problem is open at a time. Its alerts go to every channel that
is on (e-mail, and with a license Telegram, Slack, Teams and PagerDuty), through the same outbox as the change alerts:

| Situation | Problem | Alert |
|---|---|---|
| A failed run, no open canary problem | opens a DANGER problem | one alert per channel |
| More failed runs with the same or fewer broken expectations | stays open | none |
| A failed run that breaks an expectation the open DANGER does not list | the DANGER is replaced by a new one | one alert per channel, naming the problem it replaces and what newly broke |
| `errors-before-warning` runs in a row end in `error` | opens a WARNING problem | one alert per channel |
| A failed run while the WARNING is open | the WARNING is replaced by a DANGER | one alert per channel, naming the problem it replaces |
| An error while a problem is open | stays open | none |
| A passed run | the open problem is resolved as `fixed` | one "fixed" message per channel |

So one failure sends one alert, repeated failing runs send nothing more unless something else breaks, and
the next passing run sends one "fixed" message. A broken `roles` scope usually also opens the
`scope-mapping` problem of the change that caused it, so the lab incident gives two alerts per channel
(the change and the canary) and two "fixed" messages.

```
            failed                             passed
 (none) -----------> DANGER ----------------------------------------> resolved (fixed)    "fixed" message
   |                   \---- failed, something else broke ----------> replaced           new DANGER, new alert
   |   n errors
   \-----------> WARNING ------------------------------------------> resolved (fixed)    "fixed" message
                       \---- failed --------------------------------> replaced           new DANGER, new alert
```

### Likely cause

When a canary DANGER opens, Canarealm checks the realm once (see [When it runs](#when-it-runs)) and then
looks at the realm changes recorded since the start of the last passing canary run (for a DANGER that
replaces an earlier DANGER because something else broke: since the start of the last failing run). It
prefers the newest change that opened a problem which is still open as DANGER, and otherwise takes the
newest change. If that change opened a problem, the alert names that problem; otherwise it names the
change's first item. The alert adds the "Who" line of the change and, when the named problem is still
open, starts "How to fix" with its fix ("Undo the likely cause. ..."):

```
Likely cause
Role SALES_MANAGER was added to client scope 'roles' (change 1 at <time> UTC, problem 1)
  Who: added at <time> UTC by an administrator of another realm (usually the master realm), through client id <client id> (realm id <realm id>)
```

When more than one change was recorded in that time, the parentheses say so, for example `(change 3 at
<time> UTC, problem 2; one of 2 changes since the last passing canary run at <time> UTC)`.

- Without a recorded change it says `no realm change was recorded since the last passing canary run at
  <time>`, which points at something the snapshot does not cover, such as the roles of the canary's
  service account or Keycloak itself (an upgrade, a cache, one node of a cluster).
- If the extra check of the realm could not run, it says that a recent change may not be recorded yet.
- A canary that has never passed says so, with the time of its first run, and adds that the realm may
  have been broken before; there is no window to search then, and no extra check.

The "fixed" message of a DANGER names the newest change recorded since the last failing run as the likely
fix, so a change that was already followed by a failing run is never named. A WARNING (repeated errors)
is closed without a likely fix: its message says that the canary can check the token again.

The "Why it matters" and "How to fix" texts follow what broke: missing roles, `realm_access` or audiences
point at client scopes, service account roles, "Full scope allowed" and lightweight access tokens;
missing claims at the protocol mappers; a lifetime at the access token lifespan settings.

### The alert

The e-mail has the same frame as the change alerts (see [alerts.md](alerts.md)):

```
DANGER: Token canary failed for client 'canarealm-canary': realm_access is missing from the token (and 3 more)

Realm: shop at http://localhost:8180
Detected: <time> UTC by the token canary (client 'canarealm-canary')
Rule: token-canary

What failed
- realm_access is missing from the token
- realm role canarealm-canary-role is missing from the token
- client role orders:read of client 'shop-api' is missing from the token
- audience 'shop-api' is missing from the token

Likely cause
Role SALES_MANAGER was added to client scope 'roles' (change 1 at <time> UTC, problem 1)
  Who: ...

Why it matters
Keycloak gave the canary client 'canarealm-canary' a token with a valid signature, but the token breaks 4 expectations (canarealm.canary.expect). Keycloak reports no error when this happens. ...

How to fix
Undo the likely cause. Remove role SALES_MANAGER from the scope mapping of client scope 'roles' ...

-- 
Canarealm 0.1.0-SNAPSHOT, problem 2, rule token-canary, subject canary:canarealm-canary
```

The "fixed" e-mail:

```
FIXED: Token canary failed for client 'canarealm-canary': realm_access is missing from the token (and 3 more)

Realm: shop at http://localhost:8180
Fixed: <time> UTC, the token canary of client 'canarealm-canary' passed again
Opened: <time> UTC
Rule: token-canary, severity was DANGER

Closed because the token of client 'canarealm-canary' meets every expectation again.

Likely fix
Role SALES_MANAGER was removed from the realm scope mapping of client scope 'roles' and 1 more change (change 2 at <time> UTC)
  Who: removed at <time> UTC by ...

-- 
Canarealm 0.1.0-SNAPSHOT, problem 2, rule token-canary, subject canary:canarealm-canary
```

The WARNING after repeated errors:

```
WARNING: Token canary cannot check client 'canarealm-canary': Keycloak is not reachable

Realm: shop at http://localhost:8180
Detected: <time> UTC by the token canary (client 'canarealm-canary')
Rule: token-canary

Last error
- Keycloak is not reachable at http://localhost:8180 (ConnectException)

Why it matters
The token canary could not check the token of client 'canarealm-canary' in the last 3 runs. While it cannot check, Canarealm cannot tell whether tokens still carry their roles.

How to fix
Check that Keycloak runs and is reachable from Canarealm at http://localhost:8180.

-- 
Canarealm 0.1.0-SNAPSHOT, problem 3, rule token-canary, subject canary:canarealm-canary
```

Telegram, Slack and Teams get a short form of the same content (see [alerts.md](alerts.md#telegram-and-slack)),
and PagerDuty an alert that resolves with the problem (see [alerts.md](alerts.md#pagerduty)).
Accepting a canary problem (in the web interface or with `canarealm.problems.accepted`) closes it, but the
next failing run opens a new one; change `canarealm.canary.expect` instead when the new token content is
intended. The web interface shows the last runs, the expectations and the last token lifetime on its
**Token canary** page, and each canary problem with its runs (see [web-ui.md](web-ui.md#token-canary-canary-pro)).

## Log lines

```
Token canary of client 'canarealm-canary' runs every PT5M, the first one PT30S after startup, and after every stored change; it expects realm_access, realm role canarealm-canary-role, client role shop-api/orders:read, audience shop-api, lifetime at most PT10M
Canary 1 of client 'canarealm-canary' (scheduled): passed, token lifetime 300 s, 35 ms
Canary 3 of client 'canarealm-canary' (after-change): failed, 4 expectations not met: realm_access is missing from the token; realm role canarealm-canary-role is missing from the token; client role orders:read of client 'shop-api' is missing from the token; audience 'shop-api' is missing from the token, 385 ms; problem 2 opened (DANGER); likely cause: Role SALES_MANAGER was added to client scope 'roles' (change 1 at <time> UTC, problem 1) (after an extra check of the realm)
Canary 4 of client 'canarealm-canary' (scheduled): failed, 4 expectations not met: ..., 31 ms; problem 2 stays open
Canary 8 of client 'canarealm-canary' (after-change): passed, token lifetime 300 s, 14 ms; problem 2 resolved; likely fix: Role SALES_MANAGER was removed from the realm scope mapping of client scope 'roles' and 1 more change (change 2 at <time> UTC)
Canary 12 of client 'canarealm-canary' (scheduled): error (unreachable), Keycloak is not reachable at http://localhost:8180 (ConnectException), 7 ms; problem 3 opened (WARNING)
Canary 20 of client 'canarealm-canary' (scheduled): error (server-error), the token endpoint answered HTTP 500, error 'unknown_error': Keycloak has an internal problem, for example with its database, 18 ms
```

Passed runs log `INFO`, failed and error runs `WARN`. The number is the `canary_run` id; the trigger is
`scheduled` or `after-change`. A run that adds an extra check of the realm ends with `(after an extra check
of the realm)`, or with `(the extra check of the realm was skipped or failed)` when that check could not
run; the extra check itself writes a normal check line. A run requested while another one is going on
logs `Canary of client 'canarealm-canary' is already running; it runs once more when that run ends`.

## What is stored

| Table | Columns |
|---|---|
| `canary_run` | `realm_id`, `client_id`, `started_at`, `finished_at`, `trigger_kind` (`scheduled`, `after-change`), `outcome` (`passed`, `failed`, `error`), `error_kind` (`unreachable`, `server-error`, `login-refused`, `bad-response`, `keys`, `signature`, `issuer`, `clock`; only for `error`), `error_message`, `token_lifetime_seconds`, `likely_change_id` |
| `canary_failure` | `canary_run_id`, `seq`, `expectation` (`realm-access`, `realm-role`, `client-role`, `audience`, `claim`, `lifetime`), `sentence` |
| `problem` (new columns) | `opened_canary_run_id`, `resolved_canary_run_id`; `opened_change_id` and `opened_snapshot_id` are empty for canary problems |

The tables are created by `db/migration/V3__token_canary.sql`, on H2 and PostgreSQL. Neither the token, nor
its id (`jti`), nor any claim value is stored or logged. Error messages are stored with the configured
secrets removed. With the `h2` helper from
[configuration.md](configuration.md#looking-into-the-h2-file):

```bash
h2 "SELECT id, trigger_kind, outcome, error_kind, token_lifetime_seconds, likely_change_id FROM canary_run ORDER BY id"
h2 "SELECT canary_run_id, seq, sentence FROM canary_failure ORDER BY canary_run_id, seq"
h2 "SELECT id, severity, state, opened_canary_run_id, resolved_canary_run_id, title FROM problem WHERE rule_id = 'token-canary' ORDER BY id"
```

## Known limits

- One canary client per installation. Several clients, for example one per application, are not
  supported yet.
- The canary checks access tokens of the client_credentials grant. User logins (password, authorization
  code) and ID tokens are not tested; they usually break in the same way.
- Encrypted (JWE) access tokens are not supported, and EdDSA signatures are not accepted yet.
- The likely cause is a pointer, not a proof. When several changes were made since the last passing run,
  the alert says how many there were; a change that opened no problem may still be the real cause.
- One passing run resolves the problem. A breakage that comes and goes (for example one node of a cluster
  with a stale cache) sends an alert and a "fixed" message for every flip.
- While a DANGER is open, later runs that end in `error` keep it open and send nothing, so the alert does
  not say that the canary cannot check any more.
- Every opened DANGER adds one extra check of the realm, which shows up as one more check line in the
  log.
- Each run is one login, and one `CLIENT_LOGIN` event when the realm stores login events. The event holds
  the token id; it is in Keycloak's event store, which Canarealm never reads.
