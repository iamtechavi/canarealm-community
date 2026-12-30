# Security

This page says what Canarealm reads, what it stores, which network connections it makes, how to run it
safely, how releases are built and signed, and how to report a vulnerability. It is a first draft and
describes version 0.1.

## What Canarealm reads

Canarealm reads one realm through the Keycloak admin REST API, as the client `canarealm-reader`. It only
sends `GET` requests. The reader has four read-only roles of `realm-management`: `view-realm`,
`view-clients`, `view-events` and `view-identity-providers`, with *Full scope allowed* off and the
`kc-admin-api` client scope (see [reader-permissions.md](reader-permissions.md)). With these roles it
cannot change anything in Keycloak. With several realms (Pro), one reader in the master realm holds the
same four roles of each realm's client `<realm>-realm` and nothing else; it still cannot read users or
secrets and cannot write (see [realms.md](realms.md#the-reader-account)).

It reads:

- the realm settings, clients (with their roles, protocol mappers, default and optional client scopes
  and scope mappings), client scopes, the realm's default client scopes, realm roles and their composites;
- identity providers with their mappers, authentication flows, required actions and components (user
  federation, key providers), when the reader may see them;
- admin events, only after it has stored a change, for a short time window around that change, to show
  who made it.

It never reads users, groups, login events, sessions or client secrets. Keycloak masks secrets for a
read-only caller, and the endpoints for users, groups and client secrets answer 403 to the reader.
Never give the reader `manage-*`, `view-users`, `query-users`, `query-groups`, `realm-admin` or
`impersonation`. `view-events` also opens Keycloak's login events, which hold user data; Canarealm never
reads them, but anyone with the reader's secret could.

The token canary (a Pro feature) logs in as its own client and reads the realm's public keys; it calls no
admin API.

All of the above is read-only. The only feature that writes to Keycloak is the Pro guided undo, and only
with a second, separate client, the writer, that you create and configure on purpose (see
[Undo and the writer account](#undo-and-the-writer-account)). A build from the community source contains no
code that writes to Keycloak: the only requests it sends to Keycloak other than `GET` are token requests.
An architecture test checks that the free edition sends no `PUT`, `PATCH` or `DELETE` through any of its
HTTP clients, and that its only other `POST` is the JSON webhook of the alert channels.

## What Canarealm stores

Canarealm keeps its data in the H2 file `canarealm.mv.db` in its data folder (`/data` in the image), or
in PostgreSQL. It does not encrypt the data itself: use disk or volume encryption, and TLS to a database
on another host.

| Table | What is in it |
|---|---|
| `snapshot` | The realm settings as canonical JSON, with secrets masked; a new row only when something changed |
| `check_run` | The outcome of each check, with a cleaned error message |
| `change_item` | Each change, with the masked value before and after |
| `change_event` | The matched admin events: event id, time, operation, resource type and path, and the caller's realm id, client id, **user id and IP address** |
| `problem` | The problems the rules opened, and for an accepted problem who accepted it (a user name), when and why |
| `notification` | The text of each alert, and its delivery state |
| `canary_run`, `canary_failure` | The token canary's runs and failed expectations (Pro) |
| `app_state` | A few named values of Canarealm itself. The Pro module keeps the latest time it has seen, the signing time of the newest license key, the newest key fetched by refresh, a signed blocked statement, the serial and result of the last list of blocked licenses (with a hash of the license id), the time and outcome of the last refresh, and the random tag of the PagerDuty dedup keys (Pro) |
| `undo_run`, `undo_step` | Each undo: who started it (a user name and the sign-in method), when, the change and problem, the writer client, the plan's sentences, and each step's outcome with an HTTP status and a cleaned error (Pro) |

The admin user id and the IP address of an admin event are personal data. Canarealm keeps them so that an
operator can trace a change, never shows them in the web interface, and never puts them into alerts or
logs. There is no retention setting for them yet.

Never stored: tokens, token ids, claim values, the request bodies of admin events, events about users,
and the administrator password (with a `{bcrypt}` value only its hash is in the configuration; a
generated password is kept only in memory). The log has other personal data, see [Secrets](#secrets).

## Secrets

- Keycloak masks client secrets and other known secrets for a read-only caller. Canarealm then masks
  every value whose key name looks like a secret, and every value that equals the reader secret or the
  canary secret when it is set. As a last guard it refuses to store a snapshot that still contains one
  of them. The rules are in [snapshots.md](snapshots.md#secrets).
- Error messages are cleaned of secrets and tokens and cut to 2000 characters before they are stored or
  logged.
- The settings page of the web interface shows a secret only as "Set (hidden)" or "Not set". Webhook
  URLs (Slack, the Teams workflow) are shown only with their host.
- The Teams workflow URL, the PagerDuty routing key and the metrics token are never logged and never part
  of a stored error. The metrics token is checked by comparing SHA-256 digests in constant time.
- The log never contains a secret, a token, an admin user id or the IP address of an admin event. It
  does contain the browser's address of every password sign-in and of every browser that was locked out
  after wrong passwords, the Keycloak user name of every sign-in through Keycloak (also of a refused
  one), the name of whoever accepted a problem, and a generated administrator password once, when none
  is set. With Undo, it also contains the name of whoever started an undo and one line per step with the
  step's sentence (which names settings and their values from before the change, but never a secret or a
  hidden value). Treat the log as personal data, and keep it only as long as you need it.

## Network connections

Canarealm connects only to the addresses you configure:

| To | When | Feature |
|---|---|---|
| Keycloak `<url>/realms/<realm>/protocol/openid-connect/token`, as the reader | at a check, when the cached token is about to expire | free |
| Keycloak `<url>/admin/realms/<realm>/...`, `GET` only | every check | free |
| The SMTP server | when there is an alert to send | free |
| PostgreSQL | all the time, when configured | free |
| Keycloak's token endpoint as the canary client, and `<url>/realms/<realm>/protocol/openid-connect/certs` | every canary run (the keys are cached for 10 minutes) | Pro |
| The Telegram Bot API (`canarealm.alerts.telegram.api-url`) and the Slack webhook | when there is an alert to send | Pro |
| The Teams workflow URL (`canarealm.alerts.teams.webhook-url`), `POST` of an Adaptive Card | when there is an alert to send | Pro |
| The PagerDuty Events API (`canarealm.alerts.pagerduty.events-url`, `https://events.pagerduty.com/v2/enqueue` by default), `POST` of a trigger or resolve event | when a problem opens or closes | Pro |
| The issuer of Keycloak sign-in (`/token`, `/certs`, `/userinfo`) | only when someone signs in with Keycloak | Pro |
| Keycloak `<url>/realms/<writer realm>/protocol/openid-connect/token`, as the writer, and `<url>/admin/realms/<realm>/...` with `POST`, `PUT` and `DELETE` | only when an administrator confirms an undo, once per undo | Pro, with the writer configured |
| The license service, `GET <refresh url>/license/refresh` or `GET <refresh url>/blocked-keys` | once per refresh interval (24 hours by default), only when `canarealm.license.refresh.enabled` is `true` | Pro, off by default |

Inbound, Canarealm listens on one port, 8190, for the web interface and the health endpoints, and for
`/actuator/prometheus` when metrics are on. Keycloak never connects to Canarealm. Prometheus scrapes
Canarealm, never the other way round: there is no push and no remote write.

There is no telemetry, no update check and no other outbound connection. The license key is checked
offline, with public keys built into Canarealm. The web pages load only Canarealm's own files, which are
inside the image, and the Content Security Policy allows nothing else.

License refresh is off by default. When it is on, Canarealm makes one HTTPS GET to the configured license
service per interval. It sends only the license id, in the `Authorization` header; in `blocked-list` mode
it sends nothing that identifies the installation. It never sends Keycloak data, realm names, settings,
counts or the Canarealm version. The service sees the time and the IP address. Without refresh, an
installation that never connects keeps Pro until the date in its key. Details are in
[license.md](license.md#license-refresh-optional-off-by-default).

## The web interface

- Every page needs a sign-in. Only the sign-in pages, the static files, the error pages and the three
  health endpoints (`/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness`) are
  open. The health endpoints never show details.
- The administrator password should be configured as a bcrypt hash (`{bcrypt}...`). Canarealm also
  accepts `{noop}` followed by the plain password, for tests; it then logs a warning and the settings page
  says so, because the plain password is in the configuration. Wrong passwords lock the sign-in for that
  user name and address, from 1 minute up to 15 minutes.
- Every form has a CSRF token. The session cookie is `HttpOnly` and `SameSite=Lax`, and `Secure` behind a
  TLS proxy that sends forwarded headers. Sessions end after 30 minutes without a request and after 12
  hours at the latest.
- Every page has a strict Content Security Policy and the usual security headers.
- `/actuator/prometheus` answers 404 while metrics are off. When they are on, it needs the bearer token
  from `canarealm.metrics.token` (compared in constant time) and nothing else: no session, no cookie, no
  sign-in redirect, and a token in the query string does not count. A scrape holds counts, realm names and
  channel names only, never user names, ids, addresses, secrets or URLs (see [metrics.md](metrics.md)).

The details are in [web-ui.md](web-ui.md).

## Running Canarealm safely

The image and the deployment examples are set up for this already:

- The image runs as the non-root user `65532`. Its base image is a distroless Java 25 runtime without a
  shell or a package manager.
- It works with a read-only root filesystem; only `/data` and `/tmp` must be writable.
- The Compose file drops all Linux capabilities and sets `no-new-privileges`; the Helm chart also sets
  seccomp `RuntimeDefault`, mounts no service account token and turns service links off.
- Port 8190 is published only on `127.0.0.1` by the Compose file.

What you should do:

- Put a TLS reverse proxy in front, let only the proxy reach port 8190, and trust forwarded headers only
  from the proxy (see [web-ui.md](web-ui.md#behind-a-reverse-proxy)). The Caddy file of the Compose
  install removes the published port 8190; the Helm chart has an optional NetworkPolicy.
- Set your own administrator password as a bcrypt hash.
- Keep the files with secrets readable only by you (`chmod 600 .env canarealm.env`), or use a Kubernetes
  Secret.
- Back up the data, and protect the backups like the server.
- Keep the reader's rights to the four `view-*` roles.
- Keep the license key out of public places, like a password. The license id inside it is what license
  refresh sends, so whoever has the key can use it and fetch its renewed keys. If a key leaks, ask for a new
  license id; the old one is then withdrawn.
- Configure the Undo writer only if you want Canarealm to change the realm, in the master realm, with only
  the three `manage-*` roles of [docs/undo.md](undo.md#the-writer-account), and protect its secret like an
  administrator password.

## Undo and the writer account

With the Pro guided undo and a writer account, Canarealm is no longer only a monitor: a signed-in
Canarealm administrator can change the watched realm, within the kinds of steps that Undo supports. This
changes what you trust Canarealm with:

- **The writer is close to a realm administrator.** It needs `manage-clients`, `manage-realm` and
  `manage-identity-providers` of the watched realm. With `manage-clients` Keycloak returns real client
  secrets to it, including those of clients with strong service accounts and of Canarealm's own reader; with
  `manage-realm` it can change flows, user federation and realm settings, and import objects. Treat its
  secret like an administrator password: keep it in a secret store, rotate it, and keep the client disabled
  in Keycloak when you do not need Undo.
- **Canarealm's administrators can use it.** Every signed-in administrator of Canarealm may confirm an
  undo. If they sign in through Keycloak, whoever can grant the required role in that realm can use the
  writer; sign in to Canarealm through a separate staff realm.
- **Canarealm's database becomes sensitive too.** An undo writes the "before" state of a stored change.
  Whoever can write to Canarealm's database can shape that state; the preview always shows exactly what
  will be written, and a person confirms it.
- **The writer never reads and never leaves the undo.** Every read, including the check of each step
  against a fresh read of the realm right before it is written, is done by the reader. The writer signs in
  only after a confirmation, with one token for that undo, sends only `POST`, `PUT` and `DELETE`, and writes
  only to `canarealm.keycloak.url` and the watched realm. It has no URL setting of its own. Keycloak's admin
  API has no conditional writes, so an edit made in the moment between that check and the write is not
  seen; the check after the undo then reports the step as different.
- **Only over https.** When `canarealm.keycloak.url` is plain `http` and not this host (`localhost`,
  `127.x.x.x`, `::1`), Undo stays off and says why, because the writer's secret and token would cross the
  network unencrypted. `canarealm.undo.allow-http=true` allows it for a network you trust.
- **Its secret is a secret everywhere.** It is never logged, shown only as "Set (hidden)" on the settings
  page, redacted from every error, and Canarealm refuses to start when it is the reader's or the canary's
  secret, or when the writer is the reader's or the canary's client.
- **Nothing secret is written.** A step is refused when its request would contain the mask `**********`, a
  secret-like setting or one of Canarealm's own secrets (the one exception is the masked `clientSecret` of
  an identity provider that Keycloak needs back unchanged). Keycloak's answers to the writer are never
  logged or stored.
- **Nothing that existed is deleted.** Undo deletes only objects that the undone change created, after
  their name is typed, at most five in one undo, and only when Keycloak still has that very object: its
  Keycloak id must be the one recorded when the change was stored. It never deletes Canarealm's own clients,
  client scopes they use, or Keycloak's built-in clients, roles and client scopes.
- **Only what the writer may do.** Removing a `realm-management` role such as `manage-users` from a
  composite role needs a writer that holds that role itself. Undo plans such a step only when the role is
  listed in `canarealm.undo.writer.admin-roles`; otherwise the step is done by hand.
- **Every undo is recorded** in Canarealm (who, when, what, each step's outcome) and, with admin events on,
  in Keycloak. The "fixed" alert of a problem that an undo fixed carries the Canarealm user name.

Without the writer settings, Undo only shows what it would do; without a license, or with
`canarealm.undo.enabled=false`, it does not exist at all. How to create the writer and what Undo does are in
[docs/undo.md](undo.md).

## How releases are built

Official releases are built in the maintainer's private build repository, which holds the community
source and the closed Pro module. Its GitHub Actions workflow `release.yml` runs when a version tag such as
`v0.1.0` is pushed. The workflow itself is not public, but its identity is in every signature (see
[Checking a release](#checking-a-release)):

1. The tag must match the version in the repository, the release must have at least one production public
   key for license keys, and every test and build check must pass. The release jar is started once to check
   that it refuses license keys not signed with the production keys and trusts exactly the production keys
   of the repository.
2. The signature of the distroless base image is checked with cosign. The image is built with Jib from
   that base image, pinned by its digest, for `linux/amd64` and `linux/arm64`, and pushed under a
   `candidate-` tag. The same commit gives the same image digest. Development versions and builds with
   uncommitted changes are never published.
3. Trivy scans both platform images. The release stops when Trivy finds a secret, or a HIGH or CRITICAL
   vulnerability that has a fix, in the operating system packages or in the Java libraries. Known
   vulnerabilities without a fix do not stop it; they are in the full report. Accepted exceptions would
   be listed in the build repository (there are none). Syft makes an SPDX SBOM of each
   platform image, and the `linux/amd64` image is started once, read-only, to check that it becomes
   ready, refuses license keys not signed with the production keys and keeps the Pro features off without a
   valid license.
4. cosign signs the image index and both platform images without a long-lived key ("keyless"): the
   signature is tied to the release workflow's GitHub identity and written to the public Sigstore
   transparency log. Both SBOMs are attested to the images with cosign. When the optional build
   provenance setting is on, the workflow also records GitHub build provenance.
5. Only then does the version tag (for example `0.1.0`) point to the signed image.
6. The Helm chart, with the signed image digest as its default, is pushed to
   `oci://ghcr.io/iamtechavi/charts` and signed the same way.
7. The GitHub release is published in the
   [community repository](https://github.com/iamtechavi/canarealm-community/releases) with the Compose
   files, the SBOMs, the packaged chart and a `SHA256SUMS` file.

A weekly workflow scans the image of the latest release with the same Trivy rules, so that new
vulnerabilities show up between releases. An image you build yourself from the community source is not
signed; it is named `canarealm-community:<version>`.

## Checking a release

You need [cosign](https://docs.sigstore.dev/cosign/system_config/installation/) 3.0 or newer. The
identity is the release workflow of the build repository at the tag of the version. Take the version and the image digest from
the release notes, and check the image by its digest:

```bash
version=0.1.0
digest=sha256:<the digest from the release notes>
identity="https://github.com/iamtechavi/canarealm/.github/workflows/release.yml@refs/tags/v$version"
issuer=https://token.actions.githubusercontent.com
cosign verify "ghcr.io/iamtechavi/canarealm@$digest" \
  --certificate-identity "$identity" --certificate-oidc-issuer "$issuer"
cosign verify-attestation --type spdxjson "ghcr.io/iamtechavi/canarealm@$digest" \
  --certificate-identity "$identity" --certificate-oidc-issuer "$issuer" > /dev/null && echo 'SBOM attestation OK'
cosign verify "ghcr.io/iamtechavi/charts/canarealm:$version" \
  --certificate-identity "$identity" --certificate-oidc-issuer "$issuer"
```

GitHub build provenance is optional and off by default. When it is on, it belongs to the private build
repository and cannot be read from outside it, so cosign is the check for everyone.

Pin the digest in your deployment (`CANAREALM_IMAGE` in Compose, `image.digest` in Helm; a published
chart already does), so that the image cannot change under the same tag. To see the digest of a tag:

```bash
docker buildx imagetools inspect "ghcr.io/iamtechavi/canarealm:$version"
```

The GitHub release has these files: `docker-compose.yml`, `docker-compose.postgres.yml`,
`docker-compose.caddy.yml`, `Caddyfile`, `compose.env.example`, `canarealm.env.example`,
`canarealm-<version>-linux-amd64.spdx.json`, `canarealm-<version>-linux-arm64.spdx.json`,
`canarealm-<version>.tgz` (the chart) and `SHA256SUMS`. Check the files you downloaded with
`sha256sum --ignore-missing -c SHA256SUMS`. To scan the image yourself:

```bash
docker run --rm ghcr.io/aquasecurity/trivy:0.77.0 image "ghcr.io/iamtechavi/canarealm@$digest"
```

## Reporting a vulnerability

Please do not open a public issue. Report it privately through GitHub's private vulnerability
reporting: https://github.com/iamtechavi/canarealm-community/security/advisories/new. Include the Canarealm version,
what you did and what happened, and your configuration without secrets. Security fixes go into the
latest release. See also [SECURITY.md](../SECURITY.md).
