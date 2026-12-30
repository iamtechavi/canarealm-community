# Installing Canarealm with Docker Compose

This guide installs Canarealm on one Linux server with Docker Compose. When you are done, Canarealm checks
one Keycloak realm every 5 minutes, keeps its data in a Docker volume, and shows its web interface on the
server's port 8190. The first part (steps 1 to 6) takes about 10 minutes. The sections after it are
optional: e-mail alerts, TLS, PostgreSQL, backups and upgrades.

Canarealm is one container, `ghcr.io/iamtechavi/canarealm`, for `linux/amd64` and `linux/arm64`, tagged with
its version. It needs no other service: its database is an H2 file in a volume. For Kubernetes, see
[kubernetes.md](kubernetes.md). This is the official image: the free features plus the Pro module, whose
features stay off without a license key. An image built from the community source has the free features
only; the guide works the same with it (see the note below).

> **Before the first release.** The image and the release downloads below exist from the first release on.
> Until then, build the image yourself from a clone of the community repository (JDK 25 and Docker
> needed): `./gradlew -Pversion=0.1.0 :canarealm-app:jibDockerBuild` (the configuration cache report that
> Gradle prints for it is expected). It puts `canarealm-community:0.1.0`, with the free features only, into
> the local Docker, built for the CPU type of the machine you build on; for a server with another CPU type,
> add `-Djib.from.platforms=linux/amd64` (or `linux/arm64`). Copy it to the server with
> `docker save canarealm-community:0.1.0 | ssh you@server docker load`. In step 2, copy
> `deploy/compose/docker-compose.yml` and the optional files of the table from the clone, copy
> `deploy/compose/.env.example` as `.env` and `deploy/compose/canarealm.env.example` as `canarealm.env`, set
> `CANAREALM_IMAGE=canarealm-community:0.1.0` in `.env`, and run the `chmod 600` line. An image loaded
> this way is not in a registry, so skip `docker compose pull` in [Upgrades](#upgrades).

## Before you start

You need:

- A Linux server, x86-64 or arm64, with about 1 GB of free memory.
- Docker Engine 25 or newer with the Compose plugin. Check with `docker version` and `docker compose
  version`. The health check in the Compose file needs Engine 25.
- A Keycloak 26 that the server can reach over HTTP or HTTPS. Canarealm is tested with Keycloak 26.5 to
  26.8. Keycloak never connects to Canarealm; only Canarealm calls Keycloak.
- An administrator account for the realm you want to watch: the admin of the `master` realm, or a user
  with the `realm-admin` role of that realm. You need it only once, to create the reader client.
- `curl` on the server. The command-line ways of step 1 also need `jq` (the curl way and the check) or
  only Docker (the `kcadm.sh` way).
- Some downloads on the first run: the Canarealm image (about 280 MB unpacked), the Keycloak image for
  the `kcadm.sh` way of step 1 (about 475 MB; the curl way needs none), and the small `httpd` image that
  makes the password hash in step 4 (or use `htpasswd` from your distribution's `apache2-utils` or
  `httpd-tools` package).

Run the commands as a user who may use Docker (a member of the `docker` group, or with `sudo`).

## Step 1: Create the reader client in Keycloak

Canarealm logs in to Keycloak with one client of the watched realm, **`canarealm-reader`**. It reads the
realm settings through the Keycloak admin API and gets four read-only roles of `realm-management`:
`view-realm`, `view-clients`, `view-events` and `view-identity-providers`. It can change nothing and
cannot read users. Why each role is needed is explained in [reader-permissions.md](reader-permissions.md).

The token canary, a Canarealm Pro feature, logs in with a second client of its own. You need it only
with a Pro license; how to create it is in [canary.md](canary.md#setting-up-the-canary-client-in-keycloak).
Without a license, Canarealm runs without that client.

Turn on **admin events** in the watched realm as well. Without them Canarealm still sees every change,
but it cannot tell who made it: the change, the problem and the alert then say `Who: unknown`. Each way
below turns them on.

Pick one of the three ways below. Each one ends with the reader client secret, which goes into
`canarealm.env` in step 3.

### The admin console

Open the admin console and switch to the realm you want to watch.

1. *Clients > Create client*. Client type `OpenID Connect`, Client ID `canarealm-reader`. On the next
   page turn **Client authentication** on and **Service accounts roles** on. Turn **Standard flow** and
   **Direct access grants** off. Save.
2. *Credentials* tab: copy the **Client secret**.
3. *Service accounts roles* tab, *Assign role*, filter by clients, search `realm-management`, and select
   `view-realm`, `view-clients`, `view-events` and `view-identity-providers`. Assign.
4. *Client scopes* tab, *Add client scope*: select `kc-admin-api` and add it as **Default**, not
   Optional. Canarealm asks for no extra scope when it logs in, so an Optional scope is never used.
   Keycloak versions before 26.8.2 do not have this scope; skip this step there.
5. *Client scopes* tab, open `canarealm-reader-dedicated`, *Scope* tab: turn **Full scope allowed** off.
   Then *Assign role*, filter by clients, and assign the same four `realm-management` roles here too.
   Without them every admin call answers 403.
6. *Realm settings > Events > Admin events settings*: turn **Save events** on and Save. Leave
   **Include representation** off; Canarealm does not need it.

### One copy-paste block with kcadm.sh

This runs Keycloak's own admin tool in a throw-away Keycloak container, so nothing is installed. Set the
four values in the first line, then paste the whole block into a bash or zsh shell. It asks for the
admin password without showing it.

```bash
export KC_URL=https://sso.example.com KC_REALM=my-realm KC_ADMIN_REALM=master KC_ADMIN_USER=admin
printf 'Keycloak admin password: '; read -rs KC_ADMIN_PASSWORD; echo; export KC_ADMIN_PASSWORD
docker run --rm -i -e KC_URL -e KC_REALM -e KC_ADMIN_REALM -e KC_ADMIN_USER -e KC_ADMIN_PASSWORD \
  --entrypoint bash quay.io/keycloak/keycloak:26.8.3 -s <<'EOF'
set -euo pipefail
kc() { /opt/keycloak/bin/kcadm.sh "$@" --config /tmp/kcadm.config; }
kc config credentials --server "$KC_URL" --realm "$KC_ADMIN_REALM" --user "$KC_ADMIN_USER" --password "$KC_ADMIN_PASSWORD"
if [ -n "$(kc get clients -r "$KC_REALM" -q clientId=canarealm-reader --fields id --format csv --noquotes)" ]; then
  echo "The client canarealm-reader already exists in realm $KC_REALM: nothing was changed" >&2
  exit 1
fi
reader=$(kc create clients -r "$KC_REALM" -i -s clientId=canarealm-reader -s 'name=Canarealm reader' \
  -s publicClient=false -s serviceAccountsEnabled=true -s standardFlowEnabled=false \
  -s directAccessGrantsEnabled=false -s implicitFlowEnabled=false -s fullScopeAllowed=false)
rm=$(kc get clients -r "$KC_REALM" -q clientId=realm-management --fields id --format csv --noquotes)
roles='view-realm view-clients view-events view-identity-providers'
for role in $roles; do
  kc add-roles -r "$KC_REALM" --uusername service-account-canarealm-reader --cclientid realm-management \
    --rolename "$role" > /dev/null
done
{
  printf '['
  sep=''
  for role in $roles; do
    printf '%s' "$sep"
    kc get "clients/$rm/roles/$role" -r "$KC_REALM" --fields id,name 2> /dev/null
    sep=','
  done
  printf ']'
} | kc create "clients/$reader/scope-mappings/clients/$rm" -r "$KC_REALM" -f - > /dev/null
scope=$(kc get client-scopes -r "$KC_REALM" --fields id,name --format csv --noquotes | sed -n 's/^\(.*\),kc-admin-api$/\1/p')
if [ -n "$scope" ]; then
  kc update "clients/$reader/default-client-scopes/$scope" -r "$KC_REALM" > /dev/null
else
  echo 'This Keycloak has no kc-admin-api scope (it is older than 26.8.2): nothing to add'
fi
kc update events/config -r "$KC_REALM" -s adminEventsEnabled=true > /dev/null
echo "Admin events are on in realm $KC_REALM"
echo "Reader client secret: $(kc get "clients/$reader/client-secret" -r "$KC_REALM" --fields value --format csv --noquotes)"
EOF
unset KC_ADMIN_PASSWORD
```

It does the same as the admin console steps and prints the reader client secret at the end. Notes:

- For a `realm-admin` user of the watched realm instead of the `master` admin, set `KC_ADMIN_REALM` to the
  watched realm.
- Use the Keycloak image tag of your own Keycloak version if you like; `26.8.3` works with every 26.x.
- When Keycloak runs on the same server and listens only on `localhost`, add `--network host` after
  `docker run --rm -i` and use its local address in `KC_URL`.
- An admin account with a one-time password (OTP) cannot log in this way; use the admin console.
- The block stops at the first error. If `canarealm-reader` already exists, it stops before it changes
  anything.

### The same with curl and jq

This needs `curl` and `jq` on the server, and nothing else. Set the same four values and the password as
in the first two lines of the block above, then paste this. The admin token of the `master` realm lasts
one minute by default, so paste it in one go. The block runs in a subshell that stops at the first error,
so a failed call (for example `HTTP 409` for a client that exists already) changes nothing after it.

```bash
(
set -euo pipefail
admin="$KC_URL/admin/realms/$KC_REALM"
token=$(printf '%s' "$KC_ADMIN_PASSWORD" | curl -fsS --data-urlencode grant_type=password \
  --data-urlencode client_id=admin-cli --data-urlencode "username=$KC_ADMIN_USER" --data-urlencode password@- \
  "$KC_URL/realms/$KC_ADMIN_REALM/protocol/openid-connect/token" | jq -r .access_token)
api() { curl -fsS -H "Authorization: Bearer $token" -H 'Content-Type: application/json' "$@"; }
if [ "$(api "$admin/clients?clientId=canarealm-reader" | jq length)" != 0 ]; then
  echo "The client canarealm-reader already exists in realm $KC_REALM: nothing was changed" >&2
  exit 1
fi
api -X POST "$admin/clients" -d '{"clientId": "canarealm-reader", "name": "Canarealm reader",
  "publicClient": false, "serviceAccountsEnabled": true, "standardFlowEnabled": false,
  "directAccessGrantsEnabled": false, "implicitFlowEnabled": false, "fullScopeAllowed": false}'
reader=$(api "$admin/clients?clientId=canarealm-reader" | jq -r '.[0].id')
rm=$(api "$admin/clients?clientId=realm-management" | jq -r '.[0].id')
roles=$(for role in view-realm view-clients view-events view-identity-providers; do
  api "$admin/clients/$rm/roles/$role"; done | jq -cs 'map({id, name})')
account=$(api "$admin/clients/$reader/service-account-user" | jq -r .id)
api -X POST "$admin/users/$account/role-mappings/clients/$rm" -d "$roles"
api -X POST "$admin/clients/$reader/scope-mappings/clients/$rm" -d "$roles"
scope=$(api "$admin/client-scopes" | jq -r '.[] | select(.name == "kc-admin-api") | .id')
[ -z "$scope" ] || api -X PUT "$admin/clients/$reader/default-client-scopes/$scope"
api "$admin/events/config" | jq -c '.adminEventsEnabled = true' | api -X PUT "$admin/events/config" -d @-
echo "Admin events are on in realm $KC_REALM"
echo "Reader client secret: $(api "$admin/clients/$reader/client-secret" | jq -r .value)"
)
unset KC_ADMIN_PASSWORD
```

The block reads the event settings, changes one field and writes them back whole, because a partial
update would reset the other event settings of the realm.

### Check the reader (optional)

This logs in as the reader, the way Canarealm does, and tries a few admin calls. It needs `curl` and
`jq`, and `KC_URL` and `KC_REALM` from above.

```bash
printf 'Reader client secret: '; read -rs READER_SECRET; echo
token=$(printf '%s' "$READER_SECRET" | curl -fsS -d grant_type=client_credentials -d client_id=canarealm-reader \
  --data-urlencode client_secret@- "$KC_URL/realms/$KC_REALM/protocol/openid-connect/token" | jq -r .access_token)
printf '%s' "$token" | jq -R 'split(".")[1] | gsub("-";"+") | gsub("_";"/") | . + "=" * ((4 - length % 4) % 4)
  | @base64d | fromjson | {aud, scope, roles: .resource_access["realm-management"].roles}'
for endpoint in "" /clients /client-scopes /roles /authentication/flows /admin-events /users; do
  printf '%-22s %s\n' "${endpoint:-/}" "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $token" \
    "$KC_URL/admin/realms/$KC_REALM$endpoint")"
done
unset READER_SECRET token
```

Expected: `aud` contains `<KC_URL>/admin/realms/<KC_REALM>`, `scope` contains `kc-admin-api` (on Keycloak
26.8.2 or newer), the roles
are the four `view-*` roles plus `query-clients`, every path answers `200`, and `/users` answers `403`.
A `401` everywhere means the `kc-admin-api` scope is missing or Optional. A `403` everywhere means the
roles are missing in the dedicated scope (step 5 of the admin console way).

## Step 2: Get the files

Make a folder for Canarealm and download the Compose files of the latest release into it:

```bash
sudo mkdir -p /opt/canarealm && sudo chown "$(id -u):$(id -g)" /opt/canarealm && cd /opt/canarealm
base=https://github.com/iamtechavi/canarealm-community/releases/latest/download
for file in docker-compose.yml docker-compose.postgres.yml docker-compose.caddy.yml Caddyfile; do
  curl -fsSLO "$base/$file"
done
curl -fsSL -o .env "$base/compose.env.example"
curl -fsSL -o canarealm.env "$base/canarealm.env.example"
chmod 600 .env canarealm.env
```

The `.env` of a release names the image of that release in `CANAREALM_IMAGE`. The release workflow attests
every release file; [security.md](security.md#checking-a-release) shows how to check them.

| File | What it is |
|---|---|
| `docker-compose.yml` | Canarealm with its data in the volume `canarealm_data` |
| `docker-compose.postgres.yml` | optional: adds a PostgreSQL container (see [PostgreSQL instead of H2](#postgresql-instead-of-h2)) |
| `docker-compose.caddy.yml`, `Caddyfile` | optional: adds Caddy as a TLS reverse proxy (see [TLS and a reverse proxy](#tls-and-a-reverse-proxy)) |
| `.env` | values for Compose itself: which files to use, the image, the port, the memory limit |
| `canarealm.env` | Canarealm's settings and secrets, passed into the container |

Both `.env` files hold secrets, so only your user may read them (`chmod 600`). Keep your own changes in
these two files, not in the Compose files, so that an upgrade can replace the Compose files.

## Step 3: Fill in canarealm.env

Open `canarealm.env` in an editor and set at least these three lines:

```bash
CANAREALM_KEYCLOAK_URL=https://sso.example.com
CANAREALM_KEYCLOAK_REALM=my-realm
CANAREALM_KEYCLOAK_READER_CLIENTSECRET=<the reader client secret from step 1>
```

This watches one realm, which is all Canarealm Free does. To watch several realms of the same Keycloak
with Canarealm Pro, add `CANAREALM_KEYCLOAK_REALMS` and a reader in the master realm; see
[realms.md](realms.md).

`CANAREALM_KEYCLOAK_URL` is the base URL of Keycloak, as the container reaches it:

- The address in front of `/realms/...` in your Keycloak URLs, for example `https://sso.example.com`. Keep
  a context path such as `/auth` if your Keycloak has one: `https://sso.example.com/auth`.
- Not a realm or issuer URL: a URL that contains `/realms/` is refused.
- Not `localhost` or `127.0.0.1`: inside the container that is the container itself.
- Use the host name Keycloak uses for itself (its `KC_HOSTNAME`). Keycloak puts that address into every
  admin token, and it answers 401 when the token was fetched through another address.
- Host names with `_` (for example a Docker service name like `my_keycloak`) are refused, because Java
  cannot use them.

All lines of the file:

| Variable | Default | What it is |
|---|---|---|
| `CANAREALM_KEYCLOAK_URL` | required | Keycloak's base URL, see above |
| `CANAREALM_KEYCLOAK_REALM` | required | The name of the watched realm |
| `CANAREALM_KEYCLOAK_READER_CLIENTID` | `canarealm-reader` | The Client ID of the reader |
| `CANAREALM_KEYCLOAK_READER_CLIENTSECRET` | required | Its client secret |
| `CANAREALM_KEYCLOAK_REALMS` | empty | More realms to watch, separated by commas. Canarealm Pro only, see [realms.md](realms.md) |
| `CANAREALM_KEYCLOAK_READER_REALM` | empty | The realm of the reader client. Empty: the watched realm. `master` for one reader of several realms |
| `CANAREALM_KEYCLOAK_CHECKINTERVAL` | `5m` | Time between two checks, for example `5m` or `30s`; at least 10 seconds |
| `CANAREALM_UI_ADMIN_USERNAME` | `admin` | The user name for the web interface |
| `CANAREALM_UI_ADMIN_PASSWORD` | empty | The bcrypt hash of its password, see step 4. Empty: a new random password at every start, written to the log once |
| `CANAREALM_PUBLICURL` | empty | The address users type to reach Canarealm, for example `https://canarealm.example.com`. Set it behind a reverse proxy. The Caddy file sets it for you |
| `CANAREALM_LICENSE_KEY` | empty | Your Canarealm Pro license key (`CRL1.…`). Empty: the free features only. See [license.md](license.md) |
| `CANAREALM_ALERTS_MAIL_ENABLED` | `false` | `true` sends e-mail alerts, see [E-mail alerts](#e-mail-alerts) |
| `CANAREALM_ALERTS_MAIL_FROM` | `canarealm@example.com` | The sender address |
| `CANAREALM_ALERTS_MAIL_TO` | `secops@example.com` | The recipients, separated by commas |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT` | `smtp.example.com`, `587` | Your SMTP server |
| `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | empty | The SMTP login, if your server needs one |
| `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE`, `..._REQUIRED` | `true` | Use and require STARTTLS |

Every other setting can be added as a new line too, for example `TZ=Europe/Berlin` for the time zone of
the log lines (the web interface and the alerts always use UTC). All settings are in
[configuration.md](configuration.md#settings). The token canary of a Pro license adds the lines of its
client, `CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET` and its expectations; see
[canary.md](canary.md#setting-up-the-canary-client-in-keycloak).

Docker reads `canarealm.env` only when it creates the container. After a later change of the file, run
`docker compose up -d --force-recreate canarealm`.

## Step 4: Set the administrator password

The web interface has one administrator account. Its password is stored as a bcrypt hash, so the
password itself is never in a file. These commands ask for the new password without showing it, make
the hash with `htpasswd` from the official Apache `httpd` image (pinned by its digest), and write it into
`canarealm.env`. With `htpasswd` installed on the server, use `htpasswd -niBC 12 admin` instead of the
`docker run ...` part:

```bash
printf 'New Canarealm admin password: '; read -rs password; echo
hash=$(printf '%s' "$password" | docker run --rm -i httpd:2.4.72-alpine@sha256:5f1037c652aeef1cba075073b478cccb3427c3926acf939f838f3eba33425b34 htpasswd -niBC 12 admin | cut -d: -f2); unset password
sed -i "s|^CANAREALM_UI_ADMIN_PASSWORD=.*|CANAREALM_UI_ADMIN_PASSWORD='{bcrypt}$hash'|" canarealm.env
grep '^CANAREALM_UI_ADMIN_PASSWORD=' canarealm.env
```

The last line must show the value in single quotes:

```
CANAREALM_UI_ADMIN_PASSWORD='{bcrypt}$2y$12$...'
```

The quotes matter, because the hash contains `$`:

- In `canarealm.env`, keep the value in single quotes as above. Without quotes, Compose replaces the
  parts after each `$` that look like a variable name with empty values, the hash breaks, and Canarealm
  refuses to start. Writing every `$` as `$$` works too.
- Inside a Compose YAML file, write `"{bcrypt}$$2y$$12$$..."`.
- `docker compose config` shows every `$` as `$$`. That is only its display; do not use it to check the
  value.
- `docker run --env-file` keeps the quotes as part of the value. Use the file only with Compose.

If you leave the password empty, Canarealm makes a new one at every start and writes it to the log once,
where everyone who can read the log sees it. Find it with:

```bash
docker compose logs canarealm | grep 'Using generated administrator password'
```

## Step 5: Start Canarealm

```bash
docker compose up -d
docker compose ps
curl -s http://127.0.0.1:8190/actuator/health; echo
docker compose logs -f canarealm
```

`docker compose ps` shows the container as `Up ... (healthy)` a few seconds after the start. From then on
the health endpoint answers `{"groups":["liveness","readiness"],"status":"UP"}`; run the `curl` line again
if it printed nothing. After a
`NOTE: Picked up JDK_JAVA_OPTIONS` line and the banner, the log shows these lines (press Ctrl+C to stop
following it; Canarealm keeps running):

```
Risk rules on: scope-mapping, default-scope-removed, protocol-mapper
The administrator 'admin' signs in with the configured bcrypt password
Canarealm 0.1.0 configured for realm 'my-realm' at https://sso.example.com (reader client 'canarealm-reader', check interval PT5M)
License keys trusted by this build: prod-2027a, prod-2027b
Canarealm Pro features are off (no license): token canary (token-canary), Telegram, Slack, Teams and PagerDuty alerts (chat-alerts), sign-in and roles (sso-and-roles), Pro risk rules (pro-rules), guided undo (guided-undo), watching all realms (all-realms)
Check 1 of realm 'my-realm': changed, first snapshot 1 (hash 3f64b95d16ec), 747 ms
```

An image built from the community source prints `Canarealm Pro features are not part of this build: no Pro
module is present, so Pro settings are ignored` in place of the two license lines.
The hash and the time are different for every realm. The first check runs 10 seconds after the start, then one every 5 minutes. Each check writes one line.
`unchanged` means the realm did not change; `failed` means Canarealm could not read the realm, and the
line says why (see [Troubleshooting](#troubleshooting)). The container stays healthy when Keycloak is
down: a Keycloak problem shows up as failed checks, not as a failed container.

What the Compose file sets up:

| Setting | Why |
|---|---|
| Port `127.0.0.1:8190` | The web interface is reachable only from the server itself until you put a TLS proxy in front. Docker's published ports bypass host firewalls such as `ufw`, so a public port would be open to everyone |
| Volume `canarealm_data` on `/data` | The H2 database file `canarealm.mv.db` |
| `read_only: true`, a 64 MB `tmpfs` on `/tmp` | Only `/data` and `/tmp` are writable |
| `cap_drop: ALL`, `no-new-privileges` | The container gets no Linux capabilities. It runs as the user `65532` of the image, never as root |
| `mem_limit` `768m` | See [Memory](#memory) |
| `restart: unless-stopped` | Starts again after a crash or a reboot |
| `container_name: canarealm` | Exactly one Canarealm: `docker compose up --scale` is refused. One Canarealm per data folder or database |
| Health check | Runs the small health probe that is built into the image (the image has no shell and no `curl`) |
| Log rotation | At most 5 log files of 10 MB |

## Step 6: Sign in

Port 8190 listens only on the server's loopback address. From your computer, open an SSH tunnel:

```bash
ssh -L 8190:127.0.0.1:8190 you@server
```

Then open http://localhost:8190 and sign in as `admin` with the password from step 4. After the first
check the dashboard says **All clear. The first snapshot is saved.** From now on, every change in the
realm shows up under **Changes**, and risky ones open a problem under **Problems**. The pages are
described in [web-ui.md](web-ui.md).

Sessions are kept in memory: every restart or `--force-recreate` of the container signs everybody out.

That is the whole installation. Set up e-mail alerts next, so that a risky change reaches you, and put a
TLS proxy in front before anyone else uses the web interface.

## E-mail alerts

Canarealm sends one e-mail when a problem opens and one when it is fixed. Set these lines in
`canarealm.env`:

```bash
CANAREALM_ALERTS_MAIL_ENABLED=true
CANAREALM_ALERTS_MAIL_FROM=canarealm@example.com
CANAREALM_ALERTS_MAIL_TO=secops@example.com,oncall@example.com
SPRING_MAIL_HOST=smtp.example.com
SPRING_MAIL_PORT=587
SPRING_MAIL_USERNAME=canarealm
SPRING_MAIL_PASSWORD='the SMTP password'
```

- Port 587 with STARTTLS is set up by the example file. For implicit TLS, set `SPRING_MAIL_PORT=465`, both
  `..._STARTTLS_...` lines to `false`, and add `SPRING_MAIL_SSL_ENABLED=true`. For a relay inside your
  network without TLS, set both `..._STARTTLS_...` lines to `false`.
- Single quotes keep a password with `$` or spaces intact, as in step 4.

Run `docker compose up -d --force-recreate canarealm`, so that the container gets the new settings. The log then
shows `Mail alerts are on: the outbox is sent every PT30S to 2 recipient(s)`, and each sent e-mail logs a
line such as `Notification 1 (opened of problem 1) was sent by mail`. A failed attempt logs a `WARN` line
and is retried, with longer waits, up to 10 times. What the e-mails contain is in [alerts.md](alerts.md).

### Test the alerts safely

There is no "send a test e-mail" button. This test makes a real alert with a client that nobody uses, so
it changes nothing for your applications. Each step shows up at the next check, at most 5 minutes later.

1. In the admin console of the watched realm, *Clients > Create client*, Client ID
   `canarealm-alert-test`; on the next page turn **Standard flow** and **Direct access grants** off.
   Save.
2. In that client, *Client scopes* tab, open `canarealm-alert-test-dedicated`, *Configure a new mapper*
   (or *Add mapper > By configuration*), choose **Hardcoded claim**. Name `alert-test`, Token Claim Name
   `canarealm_alert_test`, Claim value `before`. Save. Wait for the next check: it logs
   `changed, new snapshot ...`, and no alert is sent.
3. Change the Claim value of `alert-test` to `after` and save. The next check opens a WARNING problem,
   and within a minute an e-mail arrives:
   `[Canarealm] WARNING realm my-realm: Protocol mapper 'alert-test' of client 'canarealm-alert-test' was changed`.
4. Change the Claim value back to `before`. The next check fixes the problem, and a second e-mail
   arrives: `[Canarealm] FIXED realm my-realm: Protocol mapper 'alert-test' of client 'canarealm-alert-test' was changed`.
5. Delete the client `canarealm-alert-test`. The next check records the change and sends nothing.

The dashboard shows the WARNING between steps 3 and 4, and the problem page says what changed, who
changed it and how to fix it.

## TLS and a reverse proxy

Put a reverse proxy with TLS in front of Canarealm before other people use it. Canarealm must then read
the proxy's forwarded headers (`SERVER_FORWARDHEADERSSTRATEGY=native`), so that it builds `https`
addresses, marks its session cookie `Secure`, and sees the browser's address for the lockout after
wrong passwords.

### Caddy, from the Compose files

The Caddy file adds a Caddy container on ports 80 and 443 that gets a certificate from Let's Encrypt by
itself. The domain must point to this server, and ports 80 and 443 must be reachable from the internet.
Set two lines in `.env`:

```bash
COMPOSE_FILE=docker-compose.yml:docker-compose.caddy.yml
CANAREALM_DOMAIN=canarealm.example.com
```

Then run `docker compose up -d` and open https://canarealm.example.com. The Caddy file also sets
`SERVER_FORWARDHEADERSSTRATEGY=native` and `CANAREALM_PUBLICURL=https://canarealm.example.com` for
Canarealm, and it removes the published port 8190: only Caddy reaches Canarealm, so nobody on the server
can send it forwarded headers of their own. Check the health at
`https://canarealm.example.com/actuator/health` then. Caddy keeps its certificates in the volume `canarealm_caddy-data`. Other ports for Caddy:
`CANAREALM_HTTP_PORT` and `CANAREALM_HTTPS_PORT` in `.env`.

### Your own proxy

With a proxy of your own, for example nginx on the same server, set the `CANAREALM_PUBLICURL` line and
add a `SERVER_FORWARDHEADERSSTRATEGY` line in `canarealm.env`, then run
`docker compose up -d --force-recreate canarealm`:

```bash
CANAREALM_PUBLICURL=https://canarealm.example.com
SERVER_FORWARDHEADERSSTRATEGY=native
```

The proxy must send `X-Forwarded-For` and `X-Forwarded-Proto`. For nginx:

```nginx
server {
    listen 443 ssl;
    server_name canarealm.example.com;
    ssl_certificate /etc/letsencrypt/live/canarealm.example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/canarealm.example.com/privkey.pem;

    location / {
        proxy_pass http://127.0.0.1:8190;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-Host $host;
        proxy_set_header X-Forwarded-Port $server_port;
    }
}
```

Keep `CANAREALM_BIND=127.0.0.1` when the proxy runs on the same server. When it runs on another host, set
`CANAREALM_BIND` in `.env` to this server's internal address. Then add the proxy's address, as a regular
expression in single quotes, to `canarealm.env`:

```bash
SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES='10\.0\.4\.17'
```

Do not set `SERVER_ADDRESS` in `canarealm.env`: inside the container Canarealm must listen on all
addresses, and `CANAREALM_BIND` already limits the port on the server. Docker's published ports bypass
`ufw`, so allow port 8190 only from the proxy in your network's firewall or security group (or in Docker's
`DOCKER-USER` iptables chain). Why this matters for the lockout is in
[web-ui.md](web-ui.md#behind-a-reverse-proxy).

## PostgreSQL instead of H2

H2 is enough for one realm. Use PostgreSQL if you already back up and watch PostgreSQL databases. A new
database starts a new history: the H2 data is not moved over.

**With the PostgreSQL file.** It adds a PostgreSQL 17 container `canarealm-db` with its data in the
volume `canarealm_postgres`. Set a database password and the file list in `.env`, then start:

```bash
sed -i "s|^CANAREALM_DB_PASSWORD=.*|CANAREALM_DB_PASSWORD=$(openssl rand -hex 24)|" .env
sed -i 's|^COMPOSE_FILE=.*|COMPOSE_FILE=docker-compose.yml:docker-compose.postgres.yml|' .env
docker compose up -d
```

With Caddy as well: `COMPOSE_FILE=docker-compose.yml:docker-compose.postgres.yml:docker-compose.caddy.yml`.

**With your own PostgreSQL.** Add three lines to `canarealm.env`, leave `COMPOSE_FILE` as it is, and run
`docker compose up -d --force-recreate canarealm`:

```bash
SPRING_DATASOURCE_URL=jdbc:postgresql://db.example.com:5432/canarealm
SPRING_DATASOURCE_USERNAME=canarealm
SPRING_DATASOURCE_PASSWORD='the database password'
```

The database must exist, and the user must be allowed to create tables in it. Never put the password
into the URL: the URL is written to the log at startup. Canarealm creates its tables on the first start.
Use one database per Canarealm.

## Memory

The container is limited to 768 MB (`CANAREALM_MEMORY` in `.env`). The image gives Java half of the
container's memory for its heap, and Java needs about 210 MB more for itself. Measured with a realm of
about 60,000 characters: about 190 MB at rest, 250 to 330 MB while it checks and sends alerts, and up to
530 MB while several people load many pages at the same time. A limit below 512 MB is not recommended.

The Java settings of the image are `JDK_JAVA_OPTIONS=-XX:MaxRAMPercentage=50 -XX:+ExitOnOutOfMemoryError`.
A `JDK_JAVA_OPTIONS` line in `canarealm.env` replaces them; keep `-XX:+ExitOnOutOfMemoryError`, so that
Java ends and Docker restarts it instead of running on in a broken state. The container's log then
starts with `NOTE: Picked up JDK_JAVA_OPTIONS: ...`, which is normal. Do not put `-Xms` or `-Xmx` into
`JDK_JAVA_OPTIONS`: the health check runs a small second Java with the same variable and its own
`-Xmx16m`, and a larger `-Xms` stops it. Change `-XX:MaxRAMPercentage` instead.

## Backup and restore

Back up the data before every upgrade. A backup holds the history of the realm settings (with secrets
masked), the problems, the alerts, and the user ids and IP addresses of the Keycloak admins who made
changes. Keep it as safe as the server.

**H2.** Stop Canarealm first, because H2 keeps the file open while it runs:

```bash
docker compose stop canarealm
docker run --rm -v canarealm_data:/data:ro -v "$PWD":/backup alpine:3 tar -C /data -czf "/backup/canarealm-data-$(date +%F).tgz" .
chmod 600 canarealm-data-*.tgz
docker compose start canarealm
```

To restore, stop Canarealm, replace the content of the volume, and start it again. Set `backup` to the
file you restore:

```bash
backup=canarealm-data-2026-12-22.tgz
docker compose stop canarealm
docker run --rm -v canarealm_data:/data -v "$PWD":/backup -e backup="$backup" alpine:3 \
  sh -c 'rm -rf /data/* && tar -C /data -xzf "/backup/$backup" && chown -R 65532:65532 /data'
docker compose start canarealm
```

On a new server, run `docker compose up -d` once before the restore, so that Compose creates the volume,
then stop Canarealm and restore.

**PostgreSQL with the PostgreSQL file.** A dump works while Canarealm runs:

```bash
docker compose exec -T postgres pg_dump -U canarealm -Fc canarealm > "canarealm-$(date +%F).dump"
```

Keep the dump private too (`chmod 600 canarealm-*.dump`). To restore: `docker compose stop canarealm`, then
`docker compose exec -T postgres pg_restore -U canarealm -d canarealm --clean --if-exists < canarealm-2026-12-22.dump`,
then `docker compose start canarealm`. For your own PostgreSQL, use your usual database backup.

## Upgrades

1. Read the release notes of the new version.
2. Back up the data (see above).
3. Check the signature of the new image (see [security.md](security.md#checking-a-release)).
4. Download the Compose files of the new version over the old ones, as in step 2, but without `.env` and
   `canarealm.env`: those are yours. For a version other than the latest, use
   `base=https://github.com/iamtechavi/canarealm-community/releases/download/v<version>`. Download
   `compose.env.example` and `canarealm.env.example` as well and compare your two files with them for new
   lines.
5. Set the new version in `.env`, best with the digest from the release notes, so that the image cannot
   change under the same name:
   `CANAREALM_IMAGE=ghcr.io/iamtechavi/canarealm:<version>@sha256:<digest>`.
6. `docker compose pull && docker compose up -d`, then `docker compose logs -f canarealm`. Canarealm
   updates its database tables by itself at startup.

Going back to an older version is not supported. To go back, restore the backup you made before the
upgrade and set the older image again.

## Troubleshooting

Start with `docker compose ps` and `docker compose logs canarealm`. Each check writes one line; a failed
check says why.

| What you see | What it means and what to do |
|---|---|
| `APPLICATION FAILED TO START`, then `Property: canarealm.keycloak.realm` (or `url`, `reader.client-secret`) and `Reason: must not be blank` | A required line in `canarealm.env` is empty. Fill it in and run `docker compose up -d --force-recreate canarealm` |
| `APPLICATION FAILED TO START`, then `Invalid Canarealm Pro configuration (canarealm.keycloak.canary): canarealm.keycloak.canary.client-secret must be set when the token canary is on` | A Pro license turns the token canary on, and the canary needs its own client. Create it as in [canary.md](canary.md#setting-up-the-canary-client-in-keycloak) and add `CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET`, or add `CANAREALM_CANARY_ENABLED=false` to keep the other Pro features without the canary. Then run `docker compose up -d --force-recreate canarealm` |
| `Invalid web interface configuration (canarealm.ui): canarealm.ui.admin.password starts with {bcrypt}, but what follows is not a bcrypt hash` | The `$` signs of the hash were lost: put the value in single quotes in `canarealm.env` (step 4) |
| `Invalid web interface configuration (canarealm.ui): canarealm.ui.admin.password must start with {bcrypt} (recommended) or {noop}` | The `{bcrypt}` in front of the hash is missing, or the quotes became part of the value (`docker run --env-file`) |
| `Invalid Keycloak configuration (canarealm.keycloak): url must contain a valid host name (letters, digits, '-' and '.'; no '_')` | Use a host name without `_` |
| `failed, Keycloak is not reachable at http://localhost:8080 (ConnectException)` | Inside the container, `localhost` is the container. Use Keycloak's real address. For a Keycloak on the same server, see the next row |
| `failed, Keycloak is not reachable at ... (UnresolvedAddressException)` or `(ConnectException)` | The container cannot resolve or reach that host: DNS, a firewall, or a proxy in between. For a Keycloak on the same server, see [Keycloak on the same server](#keycloak-on-the-same-server) |
| `... was answered with a redirect (HTTP 302), which Canarealm does not follow` | The URL is not the base URL: `http` instead of `https`, or a missing or extra `/auth` |
| `the token endpoint answered HTTP 404: is the realm name correct and is ... the Keycloak base URL?` | A wrong realm name, or a missing `/auth` |
| `the token endpoint rejected reader client 'canarealm-reader' (HTTP 401, error 'unauthorized_client')` | A wrong client secret or Client ID, or **Service accounts roles** is off for the client |
| `GET / was rejected with HTTP 401 even with a new token. Check that the reader client has the client scope kc-admin-api ...` | `kc-admin-api` is missing or Optional (step 1, admin console step 4). Or Keycloak puts another address into its tokens than the one in `CANAREALM_KEYCLOAK_URL`: run the reader check of step 1 with the same URL and look at `aud` |
| `cannot read the realm settings: GET / was denied (HTTP 403). The reader client needs the realm-management role view-realm` (or another section and role) | The role is missing, or **Full scope allowed** is off without the four roles in the dedicated scope (admin console step 5) |
| `GET / returned only 5 fields instead of the full realm settings: the reader client needs the realm-management role view-realm` | Give the reader `view-realm`, in both places |
| `PKIX path building failed` | Keycloak's certificate comes from your own CA, which Java does not know. See [Your own CA](#your-own-ca) |
| Changes say `Who: unknown, admin events are off in this realm` | Turn on admin events in the realm: *Realm settings > Events > Admin events settings* |
| `Database may be already in use` | Another Canarealm uses the same data. Run only one |
| An error about `/data/canarealm.mv.db` with "access denied", after you replaced the volume with a host folder | The folder must be writable for the user `65532`: `sudo chown -R 65532:65532 <folder>` |
| The container restarts, and `docker inspect canarealm --format '{{.State.OOMKilled}}'` says `true`, or the log says `Terminating due to java.lang.OutOfMemoryError` | Raise `CANAREALM_MEMORY` in `.env` (see [Memory](#memory)) |
| `unhealthy` while the log looks fine | With PostgreSQL, the health check reports DOWN while the database cannot be reached. Check the database. Docker does not restart an unhealthy container by itself |
| The sign-in page says "Too many failed sign-ins" | Wait: the lockout lasts 1 minute at first and at most 15 minutes. `docker compose restart canarealm` clears it |
| You forgot the password | Make a new hash (step 4) and run `docker compose up -d --force-recreate canarealm` |

### Your own CA

Canarealm trusts the public certificate authorities of its Java runtime. For a Keycloak or mail server
with a certificate from your own CA, make a PKCS12 trust store that holds the public CAs and your CA,
make it readable for the user `65532`, and mount it read-only into the container with a
`docker-compose.local.yml` (see [Settings that are not in the files](#settings-that-are-not-in-the-files)):

```yaml
services:
  canarealm:
    volumes:
      - ./truststore.p12:/config/truststore.p12:ro
```

Then add `-Djavax.net.ssl.trustStore=/config/truststore.p12 -Djavax.net.ssl.trustStorePassword=<its password>`
to `JDK_JAVA_OPTIONS` in `canarealm.env`, after the two default flags. Java prints `JDK_JAVA_OPTIONS`, with
the trust store password, in the first line of the log, so use a password that protects nothing else.
These are Java's standard trust settings; they are not covered by Canarealm's tests yet.

### Settings that are not in the files

Do not edit `docker-compose.yml`. Put extra Compose settings into a file of your own, for example
`docker-compose.local.yml`, and add it to `COMPOSE_FILE` in `.env`
(`COMPOSE_FILE=docker-compose.yml:docker-compose.local.yml`). Compose reads `docker-compose.override.yml`
by itself only when `COMPOSE_FILE` is not set, so name the file in `COMPOSE_FILE`.

### Keycloak on the same server

Inside the container, `localhost` is the container itself, so Canarealm cannot use an address such as
`http://localhost:8080` for a Keycloak on the same server. Pick the case that fits:

- **Keycloak runs in Docker on this server.** Put Canarealm into Keycloak's Docker network and use the
  Keycloak container's name in `CANAREALM_KEYCLOAK_URL`, for example `http://keycloak:8080` (the name
  must not contain `_`). Keycloak must use the same name for itself (`KC_HOSTNAME`), or the checks fail
  with 401. `docker inspect <Keycloak container>` shows the network under `Networks`:

  ```yaml
  services:
    canarealm:
      networks:
        - default
        - keycloak
  networks:
    keycloak:
      external: true
      name: keycloak_default
  ```

- **Keycloak, or its TLS proxy, listens on an address of the server other than `127.0.0.1`.** Map its
  public name to the server:

  ```yaml
  services:
    canarealm:
      extra_hosts:
        - "sso.example.com:host-gateway"
  ```

  `host-gateway` is the server's address on Docker's bridge network. A Keycloak that listens only on
  `127.0.0.1`, or a port published only on `127.0.0.1`, cannot be reached this way. A host firewall such
  as `ufw` must allow traffic from Docker's networks (usually `172.16.0.0/12`) to that port.
- **Docker Desktop**, for a test on a laptop: use `http://host.docker.internal:<port>`. Docker Desktop
  forwards it to the computer, also to ports that listen only on `127.0.0.1`.

## Uninstall

- `docker compose down` removes the containers and keeps the data.
- `docker compose down -v` also deletes the volumes, and with them all data.
- In Keycloak, delete the client `canarealm-reader`, and `canarealm-canary` if you created it for the
  token canary.

## The settings of .env

| Variable | Default | What it is |
|---|---|---|
| `COMPOSE_FILE` | `docker-compose.yml` | The Compose files to combine, separated by `:` |
| `CANAREALM_IMAGE` | the image of the release, for example `ghcr.io/iamtechavi/canarealm:0.1.0` | The image, best pinned with its digest: `...:<version>@sha256:<digest>` |
| `CANAREALM_BIND` | `127.0.0.1` | The server address that port 8190 is published on |
| `CANAREALM_HOST_PORT` | `8190` | The port on the server |
| `CANAREALM_MEMORY` | `768m` | The memory limit of the container |
| `CANAREALM_DB_PASSWORD` | empty | The database password, only for the PostgreSQL file |
| `CANAREALM_DOMAIN` | empty | The domain, only for the Caddy file |
| `CANAREALM_HTTP_PORT`, `CANAREALM_HTTPS_PORT` | `80`, `443` | Caddy's ports, only for the Caddy file. Not in the example; add them when needed |
