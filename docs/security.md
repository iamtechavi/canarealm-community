# Security

This page says what Canarealm reads, what it stores, which network connections it makes, how to run it
safely, how releases are built and signed, and how to report a vulnerability. It is a first draft and
describes version 0.1.

## What Canarealm reads

Canarealm reads one realm through the Keycloak admin REST API, as the client `canarealm-reader`. It only
sends `GET` requests. The reader has four read-only roles of `realm-management`: `view-realm`,
`view-clients`, `view-events` and `view-identity-providers`, with *Full scope allowed* off and the
`kc-admin-api` client scope (see [reader-permissions.md](reader-permissions.md)). With these roles it
cannot change anything in Keycloak.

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
- The settings page of the web interface shows a secret only as "Set (hidden)" or "Not set".
- The log never contains a secret, a token, an admin user id or the IP address of an admin event. It
  does contain the browser's address of every password sign-in and of every browser that was locked out
  after wrong passwords, the Keycloak user name of every sign-in through Keycloak (also of a refused
  one), the name of whoever accepted a problem, and a generated administrator password once, when none
  is set. Treat the log as personal data, and keep it only as long as you need it.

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
| The issuer of Keycloak sign-in (`/token`, `/certs`, `/userinfo`) | only when someone signs in with Keycloak | Pro |

Inbound, Canarealm listens on one port, 8190, for the web interface and the health endpoints. Keycloak
never connects to Canarealm.

There is no telemetry, no update check, no license server and no other outbound connection. The web
pages load only Canarealm's own files, which are inside the image, and the Content Security Policy allows
nothing else.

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

## How releases are built

Official releases are built in the maintainer's private build repository, which holds the community
source and the closed Pro module. Its GitHub Actions workflow `release.yml` runs when a version tag such as
`v0.1.0` is pushed. The workflow itself is not public, but its identity is in every signature (see
[Checking a release](#checking-a-release)):

1. The tag must match the version in the repository, and every test and build check must pass.
2. The signature of the distroless base image is checked with cosign. The image is built with Jib from
   that base image, pinned by its digest, for `linux/amd64` and `linux/arm64`, and pushed under a
   `candidate-` tag. The same commit gives the same image digest. Development versions and builds with
   uncommitted changes are never published.
3. Trivy scans both platform images. The release stops when Trivy finds a secret, or a HIGH or CRITICAL
   vulnerability that has a fix, in the operating system packages or in the Java libraries. Known
   vulnerabilities without a fix do not stop it; they are in the full report. Accepted exceptions would
   be listed in the build repository (there are none). Syft makes an SPDX SBOM of each
   platform image, and the `linux/amd64` image is started once, read-only, to check that it becomes
   ready and keeps the Pro features off without a license.
4. cosign signs the image index and both platform images without a long-lived key ("keyless"): the
   signature is tied to the release workflow's GitHub identity and written to the public Sigstore
   transparency log. Both SBOMs are attested to the images with cosign, and the workflow attests the
   build provenance.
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

The release workflow also records GitHub build provenance. It belongs to the private build repository
and cannot be read from outside it, so cosign is the check for everyone.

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
