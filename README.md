# Canarealm

Canarealm watches a Keycloak realm. Every few minutes it saves the realm settings, compares them with the
last copy, and runs a "token canary": a test login whose token claims are checked. It rates each change by
risk, sends alerts, and shows everything in a small web interface. With a Canarealm Pro license and a
separate writer account it can also undo a change from the web interface, after a checked preview and a
confirmation.

Canarealm ships as a Docker image, `ghcr.io/iamtechavi/canarealm`, for `linux/amd64` and `linux/arm64`, tagged
with its version. It is configured when it runs, with environment variables or a mounted YAML file.

## Editions

- **Community source** ([iamtechavi/canarealm-community](https://github.com/iamtechavi/canarealm-community)):
  the free features under the Apache License 2.0: snapshots, changes with who made them, the three free
  risk rules, problems, e-mail alerts, the web interface and Prometheus metrics, for one realm. You can build, test and run it
  yourself; see [Build the community edition](#build-the-community-edition).
- **Official image** `ghcr.io/iamtechavi/canarealm`: the same free features plus the closed Pro module
  (the token canary, Telegram, Slack, Microsoft Teams and PagerDuty alerts, Keycloak sign-in to the web
  interface, nine more risk rules, Undo, and watching every realm of one Keycloak server instead of a single realm; see
  [docs/realms.md](docs/realms.md)). The Pro features stay off without a Canarealm Pro license key, and using only the free features
  of the unmodified image is allowed. The image is built, scanned and signed by the maintainer's release
  workflow; [docs/security.md](docs/security.md#checking-a-release) shows how to check it.

Report bugs and ask questions in the
[issues of the community repository](https://github.com/iamtechavi/canarealm-community/issues). Report a
security problem privately, as described in [SECURITY.md](SECURITY.md). How to contribute is in
[CONTRIBUTING.md](CONTRIBUTING.md).

## Install

The short way, with Docker Compose on a Linux server with Docker Engine 25 or newer. The full guide, with
every step explained, is [docs/install.md](docs/install.md); for Kubernetes see
[docs/kubernetes.md](docs/kubernetes.md).

> **Before the first release.** The image and the release downloads of step 2 exist from the first release
> on. Until then, on a machine with JDK 25 and Docker, clone this repository and build the image with
> `./gradlew -Pversion=0.1.0 :canarealm-app:jibDockerBuild` (the configuration cache report that Gradle
> prints for it is expected). From the community source this gives `canarealm-community:0.1.0` with the
> free features only. It is built for the CPU type of that machine; for a server with another one, add
> `-Djib.from.platforms=linux/amd64` (or `linux/arm64`). Copy the image to the server with
> `docker save canarealm-community:0.1.0 | ssh you@server docker load`. In step 2, copy
> `deploy/compose/docker-compose.yml` from the clone, `deploy/compose/.env.example` as `.env` and
> `deploy/compose/canarealm.env.example` as `canarealm.env`, instead of downloading them, and set
> `CANAREALM_IMAGE=canarealm-community:0.1.0` in `.env`.

1. Create the client `canarealm-reader` with four read-only `realm-management` roles in the realm you
   want to watch, and turn on admin events there, so that every change shows who made it. The guide has
   [the admin console steps and a copy-paste block](docs/install.md#step-1-create-the-reader-client-in-keycloak)
   that does all of it and prints the client secret. The Pro token canary uses a second client, which
   you create only when you use it ([docs/canary.md](docs/canary.md#setting-up-the-canary-client-in-keycloak)).
2. Get the Compose files of the latest release:

   ```bash
   sudo mkdir -p /opt/canarealm && sudo chown "$(id -u):$(id -g)" /opt/canarealm && cd /opt/canarealm
   base=https://github.com/iamtechavi/canarealm-community/releases/latest/download
   curl -fsSLO "$base/docker-compose.yml"
   curl -fsSL -o .env "$base/compose.env.example"
   curl -fsSL -o canarealm.env "$base/canarealm.env.example"
   chmod 600 .env canarealm.env
   ```

3. In `canarealm.env`, set `CANAREALM_KEYCLOAK_URL`, `CANAREALM_KEYCLOAK_REALM` and
   `CANAREALM_KEYCLOAK_READER_CLIENTSECRET`. Set the administrator password as a bcrypt hash:

   ```bash
   printf 'New Canarealm admin password: '; read -rs password; echo
   hash=$(printf '%s' "$password" | docker run --rm -i httpd:2.4.72-alpine@sha256:5f1037c652aeef1cba075073b478cccb3427c3926acf939f838f3eba33425b34 htpasswd -niBC 12 admin | cut -d: -f2); unset password
   sed -i "s|^CANAREALM_UI_ADMIN_PASSWORD=.*|CANAREALM_UI_ADMIN_PASSWORD='{bcrypt}$hash'|" canarealm.env
   ```

4. Start it and watch the log until the first check, about 10 seconds after the start:

   ```bash
   docker compose up -d
   docker compose logs -f canarealm     # Check 1 of realm 'my-realm': changed, first snapshot 1 ...
   ```

5. The web interface listens on `127.0.0.1:8190` of the server. Open a tunnel with
   `ssh -L 8190:127.0.0.1:8190 you@server`, open http://localhost:8190 and sign in as `admin`. The
   dashboard says "All clear. The first snapshot is saved."

Then set up [e-mail alerts](docs/install.md#e-mail-alerts) and a
[TLS proxy](docs/install.md#tls-and-a-reverse-proxy). How to check the image signature is in
[docs/security.md](docs/security.md#checking-a-release).

## Repository layout

```
.
├── .github/               the CI workflow
├── build-logic/           Gradle convention plugins and the hygiene checks
├── canarealm-core/        open-source core, plain Java and Jackson 3, no Spring (Apache-2.0)
├── canarealm-app/         Spring Boot 4.2.1 application (Apache-2.0)
├── deploy/compose/        Docker Compose files for an installation, with PostgreSQL and Caddy variants
├── deploy/helm/canarealm/ Helm chart
├── docker/keycloak/       Keycloak lab: compose file, realms "shop", "partners" and "staff", scripts, lab settings
├── docs/                  installation, configuration, security, architecture, web interface, development
├── gradle/                version catalog (libs.versions.toml), dependency checksums and the Gradle wrapper
├── gradle.properties      javaVersion, group, version, the Keycloak test image and Gradle switches
├── settings.gradle.kts    module list and repositories
├── CONTRIBUTING.md        how to contribute
├── LICENSE.md             which license covers which part
├── NOTICE                 copyright notice for the Apache-2.0 parts
└── SECURITY.md            how to report a vulnerability
```

Other `canarealm-*` folders, when present, are extension modules (see
[docs/development.md](docs/development.md#extension-modules)). The community source has none, and it has
one more file at the top: `LICENSE`, the Apache License 2.0 text (the same as `canarealm-core/LICENSE`).

## Build from source and run the lab

This part is for working on Canarealm itself.

### Build the community edition

A clone of the community repository builds the free edition: no Pro module is part of it, and the startup
log says so ("Canarealm Pro features are not part of this build"). With the prerequisites below:

```bash
./gradlew check                                  # unit and integration tests, hygiene checks (needs Docker)
./gradlew :canarealm-app:bootJar                 # canarealm-app/build/libs/canarealm-app-<version>.jar
./gradlew :canarealm-app:jibDockerBuild          # the image canarealm-community:<version> in the local Docker
```

Run the image with the Compose files of [docs/install.md](docs/install.md) and
`CANAREALM_IMAGE=canarealm-community:<version>` in `.env`.

### Prerequisites

- JDK 25. Gradle does not download a JDK for you. The Gradle wrapper (9.9.4) is in the repository.
- Docker with Compose v2, for the lab and for the integration tests (Testcontainers). Keycloak needs about
  1.5 GB of free Docker memory.
- For the lab scripts: bash 3.2 or newer, `curl`, `jq` and `base64`. The snapshot how-to below also uses
  `unzip`.

Run every command from the repository root.

### 1. Build

```bash
./gradlew clean build
```

This runs all unit and integration tests and builds the jars. The integration tests start their own
Keycloak 26.8.3 and PostgreSQL 17.12 with Testcontainers, so Docker must be running. They fail, rather
than skip, without Docker. Stop the lab first (`down -v`, see below): the lab and a test Keycloak at the
same time need more memory than a small Docker setup has. The application jar is
`canarealm-app/build/libs/canarealm-app-0.1.0-SNAPSHOT.jar`.

### 2. Run against the lab

```bash
SPRING_PROFILES_ACTIVE=local ./gradlew :canarealm-app:bootRun
```

The `local` profile points the application at the lab (`http://localhost:8180`, realm `shop`). It loads
the lab file `docker/keycloak/canarealm/application-local.yml`, which `bootRun` adds by itself. The web
interface is at http://localhost:8190 (user `admin`, lab password `canarealm-admin-lab-password`, see
step 7). Check the health from a second terminal, and stop the application with Ctrl+C:

```bash
curl -s http://localhost:8190/actuator/health      # {"groups":["liveness","readiness"],"status":"UP"}
```

Ten seconds after startup, and then every check interval, the application reads the realm through the
admin API, saves a snapshot only if something really changed, and writes one log line per check:

```
Check 1 of realm 'shop': changed, first snapshot 1 (hash 2f32a6bb0a16), 1493 ms
Check 2 of realm 'shop': unchanged, snapshot 1 (hash 2f32a6bb0a16), 782 ms
```

The data goes to an H2 file in `./data` (with `bootRun` that is `canarealm-app/data/`, which git
ignores). Use `CANAREALM_DATA_DIR=/some/folder` to put it elsewhere and
`CANAREALM_KEYCLOAK_CHECKINTERVAL=15s` to check more often. The application also starts and stays healthy
while the lab is down; the checks then fail and are recorded as `failed`.

### 3. The Keycloak lab

```bash
docker compose -f docker/keycloak/docker-compose.yml up -d     # start the lab
docker/keycloak/scripts/wait-for-keycloak.sh                   # wait until Keycloak is ready
docker/keycloak/scripts/show-tokens.sh                         # every token has realm_access
docker/keycloak/scripts/break-tokens.sh                        # cause the incident on purpose
docker/keycloak/scripts/show-tokens.sh                         # no token has realm_access now
docker/keycloak/scripts/fix-tokens.sh --delete-role            # fix it again
docker/keycloak/scripts/verify-incident.sh                     # full self-test: baseline, break, fix
docker/keycloak/scripts/check-reader.sh                        # check the read-only admin account
docker compose -f docker/keycloak/docker-compose.yml down -v   # stop the lab and delete its data
```

Use `down` without `-v` to stop the lab and keep its data. Every script accepts `--help`. The lab, its
users and its secrets are described in [docker/keycloak/README.md](docker/keycloak/README.md). The
incident itself is explained in [docs/incident.md](docs/incident.md).

### 4. See the snapshots

Watch Canarealm store a snapshot for the incident and one for the fix. The hashes below are those of a
freshly imported lab realm. Do not run the integration tests while the lab is up.

```bash
./gradlew :canarealm-app:bootJar                               # build the jar, no tests
docker compose -f docker/keycloak/docker-compose.yml down -v   # start from a fresh lab
docker compose -f docker/keycloak/docker-compose.yml up -d
docker/keycloak/scripts/wait-for-keycloak.sh
SPRING_PROFILES_ACTIVE=local SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/ \
  CANAREALM_KEYCLOAK_CHECKINTERVAL=15s CANAREALM_DATA_DIR=build/lab-data \
  java -jar canarealm-app/build/libs/canarealm-app-0.1.0-SNAPSHOT.jar
```

After two checks, break and fix the tokens from a second terminal, and wait one check after each script:

```bash
docker/keycloak/scripts/break-tokens.sh               # next check: changed, new snapshot 2, change 1
docker/keycloak/scripts/fix-tokens.sh --delete-role   # next check: changed, new snapshot 3, change 2
```

The log shows the pristine hash `2f32a6bb0a16` for snapshots 1 and 3 and `5edb3c506fa5` for snapshot 2.
Checks in between say `unchanged` and store nothing. Then stop the application with Ctrl+C (H2 locks the
file while it runs) and look into the database:

```bash
unzip -o -j canarealm-app/build/libs/canarealm-app-0.1.0-SNAPSHOT.jar 'BOOT-INF/lib/h2-*.jar' -d build/h2
H2_URL="jdbc:h2:file:$PWD/build/lab-data/canarealm;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE"
h2() { java -cp 'build/h2/*' org.h2.tools.Shell -url "$H2_URL" -user sa -password "" -sql "$1"; }
h2 "SELECT id, outcome, snapshot_id FROM check_run ORDER BY id"
h2 "SELECT id, LEFT(hash, 12) AS hash, LENGTH(content) AS chars FROM snapshot ORDER BY id"
h2 "SELECT id, previous_snapshot_id, new_snapshot_id FROM change ORDER BY id"
h2 "SELECT content FROM snapshot WHERE id = 2" | sed -n 2p | jq '.clientScopes.roles.scopeMappings'
```

The last command prints the incident: `"realm": ["SALES_MANAGER"]` in the scope mapping of the `roles`
client scope. Delete `build/lab-data` to start again from snapshot 1, and stop the lab with `down -v`
when you are done. What a snapshot contains is explained in [docs/snapshots.md](docs/snapshots.md).

### 5. See the alerts

With the `local` profile, Canarealm sends its alerts to the lab's Mailpit (SMTP `localhost:1025`, web UI
http://localhost:8025). Start from a fresh lab as in step 4, empty Mailpit and the data folder, and run the
jar with a short check interval:

```bash
curl -s -X DELETE http://localhost:8025/api/v1/messages
rm -rf build/lab-data
SPRING_PROFILES_ACTIVE=local SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/ \
  CANAREALM_KEYCLOAK_CHECKINTERVAL=15s CANAREALM_DATA_DIR=build/lab-data \
  java -jar canarealm-app/build/libs/canarealm-app-0.1.0-SNAPSHOT.jar
```

After two checks, break the tokens from a second terminal. The next check logs `problems opened 1`, and
within 30 seconds Mailpit has one e-mail:

```bash
docker/keycloak/scripts/break-tokens.sh
curl -s http://localhost:8025/api/v1/messages | jq -r '.messages[].Subject'
# [Canarealm] DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'
curl -s http://localhost:8025/api/v1/message/latest | jq -r .Text
```

The body says what changed, who did it (from the admin events), why it matters and how to fix it. Then fix
the tokens; the next check logs `resolved 1`, and a second e-mail follows:

```bash
docker/keycloak/scripts/fix-tokens.sh --delete-role
curl -s http://localhost:8025/api/v1/messages | jq -r '.messages[].Subject'
# [Canarealm] FIXED realm shop: Role SALES_MANAGER was added to client scope 'roles'
# [Canarealm] DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'
```

Checks that find nothing new send nothing. A change that is meant to stay can be accepted on its problem
page in the web interface (step 7), or by listing its problem id (in every alert's footer) in
`canarealm.problems.accepted`. After stopping the application, the
change items, problems and e-mails are in the H2 file (queries in
[docs/configuration.md](docs/configuration.md#looking-into-the-h2-file)). How changes are compared and what
the rules check is in [docs/changes-and-rules.md](docs/changes-and-rules.md); the e-mails, their delivery
and an SMTP outage test are in [docs/alerts.md](docs/alerts.md).

### 6. Pro features

The token canary, Telegram, Slack, Microsoft Teams and PagerDuty alerts, Keycloak sign-in to the web
interface, nine more risk rules and Undo are Canarealm Pro features. They are part of the official image only, and need a Canarealm Pro
license there. A build from the community source has no Pro module; its startup log says:

```
Canarealm Pro features are not part of this build: no Pro module is present, so Pro settings are ignored
```

The official image without a license lists them as off:

```
Canarealm Pro features are off (no license): token canary (token-canary), Telegram, Slack, Teams and PagerDuty alerts (chat-alerts), sign-in and roles (sso-and-roles), Pro risk rules (pro-rules), guided undo (guided-undo), watching all realms (all-realms)
```

The Pro risk rules report wildcard redirect URIs, direct access grants and the implicit flow, clients
made public, brute-force detection turned off, token and session lifetimes above their limits, admin
roles given through roles, default roles, identity provider mappers or dedicated scopes, a weaker password
policy or OTP, Require SSL set to none, and identity providers added or changed (see
[docs/changes-and-rules.md](docs/changes-and-rules.md#the-pro-rules)). In the lab,
`docker/keycloak/scripts/risky-change.sh <rule>` makes each of these changes and `--undo` takes it back
(see [docker/keycloak/README.md](docker/keycloak/README.md#the-pro-risk-rules-in-the-lab)).

The `local` profile already sets the canary expectations of the lab client `canarealm-canary` (realm role
`canarealm-canary-role`, client role `shop-api`/`orders:read`, audience `shop-api`, lifetime at most 10
minutes). With a license, the canary fails at the next check or canary run after `break-tokens.sh`
(within 5 minutes with the default intervals; set `CANAREALM_KEYCLOAK_CHECKINTERVAL` and
`CANAREALM_CANARY_INTERVAL` lower to see it within seconds) with "realm_access is missing from the token"
and names the change as the likely cause; the fix closes the problem again with a "fixed" message. How
to set up the canary client and how the canary works is in [docs/canary.md](docs/canary.md), how to set
up a Telegram bot or a Slack webhook in [docs/alerts.md](docs/alerts.md#telegram-and-slack), a Teams
workflow in [docs/alerts.md](docs/alerts.md#microsoft-teams), PagerDuty in
[docs/alerts.md](docs/alerts.md#pagerduty), and a
walk-through with the lab, Mailpit and local Telegram and Slack recorders in
[docker/keycloak/README.md](docker/keycloak/README.md#the-token-canary-in-the-lab).

Undo puts back what a change did, after a preview and a confirmation, through a separate writer client;
Canarealm's reader stays read-only. In the lab, `docker/keycloak/scripts/setup-writer.sh` creates the writer
in the master realm, and the `local` profile already names it. Then `break-tokens.sh`, **Undo…** on the
problem page, type `SALES_MANAGER` to confirm, and the next check shows the lab import's hash
`2f32a6bb0a16` again (see [docs/undo.md](docs/undo.md) and
[docker/keycloak/README.md](docker/keycloak/README.md#undo-in-the-lab)).

### 7. The web interface

Run the jar as in step 5 and open http://localhost:8190. Sign in as `admin` with the lab password
`canarealm-admin-lab-password` (set by the lab file of the `local` profile; never use it elsewhere). The dashboard is
green after the first check. Run `break-tokens.sh`: after the next check the dashboard shows the open
DANGER problem, **Changes** shows the change with who made it and the two snapshots side by side
(`"realm": []` became `"realm": [ "SALES_MANAGER" ]` in client scope `roles`), and the problem page says
why it matters and how to fix it. `fix-tokens.sh --delete-role` closes the problem, and the dashboard is
green again. A problem whose change is intended can be accepted on its page.

The same works from a terminal with `curl`, a cookie jar and the CSRF token of the sign-in page:

```bash
jar=$(mktemp)
csrf=$(curl -s -c "$jar" -b "$jar" http://localhost:8190/login | sed -n 's/.*name="_csrf" value="\([^"]*\)".*/\1/p')
curl -s -c "$jar" -b "$jar" -o /dev/null -w '%{http_code} %{redirect_url}\n' \
  --data-urlencode username=admin --data-urlencode password=canarealm-admin-lab-password \
  --data-urlencode "_csrf=$csrf" http://localhost:8190/login        # 302 http://localhost:8190/
curl -s -b "$jar" http://localhost:8190/ | grep -o 'All clear[^<]*'
```

Without a configured password Canarealm makes one at every start and logs it once. With a Canarealm Pro
license, administrators can also sign in with their Keycloak account; the lab's realm `staff` has the
users for that. Everything about the pages, signing in, the lockout after wrong passwords and the
security headers is in [docs/web-ui.md](docs/web-ui.md).

## Configuration

Canarealm reads its settings only at runtime. Nothing is replaced at build time, so one jar or image
works for every installation.

- `application.yml` holds the base settings (port 8190, virtual threads). It imports one file per topic:
  `actuator.yml` (`health` and `info`, and `prometheus` only when metrics are on), `alerts.yml` (e-mail
  alerts and the chat channels,
  all off by default, and the SMTP timeouts), `keycloak.yml` (the watched Keycloak and the HTTP timeouts),
  `logging.yml` (the log pattern and the optional log file), `scheduler.yml` (when checks run),
  `storage.yml` (the database) and `ui.yml` (the web interface: sign-in, lockout, sessions). The official
  image adds `canary.yml` (the token canary), `license.yml` (the Pro license), `rules.yml` (the limits of
  the Pro risk rules) and `undo.yml` (Undo and its writer account) from its Pro module; the imports of these
  four are optional. It also reads the
  build info and `git.properties` from the jar, for the startup banner and `/actuator/info` (which needs a
  sign-in; only the health endpoints are open).
- `keycloak.yml` leaves the URL, the realm and the client secrets empty on purpose. Without the URL, the
  realm or the reader secret Canarealm refuses to start and names the missing settings. The canary
  secret is needed only by the Pro token canary.
- `docker/keycloak/canarealm/application-local.yml` holds the lab values. It is not in the jar or the
  image. The lab commands load it with `SPRING_PROFILES_ACTIVE=local` and
  `SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/` (`bootRun` adds the folder by
  itself). Never use it against a real Keycloak.
- Environment variables override every file. For example:

```bash
export CANAREALM_KEYCLOAK_URL=https://sso.example.com
export CANAREALM_KEYCLOAK_REALM=shop
export CANAREALM_KEYCLOAK_READER_CLIENTSECRET=...
export CANAREALM_KEYCLOAK_CHECKINTERVAL=5m
java -jar canarealm-app/build/libs/canarealm-app-0.1.0-SNAPSHOT.jar
```

Snapshots are stored in an H2 file by default. PostgreSQL works with `SPRING_DATASOURCE_URL`,
`SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD`.

E-mail alerts are turned on with `CANAREALM_ALERTS_MAIL_ENABLED=true`, `CANAREALM_ALERTS_MAIL_FROM`,
`CANAREALM_ALERTS_MAIL_TO` (comma-separated) and the standard `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`,
`SPRING_MAIL_USERNAME` and `SPRING_MAIL_PASSWORD` (see [docs/alerts.md](docs/alerts.md)).

A mounted YAML file works too: `SPRING_CONFIG_ADDITIONAL_LOCATION=file:/config/`. All settings and rules
are in [docs/configuration.md](docs/configuration.md), and what the image sets is in
[docs/configuration.md](docs/configuration.md#running-the-image). How to set up the reader client in
Keycloak is in [docs/reader-permissions.md](docs/reader-permissions.md).

## License

- The community source (`canarealm-core`, `canarealm-app`, build files, `docker/`, `deploy/`, `docs/`) is
  Apache-2.0, unless a file says otherwise.
- The Pro module is proprietary and not part of the community source. Its features need a paid license
  key ([docs/license.md](docs/license.md)). The official image contains it, but without a key the Pro
  features stay off.

Details are in [LICENSE.md](LICENSE.md).

## Status

Version 0.1 (`0.1.0-SNAPSHOT`): early development, not released yet. With this version the whole incident
is caught, shown and alerted on in the lab: the change and who made it, the e-mail alert, the web
interface with the before-and-after view, the fix, and accepting an intended change; with a Canarealm Pro
license also the token canary, the Telegram, Slack, Microsoft Teams and PagerDuty alerts, Keycloak sign-in,
nine more risk rules and undoing the incident from the web interface.

What works today:

- The Keycloak lab starts with `docker compose up`. A script breaks every token on purpose (the incident
  in [docs/incident.md](docs/incident.md)), and another script fixes them again.
- Canarealm reads the realm through the admin API as the read-only reader client, turns it into a
  canonical JSON document without secrets, hashes it, and stores a snapshot in H2 (or PostgreSQL) only
  when something really changed. No change gives no new snapshot, the incident gives one, and the fix
  gives one more. A Testcontainers test against Keycloak 26.8.3 checks this on every build.
- Every new snapshot is compared with the previous one. Each difference becomes a readable change item
  ("Role SALES_MANAGER was added to the realm scope mapping of client scope 'roles'"), with who made it
  from the realm's admin events, or the reason why that is unknown. Renames are recognised as renames.
- Three free risk rules (`scope-mapping`, `default-scope-removed`, `protocol-mapper`) turn dangerous
  changes into problems, which close again when a later snapshot no longer has the dangerous state. A
  problem whose change is intended can be accepted.
- Pro (official image, with a license): nine more risk rules (`wildcard-redirect-uri`, `legacy-grant-enabled`,
  `client-made-public`, `brute-force-off`, `lifetime-increased`, `admin-role-granted`,
  `password-or-otp-weakened`, `ssl-not-required`, `identity-provider`) work the same way. A Testcontainers
  test makes each risky change through the admin API of Keycloak 26.8.3, checks the problem and its alert,
  undoes it and checks the "fixed" alert; without a license none of their code runs.
- One e-mail per opened problem and one "fixed" e-mail per resolved problem, sent from an outbox with
  retries, so a mail server outage never slows or breaks a check. A Testcontainers test with Keycloak
  26.8.3 and an in-JVM SMTP server checks the whole cycle: the incident sends one alert, the fix one "fixed"
  e-mail, and unchanged checks send nothing.
- Pro (official image, with a license): the token canary logs in as a client every few minutes and right after every
  stored change, verifies the token's signature against the realm keys and checks its roles, audiences
  and claims. A broken token opens one DANGER problem that names the likely cause, repeated errors open a
  WARNING, and the next passing run closes the problem. Telegram (Bot API), Slack (incoming webhook) and
  Microsoft Teams (a workflow that posts an Adaptive Card) get the same alerts as e-mail, in a short form,
  with retries that respect their rate limits. PagerDuty (Events API v2) gets a trigger per opened problem
  and a resolve when the problem is fixed, replaced or accepted, with one dedup key per problem. Without a
  license no canary runs and no chat message or PagerDuty event is sent.
- Prometheus metrics, off by default: `/actuator/prometheus` with a bearer token, check runs and their
  duration, the last successful check, open problems, stored changes, alerts sent and failed per channel
  and the snapshot size; with a license also the canary, undo runs, the license and the realm access. An
  example rules file is in `deploy/prometheus` (see [docs/metrics.md](docs/metrics.md)).
- A web interface on port 8190 shows the dashboard, every change with who made it and the two snapshots
  side by side, the problems with why they matter and how to fix them, the token canary and the effective
  settings. It is the page the chat alerts' "Open problem" buttons open. A problem can be accepted there,
  without a "fixed" alert. Sign-in is with an administrator password (free), or, with a license, with a
  Keycloak account that has a required role; the password stays as a way in when Keycloak sign-in does
  not work. A Testcontainers test causes the incident, signs in with the password and checks the pages.
- Pro (official image, with a license and a writer account): Undo turns a change back from its change or
  problem page. The preview lists each admin API step in a plain sentence and checks it against Keycloak;
  after a confirmation (with the object's name typed for deletions) a separate writer client writes the
  steps, each checked again with the reader right before it is written, Canarealm checks the realm at once,
  and the problem closes as fixed, "undone in Canarealm by" the user. Scope mappings, protocol mappers,
  default and optional client scopes, client and realm settings, composite roles, flow step requirements,
  identity providers and objects the change created are supported; the rest is listed with how to do it by
  hand, and a full restore of an earlier snapshot is not offered. A Testcontainers test makes each supported
  risky change in Keycloak 26.8.3, undoes it through a master-realm writer and checks the hash of the lab
  import.
- Pro license keys: a key is one signed line of text that Canarealm checks offline, with the public keys
  built into it. The footer of every page says who it is licensed to, the plan, the end date and the number
  of Keycloak instances. A banner shows before the end, during the 14 days of grace and after the end; then
  the Pro features switch off by themselves while monitoring keeps running and no data is deleted. Setting
  the computer's clock back does not extend a key. An optional license refresh, off by default, fetches a
  renewed key or learns that a license was withdrawn (see [docs/license.md](docs/license.md)).
- A container image for `linux/amd64` and `linux/arm64` (non-root, read-only root filesystem, built-in
  health probe, reproducible), Docker Compose files, a Helm chart and a CI workflow. The official image is
  released by the maintainer's release workflow, which signs it and attaches SBOMs. The integration tests
  also pass with Keycloak 26.5.7, 26.6.4, 26.7.5 and 26.8.4.

Not built yet: read-only users, and the other Pro features listed in
[docs/architecture.md](docs/architecture.md#pro-features).

## Docs

- [docs/install.md](docs/install.md): installing Canarealm with Docker Compose: the Keycloak clients, the
  password, e-mail alerts, TLS, PostgreSQL, backups, upgrades and troubleshooting
- [docs/kubernetes.md](docs/kubernetes.md): installing Canarealm with the Helm chart
- [docs/security.md](docs/security.md): what Canarealm reads and stores, its network connections, running
  it safely, signed releases and how to check them, reporting a vulnerability
- [docs/configuration.md](docs/configuration.md): settings, environment variables, startup checks, health,
  logging, banner and build info, the image
- [docs/architecture.md](docs/architecture.md): modules, the two editions and the extension points, Pro
  features, design decisions
- [docs/development.md](docs/development.md): Gradle setup, extension modules, tests, the image build, the
  hygiene checks, the Keycloak versions, CI and releases
- [docs/snapshots.md](docs/snapshots.md): what a check reads, the canonical form, secret masking, storage,
  and which risk rules the data supports
- [docs/changes-and-rules.md](docs/changes-and-rules.md): how two snapshots are compared, change items,
  who made a change, the twelve risk rules (free and Pro) and the problem lifecycle
- [docs/alerts.md](docs/alerts.md): e-mail, Telegram, Slack, Microsoft Teams and PagerDuty alerts:
  setting up a bot, a webhook, a Teams workflow and a PagerDuty integration, settings and content, buttons,
  delivery, retries and rate limits, what is sent, and how to test them with the lab's Mailpit and local
  recorders
- [docs/metrics.md](docs/metrics.md): Prometheus metrics: turning them on, the bearer token, the metric
  list, a scrape configuration and example alert rules
- [docs/canary.md](docs/canary.md): the token canary: setting up its client in Keycloak, its
  expectations, passed, failed and error, its problems, the likely cause and its limits
- [docs/license.md](docs/license.md): Pro license keys: entering a key, what Canarealm checks offline, the
  warnings, grace and the end of a license, the clock rules, and the optional refresh and exactly what it
  sends
- [docs/undo.md](docs/undo.md): Undo (Pro): what it puts back and what not, the writer account and its
  rights, typed confirmation, the audit, and why there is no full restore
- [docs/web-ui.md](docs/web-ui.md): the web interface: signing in with the administrator password or
  through Keycloak, the lockout, sessions, the pages, accepting a problem, the Undo pages, security headers
  and settings
- [docs/incident.md](docs/incident.md): the incident Canarealm is built to catch
- [docs/reader-permissions.md](docs/reader-permissions.md): what the read-only admin account needs
- [docs/realms.md](docs/realms.md): watching several realms (Pro): the settings, one reader in the master
  realm and its exact roles, new realms, the canary and Undo per realm, and what Free does
- [docker/keycloak/README.md](docker/keycloak/README.md): the Keycloak lab
