# Canarealm Keycloak lab

A throw-away Keycloak for developing and demonstrating Canarealm: Keycloak 26.8.3 (dev mode) on
Postgres 17.12, a Mailpit SMTP catcher, and three realms that are imported automatically: `shop`, the realm
Canarealm watches, `partners`, a second realm for watching several realms (Pro), and `staff`, whose users
sign in to Canarealm's web interface. Scripts in `scripts/`
break the `shop` realm's tokens on purpose (the incident Canarealm exists to catch) and fix them again,
and make and undo the risky changes the Pro risk rules report.

> **LAB ONLY.** Every password and secret below is public and deliberately weak. Keycloak runs in
> `start-dev` mode over plain HTTP. The ports are bound to `127.0.0.1` only. Never reuse anything here in
> a real Keycloak.

## Start / stop

Run these from the **repository root**:

```bash
docker compose -f docker/keycloak/docker-compose.yml up -d     # start (first start imports "shop", "partners" and "staff")
docker/keycloak/scripts/wait-for-keycloak.sh                   # block until Keycloak is ready
docker compose -f docker/keycloak/docker-compose.yml down      # stop, keep the database
docker compose -f docker/keycloak/docker-compose.yml down -v   # stop and wipe everything
```

The compose project is called `canarealm-lab`, and its containers are `canarealm-postgres`,
`canarealm-keycloak` and `canarealm-mailpit`. Keycloak imports every file in `realm/` (`shop-realm.json`,
`partners-realm.json` and `staff-realm.json`), and **only when the database is empty**: a realm that already exists is not
touched. After you edit a realm file, or when a lab started before `staff-realm.json` existed has no
`staff` realm, run `down -v` and then `up -d`.

No `.env` file is needed: every variable in the compose file has a lab default. To override one, copy
the example next to the compose file (Compose reads `.env` from there) and edit it:

```bash
cp docker/keycloak/.env.example docker/keycloak/.env
```

- `KC_ADMIN_USERNAME` / `KC_ADMIN_PASSWORD`: the bootstrap admin of the `master` realm. Keycloak creates it
  only on the first start (empty database), so a change needs `down -v`. The scripts read the same
  variables, so export them before running a script.
- `KC_DB_USERNAME` / `KC_DB_PASSWORD`: Keycloak's Postgres user (the database is always `keycloak`).
  Postgres keeps the first credentials in its volume, so a change also needs `down -v`.
- `KC_HTTP_HOST_PORT` (8180), `KC_MANAGEMENT_HOST_PORT` (9100), `MAILPIT_UI_HOST_PORT` (8025),
  `MAILPIT_SMTP_HOST_PORT` (1025). Ports 8080, 9000, 9001 and 5432 are avoided on purpose. If you change the
  Keycloak ports, also export `KC_URL` / `KC_MANAGEMENT_URL` for the scripts.

## URLs

| What | URL | Notes |
|---|---|---|
| Admin console | http://localhost:8180 | log in to the `master` realm as `admin` / `admin` |
| Realm `shop` (OIDC discovery) | http://localhost:8180/realms/shop/.well-known/openid-configuration | |
| Realm `staff` (OIDC discovery) | http://localhost:8180/realms/staff/.well-known/openid-configuration | the issuer of Canarealm's Keycloak sign-in in the lab |
| Canarealm web interface | http://localhost:8190 | when Canarealm runs with the `local` profile (not part of the compose file) |
| Health (management port) | http://localhost:9100/health/ready | also `/health/live`, `/metrics` |
| Mailpit web UI | http://localhost:8025 | catches every e-mail the realm sends (SMTP `mailpit:1025` inside compose, `localhost:1025` from the host), and Canarealm's alerts when it runs with the `local` profile |

Host ports in use: 8180 (Keycloak HTTP), 9100 (Keycloak management), 8025 and 1025 (Mailpit). Postgres
has no host port, because only Keycloak talks to it over the compose network.

## Mailpit and Canarealm's alerts

Mailpit catches every e-mail of the lab; nothing leaves the machine. Keycloak sends to it through the
compose network (`mailpit:1025`). Canarealm sends its alerts to it when it runs with the `local` profile:
SMTP `localhost:1025`, from `canarealm@lab.local` to `secops@lab.local` (see
`docker/keycloak/canarealm/application-local.yml`).

```bash
curl -s -X DELETE http://localhost:8025/api/v1/messages                  # empty the mailbox
curl -s http://localhost:8025/api/v1/messages | jq .total                # number of messages
curl -s http://localhost:8025/api/v1/messages | jq -r '.messages[].Subject'   # subjects, newest first
curl -s http://localhost:8025/api/v1/message/latest | jq -r .Text        # body of the newest message
```

- After `break-tokens.sh` and the next Canarealm check, Mailpit has one alert,
  `[Canarealm] DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'`. After
  `fix-tokens.sh --delete-role`, a `[Canarealm] FIXED realm shop: ...` e-mail follows. Unchanged checks send
  nothing.
- `docker stop canarealm-mailpit` simulates an SMTP outage: Canarealm keeps the alert in its outbox and
  retries it. `docker start canarealm-mailpit` lets the next attempt through. Keycloak keeps running.
- Mailpit keeps its messages in memory, so a restart or `down` empties it.

The full walk-through, with the expected log lines, is in
[docs/alerts.md](../../docs/alerts.md#testing-with-the-lab-mailpit).

## The token canary in the lab

The token canary is a Canarealm Pro feature of the official image and needs a Canarealm Pro license; a
build from the community source does not contain it. The lab is set up for it:

- The client `canarealm-canary` (secret `canarealm-canary-lab-secret`) is a confidential client with only
  service accounts turned on, as [docs/canary.md](../../docs/canary.md#setting-up-the-canary-client-in-keycloak)
  recommends. Its service account holds the realm role `canarealm-canary-role` and the `shop-api` role
  `orders:read`; it keeps Keycloak's default client scopes and *Full scope allowed*.
- Its token, measured on Keycloak 26.8.3: RS256, 300 seconds (the realm's default lifespan),
  `realm_access.roles` = `["canarealm-canary-role"]`, `resource_access.shop-api.roles` = `["orders:read"]`,
  `aud` = `"shop-api"` (a string, not a list), `azp` = `canarealm-canary`, `iss` =
  `http://localhost:8180/realms/shop`. There is no refresh token, and a canary login creates no session.
- The `local` profile of Canarealm sets the canary client, its secret and the expectations: `realm_access`,
  realm role `canarealm-canary-role`, client role `shop-api`/`orders:read`, audience `shop-api`, a lifetime
  of at most 10 minutes. `show-tokens.sh` prints the canary's row next to the users' rows. Outside the
  lab the canary client is needed only with a license and the canary on; without its secret such a start
  stops and names `canarealm.keycloak.canary.client-secret`.
- Login events are on in realm `shop` and kept for 7 days, so every canary run adds one `CLIENT_LOGIN`
  event to the lab database; `down -v` deletes them.

A walk-through with short intervals, from the repository root and with a fresh lab:

```bash
./gradlew :canarealm-app:bootJar
docker compose -f docker/keycloak/docker-compose.yml down -v
docker compose -f docker/keycloak/docker-compose.yml up -d
docker/keycloak/scripts/wait-for-keycloak.sh
curl -s -X DELETE http://localhost:8025/api/v1/messages
rm -rf build/lab-data
SPRING_PROFILES_ACTIVE=local SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/ \
  CANAREALM_KEYCLOAK_CHECKINTERVAL=PT15S CANAREALM_CANARY_INTERVAL=PT20S \
  CANAREALM_DATA_DIR=build/lab-data java -jar canarealm-app/build/libs/canarealm-app-0.1.0-SNAPSHOT.jar
```

Add your license settings to that command (`CANAREALM_LICENSE_KEY` or `CANAREALM_LICENSE_FILE`, see
[docs/license.md](../../docs/license.md)), and the Telegram and Slack settings from
[docs/alerts.md](../../docs/alerts.md#trying-it-without-a-real-bot) to see the chat messages on local
recorders (ports 8191 and 8192 are not used by the lab). The log then shows:

```
Token canary of client 'canarealm-canary' runs every PT20S, the first one PT30S after startup, and after every stored change; it expects realm_access, realm role canarealm-canary-role, client role shop-api/orders:read, audience shop-api, lifetime at most PT10M
Canary 1 of client 'canarealm-canary' (scheduled): passed, token lifetime 300 s, 35 ms
```

From a second terminal, break the tokens:

```bash
docker/keycloak/scripts/break-tokens.sh
```

Within 15 seconds the next check stores the change and runs the canary, which fails with four sentences
(`realm_access`, the realm role, the `shop-api` role and the audience are missing), opens one DANGER
problem and names `Role SALES_MANAGER was added to client scope 'roles' (change 1 ..., problem 1)` as the
likely cause. The canary wakes the senders, so Mailpit, and the recorders when they run, get two alerts
a moment later: the change and the canary.

```bash
curl -s http://localhost:8025/api/v1/messages | jq -r '.messages[].Subject'   # newest first
# [Canarealm] DANGER realm shop: Token canary failed for client 'canarealm-canary': realm_access is missing from the token (and 3 more)
# [Canarealm] DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'
```

Further failing runs log `problem 2 stays open` and send nothing. Then fix the tokens:

```bash
docker/keycloak/scripts/fix-tokens.sh --delete-role
curl -s http://localhost:8025/api/v1/messages | jq -r '.messages[].Subject'   # after the next check: two FIXED e-mails on top
```

The canary passes again, closes its problem and names the removal of the scope mapping as the likely fix.
Stop Canarealm with Ctrl+C and the lab with `down -v`. The default intervals (5 minutes for checks and
for the canary) give the same result within 5 minutes.

Other ways to break the canary's token in the lab, measured on Keycloak 26.8.3. Undo them by hand, or
start a fresh lab with `down -v`:

| Change in the admin console of realm `shop` | The canary's token | Canary result |
|---|---|---|
| `break-tokens.sh` (`SALES_MANAGER` in the scope mapping of client scope `roles`) | no `realm_access`, `resource_access` or `aud` | failed, all four expectations |
| `canarealm-canary-role` unassigned on the client's *Service accounts roles* tab | no `realm_access` | failed: `realm_access` and the realm role; no change rule sees it, so no change is named |
| `shop-api` `orders:read` unassigned there | no `resource_access` and no `aud` | failed: the client role and the audience; no change is named either |
| `roles` removed from the client's default client scopes | no `realm_access`, `resource_access` or `aud` | failed, all four; `default-scope-removed` opens its own DANGER |
| *Full scope allowed* off in `canarealm-canary-dedicated` | no `realm_access`, `resource_access` or `aud` | failed, all four |
| *Always use lightweight access token* on (client *Advanced* tab) | no `realm_access`, `resource_access`, `aud` and some other claims | failed, all four |
| *Service accounts roles* off | login refused (HTTP 401, `unauthorized_client`) | error (`login-refused`); a WARNING after three runs in a row |
| Client disabled | login refused (HTTP 401, `invalid_client`) | error (`login-refused`) |

Turning service accounts off and on again creates a new service-account user that has only the realm's
default roles. Its token still has `realm_access`, so the canary then fails with three expectations: the
realm role, the client role and the audience.

## Teams and PagerDuty without the real services

Microsoft Teams and PagerDuty alerts are Canarealm Pro features of the official image, like the token
canary above. The lab never talks to Microsoft or PagerDuty: two local recorders stand in for them. Write
`build/chat-recorder.py` as shown in
[docs/alerts.md](../../docs/alerts.md#trying-it-without-a-real-bot), then start the recorders from the
repository root, each in its own terminal (ports 8193 and 8194 are not used by the lab):

```bash
python3 -I build/chat-recorder.py 8193 ''                                                    # Teams
python3 -I build/chat-recorder.py 8194 '{"status":"success","message":"Event processed"}'    # PagerDuty
```

Start Canarealm as in the walk-through above, with your license settings and these values:

```bash
CANAREALM_ALERTS_TEAMS_ENABLED=true \
CANAREALM_ALERTS_TEAMS_WEBHOOKURL='http://127.0.0.1:8193/workflows/lab/triggers/manual/paths/invoke?api-version=1&sig=lab' \
CANAREALM_ALERTS_PAGERDUTY_ENABLED=true \
CANAREALM_ALERTS_PAGERDUTY_EVENTSURL=http://127.0.0.1:8194/v2/enqueue \
CANAREALM_ALERTS_PAGERDUTY_ROUTINGKEY=0123456789abcdef0123456789abcdef \
CANAREALM_PUBLICURL=http://localhost:8190 \
```

The log shows `Microsoft Teams alerts are on: the outbox is sent every PT30S` and `PagerDuty alerts are
on: ...`. What to expect:

- `break-tokens.sh`: the Teams recorder prints two cards (`"type": "message"` with an Adaptive Card, the
  red header "DANGER realm shop", the title and an "Open problem" button), first the `scope-mapping`
  problem, then the token canary. The PagerDuty recorder prints two events with `"event_action":
  "trigger"`, `"severity": "critical"` and the dedup keys `canarealm-<tag>-problem-1` and
  `canarealm-<tag>-problem-2`. Canarealm logs the tag once: `PagerDuty dedup keys of this installation
  look like canarealm-<tag>-problem-<id>`.
- `fix-tokens.sh --delete-role`: two green "FIXED" cards and two events with `"event_action": "resolve"`
  and the same dedup keys.
- Accepting a WARNING problem on its page gives a resolve within one sender interval, but no Teams card,
  the same rule as for e-mail.

To see the retries, stop a recorder with Ctrl+C: the next alert logs `could not be sent by teams (attempt
1), next attempt in PT30S`, and it goes out once the recorder runs again. Canarealm treats the recorder's
200 like the 202 of the real services.

### Metrics in the lab

Add a token and turn metrics on in the same command:

```bash
CANAREALM_METRICS_ENABLED=true CANAREALM_METRICS_TOKEN=canarealm-metrics-0123456789abcdef-lab-secret \
```

Then, from a second terminal:

```bash
curl -s -o /dev/null -w '%{http_code}\n' http://localhost:8190/actuator/prometheus          # 401
curl -s -H 'Authorization: Bearer canarealm-metrics-0123456789abcdef-lab-secret' \
  http://localhost:8190/actuator/prometheus | grep '^canarealm_'
```

The output has `canarealm_checks_total`, `canarealm_problems_open`, `canarealm_alerts_sent_total` per
channel and, with a license, `canarealm_canary_runs_total` and `canarealm_license_phase`. The metric list
is in [docs/metrics.md](../../docs/metrics.md).

## Lab-only credentials

> **WARNING: these are public lab values. They exist only so that the scripts and the Canarealm
> `local` profile work out of the box.**

| Who | Realm | Login | Secret / password | Purpose |
|---|---|---|---|---|
| Bootstrap admin | master | `admin` | `admin` | admin console; `admin-cli` token used by the scripts |
| alice | shop | `alice` | `alice-lab-password` | realm role `customer`; `shop-api` role `orders:read` |
| bob | shop | `bob` | `bob-lab-password` | realm roles `customer`, `shop-admin`; `orders:read`, `orders:write` |
| carol | shop | `carol` | `carol-lab-password` | realm role `support`; member of group `support-team` (gives `support` + `orders:read`) |
| canarealm-reader | shop | client `canarealm-reader` | `canarealm-reader-lab-secret` | Canarealm's read-only admin-API account (client_credentials) |
| canarealm-canary | shop | client `canarealm-canary` | `canarealm-canary-lab-secret` | Canarealm's token canary (client_credentials) |
| canarealm-writer | master | client `canarealm-writer` | `canarealm-writer-lab-secret` | Canarealm's Undo writer (client_credentials), created only by `scripts/setup-writer.sh` |
| shop-api | shop | client `shop-api` | `shop-api-lab-secret` | resource-server style client that owns the `orders:*` roles |
| ops-admin | staff | `ops-admin` | `ops-admin-lab-password` | has realm role `canarealm-admin`: may sign in to Canarealm through Keycloak |
| ops-viewer | staff | `ops-viewer` | `ops-viewer-lab-password` | has no `canarealm-admin`: Canarealm refuses the sign-in |
| canarealm-ui | staff | client `canarealm-ui` | `canarealm-ui-lab-secret` | Canarealm's Keycloak sign-in (authorization code flow with PKCE) |
| Canarealm administrator | - | `admin` | `canarealm-admin-lab-password` | the administrator password of Canarealm's web interface (profile `local`) |
| Postgres | - | `keycloak` | `keycloak` | Keycloak's database (database `keycloak`) |

The two Canarealm secrets of `shop`, the `canarealm-ui` secret, the Undo writer's secret and the
administrator password are in `docker/keycloak/canarealm/application-local.yml`, Canarealm's lab file for the profile `local`. It is not
in the jar or the image: the commands here load it with `SPRING_PROFILES_ACTIVE=local` and
`SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/`.

## What is in realm `shop`

- Realm roles `customer`, `support`, `shop-admin`, `canarealm-canary-role`, plus the defaults Keycloak
  creates (`default-roles-shop`, `offline_access`, `uma_authorization`).
- Clients:
  - `shop-web`: public, standard flow, redirect `http://localhost:3000/*`. It also has
    `directAccessGrantsEnabled=true`, **lab only**, so that the scripts can log users in with a password.
  - `shop-api`: confidential, no login flows of its own, owns the client roles `orders:read` and
    `orders:write`. Because of these roles, user tokens carry `resource_access` and `aud: shop-api`.
  - `canarealm-reader`: service account only. Its `realm-management` roles are `view-realm`,
    `view-clients`, `view-events` and `view-identity-providers` (see
    [docs/reader-permissions.md](../../docs/reader-permissions.md)).
    *Full scope allowed* is off, so the same four roles are also mapped in its dedicated scope
    (`clientScopeMappings` in the realm file). It has the `kc-admin-api` client scope, which Keycloak
    26.8.2+ requires for any admin-API token.
  - `canarealm-canary`: service account only. It holds `canarealm-canary-role` and `shop-api`
    `orders:read`, so its token normally contains `realm_access`, `resource_access` and `aud` = `shop-api`.
    Canarealm's `local` profile expects them in the token canary (`realm_access` with the realm role,
    the `shop-api` role and the audience; see [The token canary in the lab](#the-token-canary-in-the-lab));
    after `break-tokens.sh` all of them are gone.
- Group `support-team` (realm role `support`, `shop-api` `orders:read`). Its only member is carol.
- Login events and admin events, including their representations, are switched on. Canarealm reads the
  admin events to show who made a change; it never stores the representations. SMTP points at Mailpit
  (`keycloak@shop.local`).
- Client scopes are **not** listed in the realm file. Keycloak creates its built-in ones (`basic`, `acr`,
  `profile`, `email`, `roles`, `web-origins`, `kc-admin-api`, ...) on import, and the clients get the realm
  defaults. Real tokens confirm this: the `roles` scope is applied, so `realm_access` and `resource_access`
  are present. The only explicit scope list is the reader's (`basic`, `roles`, `service_account`,
  `kc-admin-api`).

## Realm `staff`: signing in to Canarealm

A second, small realm in `realm/staff-realm.json` stands for the realm a company's administrators sign in
with. It is separate from `shop`, so the `shop` realm, its snapshot and its hashes stay exactly as they
are, and breaking `shop` does not lock the lab's administrators out.

- Realm role `canarealm-admin` ("May sign in to the Canarealm web interface").
- Client `canarealm-ui`: confidential (secret `canarealm-ui-lab-secret`), standard flow only, PKCE
  `S256`, redirect `http://localhost:8190/login/oauth2/code/*`. Keycloak gives it its default client
  scopes, so its access tokens carry `realm_access`.
- Users `ops-admin` (realm roles `default-roles-staff` and `canarealm-admin`) and `ops-viewer` (only
  `default-roles-staff`), with e-mail, first and last name, verified, and no required actions.

The `local` profile turns Keycloak sign-in on with the issuer `http://localhost:8180/realms/staff`. It is
a Canarealm Pro feature: without a license the sign-in page shows only the administrator password, and
startup says that Keycloak sign-in stays off. Use `localhost`, not `127.0.0.1`, in the browser and in the
setting: the issuer in the tokens is the address Keycloak was called with.

## The web interface in the lab

Start the lab and Canarealm with the `local` profile, with short intervals:

```bash
docker compose -f docker/keycloak/docker-compose.yml up -d && docker/keycloak/scripts/wait-for-keycloak.sh
./gradlew :canarealm-app:bootJar
rm -rf build/lab-data
SPRING_PROFILES_ACTIVE=local SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/ \
  CANAREALM_KEYCLOAK_CHECKINTERVAL=15s CANAREALM_DATA_DIR=build/lab-data \
  CANAREALM_PUBLIC_URL=http://localhost:8190 java -jar canarealm-app/build/libs/canarealm-app-0.1.0-SNAPSHOT.jar
```

1. Open http://localhost:8190. The browser goes to the sign-in page. Sign in as `admin` /
   `canarealm-admin-lab-password`. With a license, **Sign in with Keycloak** also works as `ops-admin` /
   `ops-admin-lab-password`; `ops-viewer` gets "You do not have access to Canarealm".
2. After the first check the dashboard says "All clear. The first snapshot is saved."
3. Run `docker/keycloak/scripts/break-tokens.sh`. Within one check the dashboard shows "Action needed"
   and the DANGER problem (with a license also the token canary's DANGER), and Mailpit has the alert.
4. The problem page (`/problems/1`, also the target of the chat buttons) says why it matters and how to
   fix it. **Changes** › change 1 shows "Role SALES_MANAGER was added to the realm scope mapping of client
   scope 'roles'", who did it, and the two snapshots side by side under `clientScopes › roles ›
   scopeMappings › realm`.
5. Run `docker/keycloak/scripts/fix-tokens.sh --delete-role`. The next check closes the problem as
   `FIXED`, Mailpit gets the "fixed" e-mail, and the dashboard is green again.
6. For a WARNING to accept, map a role to the optional `phone` scope:
   `INCIDENT_ROLE=PHONE_AUDITOR INCIDENT_CLIENT_SCOPE=phone docker/keycloak/scripts/break-tokens.sh`. Open
   the new WARNING, choose **Accept…**, enter a reason and confirm. The problem is `ACCEPTED`;
   `INCIDENT_ROLE=PHONE_AUDITOR INCIDENT_CLIENT_SCOPE=phone docker/keycloak/scripts/fix-tokens.sh --delete-role`
   then sends no "fixed" e-mail for it.

With `curl`, keep a cookie jar and send the `_csrf` value of each form back, as the
[README](../../README.md#7-the-web-interface) shows. Keycloak marks its sign-in cookies `Secure` and
`SameSite=None` even over plain HTTP. Browsers and curl (7.79 or newer) still send such cookies to
`localhost`, so `curl -c jar -b jar` also carries a Keycloak sign-in through the `staff` realm's login
form: start at `/oauth2/authorization/keycloak`, post `username`, `password` and an empty `credentialId`
to the `action` of Keycloak's form (it contains `login-actions/authenticate`), then follow the redirect
back to `/login/oauth2/code/keycloak`.

## The Pro risk rules in the lab

`scripts/risky-change.sh <rule>` makes one of the nine risky changes the Pro risk rules report, and
`scripts/risky-change.sh <rule> --undo` takes it back. The Pro risk rules are part of the official image
only; with a build from the community source the changes appear as change items without a problem (see
the end of this section). Start Canarealm as in
[The web interface in the lab](#the-web-interface-in-the-lab), with a Canarealm Pro license and
`CANAREALM_KEYCLOAK_CHECKINTERVAL=15s`, and open Mailpit at http://localhost:8025. Then, for each rule:
run the change, wait for one check, look at the dashboard, the problem page and the alert e-mail; run the
undo, wait for one check, and the problem is `FIXED` with a "fixed" e-mail.

| Rule | Change | Problem | Undo |
|---|---|---|---|
| `4` `wildcard-redirect` | adds `*` to the redirect URIs of `shop-web` | DANGER `wildcard-redirect-uri`: "Wildcard redirect URI '*' was added to client 'shop-web'" | removes it |
| `5` `legacy-grants` | turns on direct access grants of `shop-api` | WARNING `legacy-grant-enabled`: "Direct access grants were turned on for client 'shop-api'" | turns them off |
| `6` `public-client` | makes `shop-api` public | DANGER `client-made-public`: "Client 'shop-api' was made public: it no longer needs its client secret" | makes it confidential with its lab secret |
| `7` `brute-force` | turns brute-force detection off (run `--prepare` first, see below) | DANGER `brute-force-off`: "Brute-force detection was turned off" | `--fix` turns it on; `--undo` returns to the lab import (off) |
| `8` `long-tokens` | gives `shop-web` its own access token lifespan of 2 hours | WARNING `lifetime-increased`: "Client 'shop-web': Access Token Lifespan was raised to 2 hours (limit 1 hour)" | removes it |
| `9` `admin-role` | adds `realm-management` `manage-users` to `default-roles-shop` | DANGER `admin-role-granted`: "Every user of the realm now gets admin role manage-users: it was added to the default roles (default-roles-shop)" | removes it |
| `10` `otp-off` | disables "Browser - Conditional 2FA" in the `browser` flow | WARNING `password-or-otp-weakened`: "One-time codes (OTP) are asked for less at login: ..." | sets it back to CONDITIONAL |
| `11` `ssl-none` | sets Require SSL to none | DANGER `ssl-not-required`: "Require SSL was set to none: logins can travel unencrypted" | sets it back to external requests |
| `12` `new-idp` | adds the OpenID Connect identity provider `lab-risky-idp` | WARNING `identity-provider`: "Identity provider 'lab-risky-idp' (oidc) was added: a new way to sign in to this realm" | deletes it |

The rule can be named by its number, the short name above or its rule id. Every step is idempotent, and
after `--undo` the check log line shows the hash of the lab import again (`hash 2f32a6bb0a16`).

Brute-force detection is off in the lab import, and a rule only reports a change from on to off. So the
lab import itself is the risky state, and the demo has one more step: `risky-change.sh brute-force
--prepare` (turns it on), wait for one check, `risky-change.sh brute-force` (the DANGER opens; the realm
is back at the lab import), `risky-change.sh brute-force --fix` (turns it on: `FIXED`), and
`risky-change.sh brute-force --undo` (back to the lab import, `hash 2f32a6bb0a16`). Canarealm sees the
undo as turning brute-force detection off again and opens the DANGER once more; accept it on the
problem's page. The password policy half of `password-or-otp-weakened` has the same property (the lab
import has no password policy), so the script shows that rule with the OTP step.

Without a license the same changes only appear as change items: "Client 'shop-web': redirect URI '*' was
added", "Realm setting 'sslRequired' changed from 'external' to 'none'", and so on, with no problem and no
alert. The free rules still work: `break-tokens.sh` opens its DANGER as before.

## Undo in the lab

Undo (a Pro feature, see [docs/undo.md](../../docs/undo.md)) writes through its own client, the writer.
`scripts/setup-writer.sh` creates it in the lab's **master** realm as `canarealm-writer`, with the
service-account roles `manage-clients`, `manage-realm` and `manage-identity-providers` of the master client
`shop-realm`, *Full scope allowed* off and the same roles in its dedicated scope. Realm `shop` itself is not
changed, so its hashes stay as they are. The script is idempotent (a second run changes nothing and keeps
the secret), checks that the writer's token can read `shop` and is refused on master, and `--remove`
deletes the client again. The lab file already sets `canarealm.undo.writer.*` to this client.

The one-click demo, with the jar (see [The web interface in the lab](#the-web-interface-in-the-lab)) and a
Canarealm Pro license:

```bash
docker compose -f docker/keycloak/docker-compose.yml up -d --pull never
docker/keycloak/scripts/wait-for-keycloak.sh
docker/keycloak/scripts/setup-writer.sh
SPRING_PROFILES_ACTIVE=local SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/ \
  CANAREALM_KEYCLOAK_CHECKINTERVAL=15s java -jar canarealm-app/build/libs/canarealm-app-0.1.0-SNAPSHOT.jar
docker/keycloak/scripts/break-tokens.sh
```

1. Within 15 seconds the check stores change 1 (hash `5edb3c506fa5`) and opens the DANGER problem "Role
   SALES_MANAGER was added to client scope 'roles'"; the token canary fails and opens its own DANGER.
2. On the problem page, **Undo…** opens the preview: step 1 "Remove role SALES_MANAGER from the realm scope
   mapping of client scope 'roles'", step 2 "Delete realm role SALES_MANAGER, which change 1 created",
   both checked against Keycloak, and the writer account that will write them.
3. **Undo change 1…** opens the confirmation. Type `SALES_MANAGER` (the role was created by the change, so
   deleting it needs its name) and press Enter or confirm.
4. The result page shows both steps done and the check right after: snapshot 3 with hash `2f32a6bb0a16`, the
   same as before change 1. Problem 1 is `FIXED`, "it was undone in Canarealm by admin (administrator
   password), undo 1", with one "fixed" e-mail in Mailpit and no other mail. The token canary runs after the
   check, passes, and closes its problem too.

Every other supported change works the same way: `risky-change.sh wildcard-redirect`, `legacy-grants`,
`long-tokens`, `otp-off`, `ssl-none` and `new-idp` (type the alias `lab-risky-idp`) are undone to
`2f32a6bb0a16`, and so are a changed and a deleted protocol mapper and a removed realm or client default
scope. Undoing `risky-change.sh brute-force --fix` (which turned brute-force detection on) shows a weakening:
the preview has a red banner naming the DANGER it would bring back, and the realm name `shop` must be typed.
Two others show the limits: `admin-role` is listed as "Not undoable here", because only a writer that holds
`manage-users` itself may remove it from the default roles (give it that role and list it in
`canarealm.undo.writer.admin-roles`, or run `risky-change.sh admin-role --undo`), and `public-client` (type
`shop-api`) makes the client confidential again with a new secret, so the hash differs until
`risky-change.sh public-client --undo` sets the lab secret. To see a conflict, open
the confirmation of `ssl-none`, set Require SSL to `all` in the admin console, and confirm: the undo is
refused, and nothing is written. To see Canarealm without a writer, start the jar with both writer values
empty (`CANAREALM_UNDO_WRITER_CLIENTID= CANAREALM_UNDO_WRITER_CLIENTSECRET=`): the preview explains what is
needed. A client id without its secret, or a secret without a client id, stops the start with a clear
message. Without a license there is no Undo at all.

## The image against the lab

The same walk-through works with the container image instead of the jar. Build the image into the local
Docker, start a fresh lab, and run the image with the lab values as environment variables. With Docker
Desktop (macOS, Windows), `host.docker.internal` reaches the lab's ports on the host:

```bash
./gradlew :canarealm-app:jibDockerBuild
docker compose -f docker/keycloak/docker-compose.yml down -v
docker compose -f docker/keycloak/docker-compose.yml up -d && docker/keycloak/scripts/wait-for-keycloak.sh
docker run -d --name canarealm-app --memory 768m --read-only --tmpfs /tmp:rw,noexec,nosuid,size=64m \
  --cap-drop ALL --security-opt no-new-privileges:true -p 127.0.0.1:8190:8190 \
  -e CANAREALM_KEYCLOAK_URL=http://host.docker.internal:8180 -e CANAREALM_KEYCLOAK_REALM=shop \
  -e CANAREALM_KEYCLOAK_READER_CLIENTSECRET=canarealm-reader-lab-secret \
  -e CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET=canarealm-canary-lab-secret \
  -e 'CANAREALM_UI_ADMIN_PASSWORD={noop}canarealm-admin-lab-password' \
  -e CANAREALM_ALERTS_MAIL_ENABLED=true -e CANAREALM_ALERTS_MAIL_FROM=canarealm@lab.local \
  -e CANAREALM_ALERTS_MAIL_TO=secops@lab.local -e SPRING_MAIL_HOST=host.docker.internal -e SPRING_MAIL_PORT=1025 \
  -e CANAREALM_KEYCLOAK_CHECKINTERVAL=15s \
  canarealm-community:0.1.0-SNAPSHOT
docker logs -f canarealm-app
```

- The checks log `configured for realm 'shop' at http://host.docker.internal:8180`, the first snapshot
  has the pristine hash `2f32a6bb0a16`, and `break-tokens.sh` and `fix-tokens.sh --delete-role` give the
  same snapshots, problems and Mailpit e-mails as with the jar. The web interface is at
  http://localhost:8190 (`admin` / `canarealm-admin-lab-password`).
- The token and the admin calls both go through `host.docker.internal`, so the admin-API audience
  matches; the canary's issuer is `http://host.docker.internal:8180/realms/shop`.
- On Linux the lab's ports listen on `127.0.0.1` only. Run the image with `--network host` there, use
  `http://localhost:8180` and `SPRING_MAIL_HOST=localhost`, and leave out `-p`.
- The data is in an anonymous volume on `/data`. `docker rm -f -v canarealm-app` removes the container
  together with it.
- A build from the community source names the image `canarealm-community:<version>`; the official build
  names it `ghcr.io/iamtechavi/canarealm:<version>`.

## Several realms (Pro)

Watching several realms is a Pro feature (see [docs/realms.md](../../docs/realms.md)). The lab has what it
needs:

- **Realm `partners`** (`realm/partners-realm.json`), imported next to `shop`. It has admin events on, the
  clients `partner-app` (public) and `partner-api` (confidential, owns the roles `invoices:read` and
  `invoices:write`), and its own canary client `canarealm-canary` with the secret
  `canarealm-partners-canary-lab-secret`, whose service account holds `canarealm-canary-role` and
  `invoices:read`. It has no reader client: the master reader reads it. `shop-realm.json` is unchanged, so
  the `shop` hashes (`2f32a6bb0a16` pristine) stay the same.
- **`scripts/setup-master-reader.sh [--add] [--discover] [--remove] [REALM...]`** creates the read-only
  client `canarealm-reader` in the **master** realm (secret `canarealm-master-reader-lab-secret`), with Full
  scope allowed off, `kc-admin-api` as a default scope, and one master realm role, `canarealm-reader-realms`,
  on its service account and in its dedicated scope. The role holds `view-realm`, `view-clients`,
  `view-events` and `view-identity-providers` of `<realm>-realm` for each named realm (default
  `shop partners`). Named realms replace the earlier list; `--add` keeps it and adds to it. `--discover`
  also gives `view-clients` of `master-realm`, so that Canarealm can report realms it has no roles of.
  Idempotent; `--remove` deletes the client and the role.
- **`scripts/check-master-reader.sh [REALM...]`** logs in as the master reader and runs the probe matrix of
  `check-reader.sh` on every realm it should watch (the named ones, or every realm it can list or discover,
  without `master` and `staff`): the reads must answer 200, users, secrets and writes 403, and creating a
  realm 403. A realm it cannot read is reported with the roles to give. Exits 0 when all is as expected,
  2 when only some realms cannot be read, 1 on any unexpected answer.
- **`scripts/create-lab-realm.sh [--remove] [NAME]`** creates a small realm (default `extra`) while
  Canarealm runs, with no reader roles, to show what happens to a new realm. `--remove` deletes it.
- **`canarealm/application-multi.yml`**, for the profiles `local,multi`: also watch `partners`, skip `master`
  and `staff` when all realms are on, read with the master reader, and run a canary in `partners` that
  expects `canarealm-canary-role` and the audience `partner-api`. `application-local.yml` is not changed.

The demo, with the jar (see [The web interface in the lab](#the-web-interface-in-the-lab)) and a Canarealm
Pro license key in a file:

```bash
docker compose -f docker/keycloak/docker-compose.yml up -d --pull never
docker/keycloak/scripts/wait-for-keycloak.sh
docker/keycloak/scripts/setup-master-reader.sh
docker/keycloak/scripts/check-master-reader.sh
SPRING_PROFILES_ACTIVE=local,multi SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/ \
  CANAREALM_LICENSE_FILE=/path/to/license.key CANAREALM_KEYCLOAK_CHECKINTERVAL=15s \
  CANAREALM_KEYCLOAK_ALLREALMS=true java -jar canarealm-app/build/libs/canarealm-app-0.1.0-SNAPSHOT.jar
```

1. The log says `configured for all realms at http://localhost:8180 (first realm 'shop', also 'partners'
   and every realm the reader can list, except master, staff)`, and the first round stores the first
   snapshot of each realm. The top bar of the web interface has the realm switcher, and **All realms** lists
   both.
2. `KC_REALM=partners docker/keycloak/scripts/break-tokens.sh` opens a DANGER problem in `partners` only,
   with the mail `[Canarealm] DANGER realm partners: Role SALES_MANAGER was added to client scope 'roles'`
   in Mailpit; the canary of `partners` fails, the one of `shop` passes. `break-tokens.sh` without
   `KC_REALM` does the same in `shop` only.
3. `docker/keycloak/scripts/create-lab-realm.sh` creates `extra`. With no roles, the reader cannot see it.
   `docker/keycloak/scripts/setup-master-reader.sh --add extra` gives the roles, and the next round logs
   `New realm 'extra' at http://localhost:8180: Canarealm watches it from now on`. Give only `view-realm` by
   hand in the admin console first to see the "cannot be read" warning with the missing roles instead.
4. For Undo in `partners`, give the writer the roles of `partners-realm` too:
   `KC_REALM=partners docker/keycloak/scripts/setup-writer.sh` (it keeps the `shop-realm` roles). Undoing
   the `partners` change writes to `partners` only.
5. Without the license key, or in a build from the community source, Canarealm watches only `shop` and says
   why in the log, on the dashboard and in Settings.

Clean up with `docker/keycloak/scripts/create-lab-realm.sh --remove`,
`docker/keycloak/scripts/setup-master-reader.sh --remove` and `KC_REALM=partners
docker/keycloak/scripts/fix-tokens.sh --delete-role`, or simply `down -v`.

## Scripts

They need bash 3.2+, `curl`, `jq` and `base64`, and they run from any directory. Each one sources
`scripts/lib.sh`. Every script accepts `--help` and exits 1 on an unknown argument.

| Script | What it does |
|---|---|
| `scripts/wait-for-keycloak.sh [SECONDS]` | Polls `http://localhost:9100/health/ready` until it reports `UP` (default timeout 180 s, or `KC_WAIT_TIMEOUT`). Then checks that realm `shop` is served. Prints a clear error on timeout. |
| `scripts/show-tokens.sh` | Logs in as alice, bob, carol (password grant via `shop-web`) and as the canary (client_credentials). Prints one row per login: whether `realm_access` and `resource_access` exist, the `resource_access` keys, `aud` and the realm roles. |
| `scripts/break-tokens.sh` | **Reproduces the incident.** Creates realm role `SALES_MANAGER`, which nobody holds, if it is missing. Adds it to the realm scope mapping of the client scope `roles`. Idempotent. |
| `scripts/fix-tokens.sh [--delete-role]` | Removes that scope mapping (idempotent). `--delete-role` also deletes `SALES_MANAGER`, but refuses if a user holds the role. Warns and exits 2 if other role scope mappings still restrict the `roles` scope, because any mapping left there still decides who gets the scope. |
| `scripts/verify-incident.sh` | End-to-end self-test with `PASS`/`FAIL` lines: baseline (all four tokens have `realm_access` + `resource_access`), then break (none have them, while the reader can still use the admin API), then fix (all have them again). It then runs `fix-tokens.sh` once more as cleanup (with `--delete-role` if this run created `SALES_MANAGER`) and prints `RESULT` last. Exit code 0 only if everything, cleanup included, passed. If the script stops early (error, Ctrl-C), an EXIT trap runs the same cleanup. |
| `scripts/risky-change.sh <rule> [--undo \| --prepare \| --fix]` | **Makes one risky change** for a Pro risk rule (rules 4 to 12, by number, short name or rule id) in realm `shop`, or undoes it with `--undo`; see [The Pro risk rules in the lab](#the-pro-risk-rules-in-the-lab). Idempotent. After `--undo` the realm is back at the lab import. `--prepare` and `--fix` are only for `brute-force` (explained there). Creates only the temporary identity provider `lab-risky-idp`, which `--undo` deletes. |
| `scripts/setup-writer.sh [--remove]` | Creates the Undo writer `canarealm-writer` in the **master** realm with only the roles `manage-clients`, `manage-realm` and `manage-identity-providers` of the master client `shop-realm`; see [Undo in the lab](#undo-in-the-lab). Idempotent, never changes an existing secret, does not touch realm `shop`. `--remove` deletes the client. |
| `scripts/setup-master-reader.sh [--add] [--discover] [--remove] [REALM...]` | Creates the read-only reader `canarealm-reader` in the **master** realm for watching several realms; see [Several realms (Pro)](#several-realms-pro). Idempotent, never changes an existing secret, does not touch the watched realms. |
| `scripts/check-master-reader.sh [REALM...]` | Probe matrix of the master reader on every realm it should watch; exits 2 when some realms cannot be read yet. |
| `scripts/create-lab-realm.sh [--remove] [NAME]` | Creates (or removes) the small realm `extra` at run time, with no reader roles. |
| `scripts/check-reader.sh` | Logs in as `canarealm-reader` and prints a matrix of admin endpoints. **need**: must answer 200. **limit**: needs more than read-only rights, so 403 is expected (documented). **deny**: users, secrets and every kind of change must answer 403. Three content checks follow: the realm representation is complete, client secrets are masked, and the `roles` scope mapping is readable. Exits 1 on any unexpected result. The admin token is used only to look up ids and request bodies, so a missing reader right still produces a full matrix. |

The write probes in `check-reader.sh` are built to change nothing: the PUT probes send each object back
unchanged, and the DELETE targets a role that does not exist (403 means no right, 404 would mean the
right exists). A wrongly allowed POST would create a role or user, or add `customer` to the `roles` scope
mapping (which breaks carol's tokens). An EXIT trap removes all of these again.

Typical session:

```bash
docker compose -f docker/keycloak/docker-compose.yml up -d
docker/keycloak/scripts/wait-for-keycloak.sh
docker/keycloak/scripts/show-tokens.sh          # everyone has realm_access
docker/keycloak/scripts/break-tokens.sh
docker/keycloak/scripts/show-tokens.sh          # nobody has realm_access / resource_access / aud
docker/keycloak/scripts/fix-tokens.sh --delete-role
docker/keycloak/scripts/verify-incident.sh      # full self-test, leaves the lab fixed
docker/keycloak/scripts/check-reader.sh         # reader permission matrix
docker/keycloak/scripts/risky-change.sh ssl-none        # a risky change for a Pro rule
docker/keycloak/scripts/risky-change.sh ssl-none --undo # and back to the lab import
docker/keycloak/scripts/setup-writer.sh                 # the Undo writer in the master realm
```

Environment overrides for the scripts (all optional):

| Variable | Default |
|---|---|
| `KC_URL` | `http://localhost:8180` |
| `KC_MANAGEMENT_URL` | `http://localhost:9100` |
| `KC_REALM` | `shop` |
| `KC_ADMIN_USERNAME` / `KC_ADMIN_PASSWORD` | `admin` / `admin` |
| `KC_WAIT_TIMEOUT` | `180` (seconds, `wait-for-keycloak.sh`) |
| `USER_LOGIN_CLIENT_ID` | `shop-web` |
| `CANARY_CLIENT_ID` / `CANARY_CLIENT_SECRET` | `canarealm-canary` / `canarealm-canary-lab-secret` |
| `READER_CLIENT_ID` / `READER_CLIENT_SECRET` | `canarealm-reader` / `canarealm-reader-lab-secret` |
| `INCIDENT_ROLE` / `INCIDENT_CLIENT_SCOPE` | `SALES_MANAGER` / `roles` |
| `RISKY_IDP_ALIAS` | `lab-risky-idp` (`risky-change.sh new-idp`) |
| `SHOP_API_CLIENT_SECRET` | `shop-api-lab-secret` (`risky-change.sh public-client --undo`) |
| `WRITER_CLIENT_ID` / `WRITER_CLIENT_SECRET` | `canarealm-writer` / `canarealm-writer-lab-secret` (`setup-writer.sh`) |
| `WRITER_ROLES` | `manage-clients manage-realm manage-identity-providers` (`setup-writer.sh`) |
| `MASTER_READER_CLIENT_ID` / `MASTER_READER_CLIENT_SECRET` | `canarealm-reader` / `canarealm-master-reader-lab-secret` (`setup-master-reader.sh`, `check-master-reader.sh`) |
| `MASTER_READER_ROLE` | `canarealm-reader-realms` |
| `READER_REALMS` | `shop partners` (`setup-master-reader.sh` without realm names) |
| `READER_EXCLUDE` | `master staff` (`check-master-reader.sh`) |

## Background notes

The notes live in the repository's `docs/` folder:

- [docs/incident.md](../../docs/incident.md): the incident in plain English, and the Keycloak rule
  behind it, with verified citations.
- [docs/alerts.md](../../docs/alerts.md): Canarealm's alerts (e-mail, Telegram, Slack, Teams, PagerDuty) and how to test
  them with Mailpit and local recorders.
- [docs/canary.md](../../docs/canary.md): the token canary, its expectations and how to set up its client.
- [docs/web-ui.md](../../docs/web-ui.md): Canarealm's web interface, signing in with the administrator
  password or through Keycloak, and accepting a problem.
- [docs/reader-permissions.md](../../docs/reader-permissions.md): exactly which `realm-management` roles
  the reader needs, probe results, the customer setup steps, and the surprises (partial-export needs
  `manage-realm`, groups are invisible without `view-users`, the `kc-admin-api` audience check, Full
  scope allowed).

## Good to know

- Keycloak is limited to 1.5 GB of memory (`mem_limit`). Its JVM sizes the heap from the container limit
  (initially 50 %, at most 70 %). Without a limit it sizes the heap from all of Docker's memory, and when
  other containers already use most of that memory it can be killed (out of memory) during the first
  start.
- The Keycloak image has no `curl` or `wget`. Its healthcheck therefore sends a raw HTTP request to the
  management port with bash's `/dev/tcp` and requires `HTTP/1.1 200` from `/health/ready`, which answers
  503 while Keycloak is starting. Keycloak waits for healthy Postgres and Mailpit containers.
- Postgres is pinned to `17.12-alpine`, and its data lives in `/var/lib/postgresql/data`. Postgres 18
  images use a different data directory, so a major upgrade needs `down -v`.
- The issuer (`iss`) of the tokens is whatever URL you call Keycloak with, because the hostname is
  dynamic in dev mode. From the host this is `http://localhost:8180/realms/shop`. A token fetched through
  `http://127.0.0.1:8180` has another issuer, so the token canary must use the same address as
  `canarealm.keycloak.url`.
- The admin console shows a "temporary admin" banner. That is expected for the bootstrap admin.
- The bootstrap admin's `admin-cli` token lives for only 60 seconds. The scripts fetch a new one each run.
- Keycloak logs a deprecation warning about "Full scope allowed" for every token request of a client
  that still has it. `shop-web`, `shop-api` and `canarealm-canary` keep Keycloak's default
  (`fullScopeAllowed=true`), so that they look like a typical customer's clients. `canarealm-reader` has
  it off, as in the recommended customer setup.
