# Metrics

Canarealm can serve its numbers to Prometheus: how its checks go, which problems are open, whether alerts
reach their channels and, with a Pro license, how the token canary and the license are doing. The
endpoint is off by default. When it is on, every scrape needs a bearer token; the endpoint is never open
like the health endpoints.

What a problem is and how alerts are sent is in [alerts.md](alerts.md); every setting is also listed in
[configuration.md](configuration.md#metrics).

## Turning metrics on

Make a long random token and give it to Canarealm and to Prometheus:

```bash
openssl rand -base64 48 | tr -d '\n=' | tr '+/' '-_' > canarealm-metrics.token
export CANAREALM_METRICS_ENABLED=true
export CANAREALM_METRICS_TOKEN="$(cat canarealm-metrics.token)"
```

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.metrics.enabled` | `CANAREALM_METRICS_ENABLED` | `false` | `true` serves Prometheus metrics at `/actuator/prometheus` on the application port |
| `canarealm.metrics.token` | `CANAREALM_METRICS_TOKEN` | none, required when enabled | The bearer token of every scrape: 32 to 512 characters of letters, digits and `. _ ~ + / = -`. Never logged |

At startup the token is checked. A missing or malformed token stops the application with a report that
names the setting but never the value:

```
Description:
Invalid metrics configuration (canarealm.metrics): canarealm.metrics.token must be 32 to 512 characters of letters, digits and . _ ~ + / = -
```

When metrics are on, startup logs `Prometheus metrics are on at /actuator/prometheus (bearer token
required)`. The Settings page shows the endpoint as On, the address and "Set (hidden)" for the token.

## How the endpoint is protected

- The endpoint lives on the application port (8190), at `/actuator/prometheus`. I chose a bearer token
  on the normal port over a separate management port bound to localhost: Prometheus usually scrapes from
  another container or pod, which cannot reach a localhost port, and a separate port would also move the
  health endpoints that the image health check, Compose and the Helm probes use. For the same reason
  Canarealm refuses to start with `management.server.port` set while metrics are on. It also refuses
  `management.endpoints.web.path-mapping.prometheus`, because the token rule covers
  `/actuator/prometheus` only and a moved endpoint would fall under the sign-in of the web pages.
- Metrics off: `/actuator/prometheus` answers 404 with an empty body to everyone, signed in or not.
- Metrics on, without the token: 401 with `WWW-Authenticate: Bearer realm="canarealm"`, a wrong token
  adds `error="invalid_token"`. Only one `Authorization: Bearer <token>` header counts. A token in the
  query string, Basic authentication or a signed-in web session is not enough.
- The token is checked by comparing SHA-256 digests in constant time. Refused scrapes are logged
  as one `WARN` line at most every 10 minutes, with the number of refusals and never the token or an
  address.
- The endpoint has its own stateless rules: no session, no cookie, no sign-in redirect, a strict
  `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`, `nosniff` and
  `Cache-Control: no-store`. Every other page keeps its sign-in and its own policy; `/actuator/metrics`
  and the other actuator endpoints stay behind the sign-in as before.
- Put TLS in front of Canarealm (a reverse proxy or an ingress) when Prometheus scrapes over a network you
  do not trust, because a bearer token over plain HTTP can be read on the way.

## What is in a scrape

All names start with `canarealm_`. Labels are only `realm`, `severity`, `channel`, `outcome`, `phase`,
`feature` and `state`, plus `le` for histogram buckets. Their values are realm names, a few fixed words
and the channel keys. Metrics never carry user names, admin ids, IP addresses, client secrets, tokens,
e-mail addresses or URLs.

### Free metrics

| Metric | Type | Labels | Meaning |
|---|---|---|---|
| `canarealm_checks_total` | counter | `realm`, `outcome` (`unchanged`, `changed`, `failed`) | Checks since Canarealm started |
| `canarealm_check_duration_seconds` | histogram | `realm` | How long a check took; buckets 0.5, 1, 2, 5, 10, 30, 60 and 120 seconds, plus `_max` |
| `canarealm_check_last_success_timestamp_seconds` | gauge | `realm` | Unix time when the last successful check finished |
| `canarealm_problems_open` | gauge | `realm`, `severity` (`danger`, `warning`) | Open problems |
| `canarealm_changes_total` | counter | `realm` | Changes stored for the realm |
| `canarealm_alerts_sent_total` | counter | `channel` | Alerts delivered, per channel (`mail`, and with Pro `telegram`, `slack`, `teams`, `pagerduty`) |
| `canarealm_alerts_failed_total` | counter | `channel` | Alerts given up |
| `canarealm_alerts_pending` | gauge | `channel` | Alerts waiting in the outbox |
| `canarealm_snapshot_size_bytes` | gauge | `realm` | Size of the latest snapshot in bytes |

### Pro metrics

They appear only in the official image and only for the features the license turns on.

| Metric | Type | Labels | Meaning |
|---|---|---|---|
| `canarealm_canary_runs_total` | counter | `realm`, `outcome` (`passed`, `failed`, `error`) | Token canary runs since Canarealm started |
| `canarealm_canary_last_passed_timestamp_seconds` | gauge | `realm` | Unix time when the last passed canary run started |
| `canarealm_canary_last_outcome` | gauge | `realm`, `outcome` | 1 for the outcome of the last canary run, 0 for the other outcomes |
| `canarealm_undo_runs_total` | counter | `realm`, `outcome` (`done`, `stopped`, `interrupted`) | Finished undo runs |
| `canarealm_license_phase` | gauge | `phase` (`active`, `ending_soon`, `grace`, `expired`, `blocked`, `none`) | 1 for the phase of the license now |
| `canarealm_license_valid_until_timestamp_seconds` | gauge | none | Unix time when the license ends (the grace period comes after it); absent without a key |
| `canarealm_license_feature` | gauge | `feature` (`token-canary`, `chat-alerts`, ...) | 1 when the license turns the feature on now |
| `canarealm_realm_access` | gauge | `realm`, `state` (`readable`, `no_access`, `not_found`, `unknown`, `not_checked`) | 1 for the access Canarealm has to a watched realm now (`all-realms`) |
| `canarealm_realms_watched` | gauge | none | Realms watched now (`all-realms`) |

### Where the values come from

- `canarealm_checks_total`, `canarealm_check_duration_seconds` and `canarealm_canary_runs_total` count in
  memory and start at 0 after a restart, which Prometheus handles with `rate()` and `increase()`. The
  first realm's outcomes are there from the start, at 0.
- The other values are read from the database right before a scrape, at most once every 15 seconds, so
  they survive restarts and include everything stored. A database outage keeps the values of the last
  read and logs one `WARN` line at most every 10 minutes.
- The timestamps are Unix times, not ages. Alert on `time() - canarealm_check_last_success_timestamp_seconds`,
  and on `canarealm_license_valid_until_timestamp_seconds < time() + 14 * 86400` for a license that ends
  within 14 days.

### Spring Boot metrics

The scrape also has the standard metrics of Spring Boot: JVM memory, garbage collection and threads,
process CPU and uptime, `http_server_requests_seconds` (with URI templates such as `/problems/{id}`,
never the real ids), the database connection pool (`hikaricp_*`), log events per level
(`logback_events_total`) and Tomcat. The disk space metrics are turned off, because their label is the
full path of the working folder. The calls to Keycloak are measured as `http_client_requests_seconds`
with `uri="none"` and without the `client_name` label: Spring Boot would fill it with the host of
`canarealm.keycloak.url`, which can be an IP address, so Canarealm removes it from every metric while
metrics are on. The calls to Telegram, Slack, Teams and PagerDuty go through a client without metrics,
so no webhook URL can ever end up in a label.

## Scraping with Prometheus

Store the token in a file Prometheus can read, and point a job at Canarealm:

```yaml
scrape_configs:
  - job_name: canarealm
    metrics_path: /actuator/prometheus
    scrape_interval: 30s
    authorization:
      type: Bearer
      credentials_file: /etc/prometheus/secrets/canarealm-metrics.token
    static_configs:
      - targets: ["canarealm:8190"]
```

`metrics_path` must be set, because the Prometheus default is `/metrics`. `credentials_file` keeps the
token out of the Prometheus configuration; `credentials` works too, but not both. A quick test by hand:

```bash
curl -s -H "Authorization: Bearer $(cat canarealm-metrics.token)" http://localhost:8190/actuator/prometheus \
  | grep '^canarealm_'
```

- **Compose:** add `CANAREALM_METRICS_ENABLED` and `CANAREALM_METRICS_TOKEN` to your copy of
  [canarealm.env.example](../deploy/compose/canarealm.env.example) and put Prometheus on the same Compose
  network; the target is `canarealm:8190`.
- **Helm:** add the key `metrics-token` to the Secret named in `secrets.existingSecret` and add
  `CANAREALM_METRICS_ENABLED` with the value `"true"` to `extraEnv`. With a NetworkPolicy, add your
  Prometheus pods to `networkPolicy.ingress.from` so that they reach port 8190 (see
  [kubernetes.md](kubernetes.md)).

## Example alert rules

[deploy/prometheus/canarealm-rules.yml](../deploy/prometheus/canarealm-rules.yml) is a rules file for
Prometheus (no Grafana needed). Load it with `rule_files` in `prometheus.yml` and route the alerts with
Alertmanager. It has these rules:

| Alert | Fires when | Severity |
|---|---|---|
| `CanarealmDown` | the scrape of job `canarealm` failed for 5 minutes | page |
| `CanarealmNoSuccessfulCheck` | no successful check of a realm for 30 minutes | page |
| `CanarealmChecksFailing` | more than 2 failed checks of a realm in 30 minutes | ticket |
| `CanarealmDangerProblemOpen` | a DANGER problem is open | ticket |
| `CanarealmAlertsFailing` | an alert was given up in the last hour | ticket |
| `CanarealmAlertsStuck` | alerts wait in an outbox for 30 minutes | ticket |
| `CanarealmCanaryFailing` (Pro) | the last canary run did not pass for 15 minutes | page |
| `CanarealmCanaryNotPassing` (Pro) | no passed canary run for an hour | ticket |
| `CanarealmLicenseEndsSoon` (Pro) | fewer than 14 days are left on the license | ticket |
| `CanarealmRealmUnreadable` (Pro) | Canarealm cannot read a watched realm for 15 minutes | ticket |

`promtool check rules deploy/prometheus/canarealm-rules.yml` checks the file. Change the `job` name in
`CanarealmDown` if your scrape job has another name.

**Do not page twice.** Canarealm already sends an alert for every DANGER problem (by e-mail, and with Pro
also to PagerDuty). That is why `CanarealmDangerProblemOpen` is only a ticket. The rules that page are the
ones Canarealm cannot send itself: Canarealm is down, it cannot check, or the canary fails while nobody
looks at the outbox.

## Known limits

- One token. To change it, set the new token in Canarealm and Prometheus and restart Canarealm.
- The in-memory counters start at 0 after every restart.
- With several replicas each one serves its own in-memory counters, while the stored values are the same
  on every replica. Canarealm is meant to run as one replica.
