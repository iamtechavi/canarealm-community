# Configuration

Canarealm is configured at runtime. The same jar or image works for every installation, and nothing in
the configuration files is replaced at build time.

## Where values come from

From highest to lowest priority:

1. Environment variables, through Spring relaxed binding: upper case, `.` becomes `_`, `-` is dropped.
   `canarealm.keycloak.check-interval` becomes `CANAREALM_KEYCLOAK_CHECKINTERVAL`. The form with `_` in
   place of `-` (`CANAREALM_KEYCLOAK_CHECK_INTERVAL`) works too.
2. A mounted YAML or properties file, for example `SPRING_CONFIG_ADDITIONAL_LOCATION=file:/config/` with
   `/config/application.yml`.
3. The lab file `docker/keycloak/canarealm/application-local.yml`, only with `SPRING_PROFILES_ACTIVE=local`
   and `SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/` (see
   [The lab profile `local`](#the-lab-profile-local)).
4. The defaults inside the jar: `application.yml`, which imports `actuator.yml`, `alerts.yml`,
   `keycloak.yml`, `logging.yml`, `scheduler.yml`, `storage.yml` and `ui.yml`, and, in the official image,
   `canary.yml`, `license.yml` and `rules.yml` of the Pro module (optional imports). It also imports the
   build metadata `META-INF/build-info.properties` and `git.properties` when they exist (see
   [Banner and build info](#banner-and-build-info)).

## Settings

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.keycloak.url` | `CANAREALM_KEYCLOAK_URL` | required | Base URL of the Keycloak server, for example `https://sso.example.com` or `https://sso.example.com/auth` |
| `canarealm.keycloak.realm` | `CANAREALM_KEYCLOAK_REALM` | required | Name of the watched realm. With several realms, the first realm (see [realms.md](realms.md)) |
| `canarealm.keycloak.realms` | `CANAREALM_KEYCLOAK_REALMS` | empty | More realms to watch, comma-separated. Pro, see [realms.md](realms.md) |
| `canarealm.keycloak.all-realms` | `CANAREALM_KEYCLOAK_ALLREALMS` | `false` | Also watch every realm the reader can list. Pro |
| `canarealm.keycloak.exclude-realms` | `CANAREALM_KEYCLOAK_EXCLUDEREALMS` | `master` | Realms that `all-realms` skips; `*` matches any characters |
| `canarealm.keycloak.max-realms` | `CANAREALM_KEYCLOAK_MAXREALMS` | `50` | The most realms watched at once, 1 to 500 |
| `canarealm.keycloak.reader.client-id` | `CANAREALM_KEYCLOAK_READER_CLIENTID` | `canarealm-reader` | Service-account client that reads the realm through the admin REST API |
| `canarealm.keycloak.reader.client-secret` | `CANAREALM_KEYCLOAK_READER_CLIENTSECRET` | required | Its client secret |
| `canarealm.keycloak.reader.realm` | `CANAREALM_KEYCLOAK_READER_REALM` | empty (the watched realm) | Realm of the reader client. `master` for one reader of several realms, see [realms.md](realms.md#the-reader-account) |
| `canarealm.keycloak.canary.client-id` | `CANAREALM_KEYCLOAK_CANARY_CLIENTID` | `canarealm-canary` | Client used for the token canary (Pro). Empty or blank means `canarealm-canary` |
| `canarealm.keycloak.canary.client-secret` | `CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET` | empty | Its client secret. Needed only while the Pro token canary is on, see below |
| `canarealm.keycloak.check-interval` | `CANAREALM_KEYCLOAK_CHECKINTERVAL` | `PT5M` | Time between the starts of two checks (a fixed rate), ISO-8601 (`PT5M`) or short form (`5m`, `30s`). At least 10 seconds |
| `canarealm.scheduler.enabled` | `CANAREALM_SCHEDULER_ENABLED` | `true` | `false` turns the periodic checks off (used by tests) |
| `canarealm.scheduler.initial-delay` | `CANAREALM_SCHEDULER_INITIALDELAY` | `PT10S` | Time from startup to the first check. Not negative |
| `canarealm.scheduler.parallel-checks` | `CANAREALM_SCHEDULER_PARALLELCHECKS` | `1` | With several realms, how many are checked at the same time, 1 to 4 |
| `canarealm.data-dir` | `CANAREALM_DATA_DIR` or `CANAREALM_DATADIR` | `./data` | Folder of the default H2 database file `canarealm.mv.db`. An absolute path, or a path relative to the working directory such as `data` or `./data`; Canarealm turns it into an absolute path at startup |
| `spring.datasource.url` | `SPRING_DATASOURCE_URL` | H2 file in `canarealm.data-dir` | Set it to use PostgreSQL, for example `jdbc:postgresql://db:5432/canarealm` |
| `spring.datasource.username` | `SPRING_DATASOURCE_USERNAME` | `sa` | Database user |
| `spring.datasource.password` | `SPRING_DATASOURCE_PASSWORD` | empty | Database password. Pass it here, never inside the URL |
| `spring.datasource.hikari.connection-timeout` | `SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT` | `5000` | Milliseconds to wait for a database connection before a check or the health probe gives up |
| `spring.http.clients.connect-timeout` | `SPRING_HTTP_CLIENTS_CONNECTTIMEOUT` | `5s` | Connect timeout for calls to Keycloak |
| `spring.http.clients.read-timeout` | `SPRING_HTTP_CLIENTS_READTIMEOUT` | `30s` | Read timeout for each call to Keycloak |
| `spring.http.clients.redirects` | `SPRING_HTTP_CLIENTS_REDIRECTS` | `dont-follow` | Redirects from Keycloak are not followed; a 3xx fails the check with a hint about `canarealm.keycloak.url` |
| `server.port` | `SERVER_PORT` | `8190` | HTTP port of the application and of the actuator endpoints |
| `logging.file.name` | `LOGGING_FILE_NAME` | none | Also write the log to this file, for example `/var/log/canarealm/canarealm.log`. Without it Canarealm logs only to the console (see [Logging](#logging)) |
| `logging.level.<logger>` | `LOGGING_LEVEL_<LOGGER>` | `INFO` | Log level, for example `LOGGING_LEVEL_COM_CANAREALM=DEBUG` |
| `spring.profiles.active` | `SPRING_PROFILES_ACTIVE` | none | `local`, together with `SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/`, loads the lab values |
| `canarealm.alerts.*`, `spring.mail.*` | `CANAREALM_ALERTS_*`, `SPRING_MAIL_*` | all off | E-mail, Telegram, Slack, Microsoft Teams and PagerDuty alerts, see [Alerts](#alerts) |
| `canarealm.public-url` | `CANAREALM_PUBLICURL` | empty | The address users reach the web interface at, for example `https://canarealm.example.com`. Adds an "Open problem" button to Telegram, Slack and Teams alerts and a link to PagerDuty alerts, all to `<public-url>/problems/<id>`, and is the base of the Keycloak sign-in redirect |
| `canarealm.metrics.*` | `CANAREALM_METRICS_*` | off | The Prometheus endpoint and its bearer token, see [Metrics](#metrics) |
| `canarealm.ui.*` | `CANAREALM_UI_*` | administrator `admin`, generated password | The web interface: the administrator password, the lockout after wrong passwords, the session lifetime and Keycloak sign-in, see [Web interface](#web-interface) |
| `canarealm.canary.*` | `CANAREALM_CANARY_*` | on with a Pro license | The token canary, see [Token canary](#token-canary) |
| `canarealm.rules.*` | `CANAREALM_RULES_*` | the limits below | Limits of the Pro risk rules, see [Risk rules](#risk-rules) |
| `canarealm.undo.*` | `CANAREALM_UNDO_*` | on with a Pro license, no writer | The Pro guided undo and its writer account, see [Undo](#undo) |
| `canarealm.license.*` | `CANAREALM_LICENSE_*` | no key, refresh off | The Pro license key and the optional license refresh, see [License](#license) |
| `canarealm.problems.accepted` | `CANAREALM_PROBLEMS_ACCEPTED` | empty | Problems to close as accepted, see [Accepting a problem](#accepting-a-problem) |

The canary client in `canarealm.keycloak.canary.*` is the client the token canary logs in with. Its
secret is optional: without a Pro license, and in a build without the Pro module, Canarealm never uses it.
It is needed when the token canary is on, which means a Pro license that includes it and
`canarealm.canary.enabled` not set to `false`. Then a missing secret stops the start (see
[Token canary](#token-canary)). An empty or blank secret counts as not set, and an empty or blank client
id as the default `canarealm-canary`.

`keycloak.yml` sets `url`, `realm` and both secrets to empty strings on purpose. An unconfigured
installation stops at startup instead of talking to some Keycloak by accident: `url`, `realm` and the
reader secret are required. `realm` may stay empty only when `canarealm.keycloak.realms` names the realms;
then the first of them is the first realm.

How to create the reader client in Keycloak is described in
[docs/reader-permissions.md](reader-permissions.md), the canary client in
[docs/canary.md](canary.md#setting-up-the-canary-client-in-keycloak).

`keycloak.yml` also selects the JDK HTTP client (`spring.http.clients.imperative.factory: jdk`), and the
application forces HTTP/1.1 for it. It turns redirects off: a monitor should talk to exactly the
configured address, and a redirect (for example from `http` to `https`, or to a proxy login page) usually
means that `canarealm.keycloak.url` is wrong. These `spring.http.clients.*` settings apply to every HTTP client
the application builds: the Keycloak client for the reader and the token canary, and the client for
Telegram, Slack, Teams and PagerDuty (connect and read timeouts, no redirects).

## Checks at startup

All values are checked once, when the application starts. Startup never connects to Keycloak, so
Canarealm starts and reports healthy even while Keycloak is down. Startup does need the database:
Flyway applies the migrations before the application is ready.

A missing value stops the application with Spring Boot's report, which names each missing property:

```
APPLICATION FAILED TO START

Description:
Binding to target com.canarealm.app.config.KeycloakProperties failed:
    Property: canarealm.keycloak.realm
    Reason: must not be blank
    ...
```

A value that is present but invalid stops it with Canarealm's own report:

```
Description:
Invalid Keycloak configuration (canarealm.keycloak): checkInterval must be at least PT10S, but was PT5S
```

Rules for `url`:

- absolute `http` or `https` URL;
- no user info (`https://user:password@...`), no query, no fragment;
- a host name that Java accepts: letters, digits, `-` and `.`. Host names with `_`, such as Docker service
  names like `my_keycloak`, are rejected because `java.net.URI` and the JDK HTTP client cannot use them;
- the server's base URL, not a realm or issuer URL: a path containing `/realms/` is rejected;
- trailing slashes are removed, and a context path such as `/auth` is kept.

Error messages never contain a client secret, URL credentials or the URL's query. Client ids, realm
names and the host are shown. When the application is ready it logs the effective target without
secrets; the canary client is named only when its secret is set:

```
Canarealm 0.1.0-SNAPSHOT configured for realm 'shop' at http://localhost:8180 (reader client 'canarealm-reader', canary client 'canarealm-canary', check interval PT5M)
```

The settings of the web interface are checked at startup too (`Invalid web interface configuration
(canarealm.ui): ...`), and so is Keycloak sign-in when it is on; see [web-ui.md](web-ui.md).

## Periodic checks

The first check runs `canarealm.scheduler.initial-delay` after startup, then one starts every
`canarealm.keycloak.check-interval` (a fixed rate). With several realms (Pro), each start is a round that
checks every watched realm, one after another unless `canarealm.scheduler.parallel-checks` allows more; a
realm that fails never stops the others (see [realms.md](realms.md#what-happens-per-realm)). Checks never overlap: when a check is still running at
the next start time, that start is skipped and logged (`Check of realm 'shop' skipped: the previous check is
still running`). A failed check
(Keycloak down, wrong secret, missing role) is logged and recorded, and the application keeps running and
stays healthy. What a check reads and stores is described in [snapshots.md](snapshots.md).

The connect and read timeouts apply to each HTTP request, including the token request. A check makes
many requests one after another (one or more per section, client and client scope), so a slow Keycloak
makes a check slow. A check that takes longer than the interval makes the next start be skipped, never two
checks at once. The checks and the e-mail sender are both fixed-rate tasks, so a slow check never delays
an e-mail. `spring.task.scheduling.pool.size` (2, in `scheduler.yml`) is used only when virtual threads are
turned off (`spring.threads.virtual.enabled=false`); with virtual threads, which is the default, every task
run gets its own virtual thread.

Each check writes exactly one log line, `INFO` when it worked and `WARN` when it failed. When a new
snapshot was stored, the line ends with a summary of the change analysis (see
[changes-and-rules.md](changes-and-rules.md#the-check-log-line)). When an earlier analysis is retried or a
problem is accepted at the start of the check, that result comes first; the line is `WARN` when an analysis
failed:

```
Checks of realm 'shop' run every PT15S, the first one PT10S after startup
Check 1 of realm 'shop': changed, first snapshot 1 (hash 2f32a6bb0a16), 1493 ms
Check 2 of realm 'shop': unchanged, snapshot 1 (hash 2f32a6bb0a16), 782 ms
Check 3 of realm 'shop': changed, new snapshot 2 (hash 5edb3c506fa5) after snapshot 1, change 1, 734 ms: 2 change items, admin events read, problems opened 1, resolved 0
Check 5 of realm 'shop': unchanged, snapshot 2 (hash 5edb3c506fa5), 455 ms: change 1 analysed again: 2 change items, admin events read, problems opened 1, resolved 0
Check 7 of realm 'shop': failed, Keycloak is not reachable at http://localhost:8180 (ConnectException) (4 ms)
```

The number after `Check` is the `check_run` id. The hash is the first 12 characters of the SHA-256.
Failure messages never contain a client secret or a token. When Keycloak cannot be reached, the reason in
brackets is the most telling Java exception: `ConnectException` (nothing listens, or the connection was
refused), `UnresolvedAddressException` (unknown host), `HttpConnectTimeoutException` (no answer to the
connection attempt within the connect timeout), `HttpTimeoutException: no answer within
spring.http.clients.read-timeout`, or for example `EOFException` while Keycloak is starting.

## Alerts

Canarealm sends one alert for every problem a risk rule or the token canary opens and one when the
problem is fixed, to every channel that is on. What the rules check is in
[changes-and-rules.md](changes-and-rules.md); what the alerts contain, how they are delivered and how to
try them with the lab is in [alerts.md](alerts.md). All channels are off by default; problems are stored
either way. The defaults are in `alerts.yml`.

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.alerts.mail.enabled` | `CANAREALM_ALERTS_MAIL_ENABLED` | `false` | `true` queues an e-mail per opened and per resolved problem |
| `canarealm.alerts.mail.from` | `CANAREALM_ALERTS_MAIL_FROM` | none, required when enabled | Sender address |
| `canarealm.alerts.mail.to` | `CANAREALM_ALERTS_MAIL_TO` | none, required when enabled | Recipients: a YAML list, or comma-separated in the variable (`secops@example.com,oncall@example.com`) |
| `canarealm.alerts.mail.subject-prefix` | `CANAREALM_ALERTS_MAIL_SUBJECTPREFIX` | `[Canarealm]` | Put in front of every subject; empty for none |
| `canarealm.alerts.sender.interval` | `CANAREALM_ALERTS_SENDER_INTERVAL` | `PT30S` | How often the outbox is sent. At least 1 second |
| `canarealm.alerts.sender.initial-delay` | `CANAREALM_ALERTS_SENDER_INITIALDELAY` | `PT15S` | Time from startup to the first outbox run |
| `canarealm.alerts.sender.batch-size` | `CANAREALM_ALERTS_SENDER_BATCHSIZE` | `20` | Most e-mails per run |
| `canarealm.alerts.sender.max-attempts` | `CANAREALM_ALERTS_SENDER_MAXATTEMPTS` | `10` | Attempts before an e-mail is marked `failed` |
| `canarealm.alerts.sender.first-retry` | `CANAREALM_ALERTS_SENDER_FIRSTRETRY` | `PT30S` | Wait after the first failure; it doubles after each further one |
| `canarealm.alerts.sender.max-retry` | `CANAREALM_ALERTS_SENDER_MAXRETRY` | `PT30M` | Longest wait between two attempts |
| `spring.mail.host` | `SPRING_MAIL_HOST` | none | SMTP server. Required when mail alerts are enabled |
| `spring.mail.port` | `SPRING_MAIL_PORT` | the SMTP default, 25 | SMTP port, for example `587` |
| `spring.mail.username`, `spring.mail.password` | `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | none | SMTP login. The password is removed from every stored or logged error |
| `spring.mail.properties.mail.smtp.starttls.enable` | `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE` | not set | `true` for STARTTLS on port 587. `spring.mail.ssl.enabled=true` for implicit TLS (port 465) |
| `canarealm.problems.accepted` | `CANAREALM_PROBLEMS_ACCEPTED` | empty | Ids of open problems whose change is intended, as a list or comma-separated (`7,12`). See [Accepting a problem](#accepting-a-problem) |

For example:

```bash
export CANAREALM_ALERTS_MAIL_ENABLED=true
export CANAREALM_ALERTS_MAIL_FROM=canarealm@example.com
export CANAREALM_ALERTS_MAIL_TO=secops@example.com,oncall@example.com
export SPRING_MAIL_HOST=smtp.example.com
export SPRING_MAIL_PORT=587
export SPRING_MAIL_USERNAME=canarealm
export SPRING_MAIL_PASSWORD=...
export SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE=true
```

- `alerts.yml` sets SMTP timeouts, because Jakarta Mail has none by default: 5 seconds to connect and 10
  seconds to read and to write (`spring.mail.properties."mail.smtp.connectiontimeout"`, `"mail.smtp.timeout"`
  and `"mail.smtp.writetimeout"`, in milliseconds).
- `alerts.yml` sets `"mail.smtp.sendpartial": true`: when the mail server rejects one recipient, the
  e-mail still goes to the others, counts as sent, and a `WARN` line says how many recipients were
  rejected (without their addresses). An e-mail that reached nobody is retried.
- `alerts.yml` turns Spring Boot's mail health check off (`management.health.mail.enabled: false`). An SMTP
  outage does not make Canarealm unhealthy: the outbox keeps the e-mails and retries them.
- The sender runs only when the scheduler runs (`canarealm.scheduler.enabled`). Startup never connects to
  the mail server.
- Addresses are checked at startup. Mail alerts without `spring.mail.host` stop the application with:

```
Description:
Invalid alert configuration (canarealm.alerts): canarealm.alerts.mail.enabled is true, but no mail server is configured (spring.mail.host is not set)
```

When mail alerts are on, startup logs `Mail alerts are on: the outbox is sent every PT30S to 1 recipient(s)`.
Each sent e-mail logs `Notification 1 (opened of problem 1) was sent by mail`; a failed attempt logs a
`WARN` line with the retry time. Addresses are never logged.

Telegram, Slack, Microsoft Teams and PagerDuty alerts are Canarealm Pro features and need a Canarealm Pro
license. Their settings, the message formats and the delivery rules are in
[alerts.md](alerts.md#telegram-and-slack), [alerts.md](alerts.md#microsoft-teams) and
[alerts.md](alerts.md#pagerduty):

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.alerts.telegram.enabled` | `CANAREALM_ALERTS_TELEGRAM_ENABLED` | `false` | `true` sends every alert to a Telegram chat |
| `canarealm.alerts.telegram.api-url` | `CANAREALM_ALERTS_TELEGRAM_APIURL` | `https://api.telegram.org` | Base URL of the Bot API |
| `canarealm.alerts.telegram.bot-token` | `CANAREALM_ALERTS_TELEGRAM_BOTTOKEN` | none, required when enabled | The bot token; never logged |
| `canarealm.alerts.telegram.chat-id` | `CANAREALM_ALERTS_TELEGRAM_CHATID` | none, required when enabled | Numeric chat id or `@channelname` |
| `canarealm.alerts.telegram.message-thread-id` | `CANAREALM_ALERTS_TELEGRAM_MESSAGETHREADID` | none | Topic id in a forum group |
| `canarealm.alerts.slack.enabled` | `CANAREALM_ALERTS_SLACK_ENABLED` | `false` | `true` sends every alert to a Slack incoming webhook |
| `canarealm.alerts.slack.webhook-url` | `CANAREALM_ALERTS_SLACK_WEBHOOKURL` | none, required when enabled | The webhook URL; it contains a secret and is never logged |
| `canarealm.alerts.teams.enabled` | `CANAREALM_ALERTS_TEAMS_ENABLED` | `false` | `true` posts every alert as a card to a Teams channel through a workflow |
| `canarealm.alerts.teams.webhook-url` | `CANAREALM_ALERTS_TEAMS_WEBHOOKURL` | none, required when enabled | The workflow's webhook URL with its query; it contains a secret and is never logged |
| `canarealm.alerts.pagerduty.enabled` | `CANAREALM_ALERTS_PAGERDUTY_ENABLED` | `false` | `true` triggers a PagerDuty alert per opened problem and resolves it when the problem is closed |
| `canarealm.alerts.pagerduty.routing-key` | `CANAREALM_ALERTS_PAGERDUTY_ROUTINGKEY` | none, required when enabled | The integration key of an Events API v2 integration (32 letters and digits); never logged |
| `canarealm.alerts.pagerduty.events-url` | `CANAREALM_ALERTS_PAGERDUTY_EVENTSURL` | `https://events.pagerduty.com/v2/enqueue` | The Events API address; `https://events.eu.pagerduty.com/v2/enqueue` for EU accounts |
| `canarealm.alerts.pagerduty.source` | `CANAREALM_ALERTS_PAGERDUTY_SOURCE` | the host and port of `canarealm.keycloak.url` | The `source` of the alerts; one line of at most 255 characters |

An invalid value stops the application with a report that names the property, never its value:

```
Description:
Invalid Canarealm Pro configuration (canarealm.alerts.slack): canarealm.alerts.slack.webhook-url must be an absolute http or https URL
```

## Metrics

Prometheus metrics are off by default. With `canarealm.metrics.enabled=true` Canarealm serves them at
`/actuator/prometheus` on the application port, and every scrape needs `Authorization: Bearer <token>`.
The metric list, the scrape configuration and example alert rules are in [metrics.md](metrics.md):

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.metrics.enabled` | `CANAREALM_METRICS_ENABLED` | `false` | `true` serves Prometheus metrics at `/actuator/prometheus` |
| `canarealm.metrics.token` | `CANAREALM_METRICS_TOKEN` | none, required when enabled | The bearer token: 32 to 512 characters of letters, digits and `. _ ~ + / = -`. Never logged |

`actuator.yml` exposes the `prometheus` endpoint and turns the Prometheus registry on only together with
`canarealm.metrics.enabled`. A missing or malformed token, or `management.server.port` or
`management.endpoints.web.path-mapping.prometheus` set while metrics are on, stops the start:

```
Description:
Invalid metrics configuration (canarealm.metrics): canarealm.metrics.token must be set when metrics are enabled (CANAREALM_METRICS_TOKEN)
```

## Web interface

The web interface runs on `server.port` (8190). Every page needs a sign-in; only the sign-in pages, the
static files, the error pages and the health endpoints are open (the list is in
[web-ui.md](web-ui.md#signing-in)). What the pages show, how to make a bcrypt password and how to set up
Keycloak sign-in is in [web-ui.md](web-ui.md). The defaults are in `ui.yml`:

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.ui.admin.username` | `CANAREALM_UI_ADMIN_USERNAME` | `admin` | User name of the administrator account; 1 to 64 letters, digits or `. _ @ -` |
| `canarealm.ui.admin.password` | `CANAREALM_UI_ADMIN_PASSWORD` | empty | `{bcrypt}<hash>` (recommended) or, for a lab, `{noop}<password>` with at least 8 characters. Empty: a random password is made at every start and logged once |
| `canarealm.ui.login.max-failures` | `CANAREALM_UI_LOGIN_MAXFAILURES` | `5` | Wrong passwords for one user name from one address before a lockout; four times as many lock the address. At least 1 |
| `canarealm.ui.login.lockout` | `CANAREALM_UI_LOGIN_LOCKOUT` | `PT1M` | First lockout; it doubles with every further lockout. Positive |
| `canarealm.ui.login.max-lockout` | `CANAREALM_UI_LOGIN_MAXLOCKOUT` | `PT15M` | Longest lockout. Not shorter than `lockout` |
| `canarealm.ui.session.max-lifetime` | `CANAREALM_UI_SESSION_MAXLIFETIME` | `PT12H` | Longest session, however active. Positive |
| `canarealm.ui.oidc.enabled` | `CANAREALM_UI_OIDC_ENABLED` | `false` | Keycloak sign-in (Pro). Without a Canarealm Pro license it stays off |
| `canarealm.ui.oidc.issuer-uri` | `CANAREALM_UI_OIDC_ISSUERURI` | empty | Issuer of the realm the administrators sign in with, for example `https://sso.example.com/realms/staff` |
| `canarealm.ui.oidc.client-id` | `CANAREALM_UI_OIDC_CLIENTID` | `canarealm-ui` | The client in that realm |
| `canarealm.ui.oidc.client-secret` | `CANAREALM_UI_OIDC_CLIENTSECRET` | empty | Its client secret; never shown or logged |
| `canarealm.ui.oidc.required-role` | `CANAREALM_UI_OIDC_REQUIREDROLE` | `canarealm-admin` | The role an account needs |
| `canarealm.ui.oidc.required-role-client` | `CANAREALM_UI_OIDC_REQUIREDROLECLIENT` | empty | Empty: the role is a realm role. A client id: the role is a client role of that client |
| `server.servlet.session.timeout` | `SERVER_SERVLET_SESSION_TIMEOUT` | `30m` | A session ends after this long without a request |
| `server.forward-headers-strategy` | `SERVER_FORWARDHEADERSSTRATEGY` | none | `native` behind a reverse proxy, see [web-ui.md](web-ui.md#behind-a-reverse-proxy) |
| `server.tomcat.remoteip.internal-proxies` | `SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES` | all private and loopback addresses | A regular expression for the address of your reverse proxy |
| `server.address` | `SERVER_ADDRESS` | all interfaces | The one address Canarealm listens on |

`canarealm.public-url` (see [Settings](#settings)) is the base of the Keycloak sign-in redirect,
`<public-url>/login/oauth2/code/keycloak`. Without it the redirect uses the address of the request.
`ui.yml` also names the session cookie `CANAREALM_SESSION` and makes it `HttpOnly` and `SameSite=Lax`.

A wrong value stops the application with a report that names the setting, never a password or secret:

```
Description:
Invalid web interface configuration (canarealm.ui): canarealm.ui.admin.password must start with {bcrypt} (recommended) or {noop}; the value itself is not shown
```

A wrong Keycloak sign-in setting stops it with `Invalid Canarealm Pro configuration (canarealm.ui.oidc): ...`
when the feature is licensed and on.

## Pro features

The token canary, Telegram, Slack, Microsoft Teams and PagerDuty alerts, Keycloak sign-in to the web
interface ([web-ui.md](web-ui.md#keycloak-sign-in-pro)), the nine Pro risk rules
([changes-and-rules.md](changes-and-rules.md#the-pro-rules)), Undo ([undo.md](undo.md)) and watching more
than one realm ([realms.md](realms.md)) are Canarealm Pro features. They need a
Canarealm Pro license. Without one they stay off, whatever their settings say, and the startup log lists
them:

```
Risk rules on: scope-mapping, default-scope-removed, protocol-mapper
Canarealm Pro features are off (no license): token canary (token-canary), Telegram, Slack, Teams and PagerDuty alerts (chat-alerts), sign-in and roles (sso-and-roles), Pro risk rules (pro-rules), guided undo (guided-undo), watching all realms (all-realms)
canarealm.alerts.telegram.enabled is true, but Telegram, Slack, Teams and PagerDuty alerts need a Canarealm Pro license; they stay off
canarealm.rules.lifetimes is set, but the Pro risk rules (pro-rules) need a Canarealm Pro license; they stay off
canarealm.undo.writer.client-id is set, but guided undo (guided-undo) needs a Canarealm Pro license; undo stays off and Canarealm never uses the writer account
More realms are configured (canarealm.keycloak.realms: partners), but watching more than one realm needs a Canarealm Pro license; Canarealm watches only realm 'shop'. The history of the other realms is kept
```

With a license that does not have a feature, the line names the license instead, for example
`canarealm.alerts.teams.enabled is true, but this license does not include Telegram, Slack, Teams and
PagerDuty alerts (chat-alerts); they stay off`.

The rest of Canarealm (snapshots, change items, the free rules, problems, e-mail alerts and the web
interface with the administrator password) works the same with and without a license.

## License

The license key and the optional license refresh. How keys work, what Canarealm checks offline, the
warnings, the grace period, the clock rules and exactly what refresh sends are in
[license.md](license.md).

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.license.key` | `CANAREALM_LICENSE_KEY` | empty | The Canarealm Pro license key, `CRL1.…`. Spaces and line breaks are ignored. Never printed |
| `canarealm.license.file` | `CANAREALM_LICENSE_FILE` | empty | A file that holds the key instead, for example a mounted secret; at most 8 KiB, read again within a minute when it changes. Set this or the key, not both |
| `canarealm.license.refresh.enabled` | `CANAREALM_LICENSE_REFRESH_ENABLED` | `false` | Fetch a newer key or a signed blocked statement from the license service |
| `canarealm.license.refresh.url` | `CANAREALM_LICENSE_REFRESH_URL` | empty | Base URL of the license service; `https`, or `http` for `localhost` only |
| `canarealm.license.refresh.mode` | `CANAREALM_LICENSE_REFRESH_MODE` | `newest-key` | `newest-key` (sends the license id) or `blocked-list` (sends no id) |
| `canarealm.license.refresh.interval` | `CANAREALM_LICENSE_REFRESH_INTERVAL` | `PT24H` | Time between requests, `PT1H` to `P7D` |
| `canarealm.license.refresh.initial-delay` | `CANAREALM_LICENSE_REFRESH_INITIALDELAY` | `PT10M` | Time from startup to the first request, `PT10S` to `PT24H` |
| `canarealm.license.refresh.timeout` | `CANAREALM_LICENSE_REFRESH_TIMEOUT` | `PT10S` | Connect and answer timeout, `PT1S` to `PT60S` |

A license problem never stops the start: a key that is not valid, both settings at once, an unreadable
file or a wrong refresh setting leave the Pro features off (or refresh off) with a clear log line.

A build from the community source has no Pro module. It ignores the Pro settings and says so once at
startup, for each Pro switch that is on:

```
Canarealm Pro features are not part of this build: no Pro module is present, so Pro settings are ignored
canarealm.alerts.telegram.enabled is true, but this build has no Pro module, so the setting has no effect
canarealm.undo.writer.client-id is set, but this build has no Pro module, so Canarealm never uses the writer account
```

## Risk rules

The three free rules always run. With a Canarealm Pro license the nine Pro rules run too (see
[changes-and-rules.md](changes-and-rules.md#the-risk-rules)). Startup logs the rules that run:

```
Risk rules on: scope-mapping, default-scope-removed, protocol-mapper, wildcard-redirect-uri, legacy-grant-enabled, client-made-public, brute-force-off, lifetime-increased, admin-role-granted, password-or-otp-weakened, ssl-not-required, identity-provider (lifetime limits: access token 1 hour, SSO session idle 2 hours and max 1 day, remember me idle 7 days and max 30 days, offline session idle 60 days and max 180 days)
```

The Pro rule `lifetime-increased` reports a token or session lifetime that goes up and ends above its
limit. The limits are in `rules.yml`, as ISO-8601 (`PT1H`, `P7D`) or short form (`1h`, `7d`):

| Property | Environment variable | Default | Applies to |
|---|---|---|---|
| `canarealm.rules.lifetimes.access-token` | `CANAREALM_RULES_LIFETIMES_ACCESSTOKEN` | `PT1H` | Access Token Lifespan, the one for the implicit flow, and a client's own Access Token Lifespan |
| `canarealm.rules.lifetimes.sso-session-idle` | `CANAREALM_RULES_LIFETIMES_SSOSESSIONIDLE` | `PT2H` | SSO Session Idle |
| `canarealm.rules.lifetimes.sso-session-max` | `CANAREALM_RULES_LIFETIMES_SSOSESSIONMAX` | `P1D` | SSO Session Max |
| `canarealm.rules.lifetimes.remember-me-idle` | `CANAREALM_RULES_LIFETIMES_REMEMBERMEIDLE` | `P7D` | SSO Session Idle Remember Me, while Remember Me is on |
| `canarealm.rules.lifetimes.remember-me-max` | `CANAREALM_RULES_LIFETIMES_REMEMBERMEMAX` | `P30D` | SSO Session Max Remember Me, while Remember Me is on |
| `canarealm.rules.lifetimes.offline-session-idle` | `CANAREALM_RULES_LIFETIMES_OFFLINESESSIONIDLE` | `P60D` | Offline Session Idle |
| `canarealm.rules.lifetimes.offline-session-max` | `CANAREALM_RULES_LIFETIMES_OFFLINESESSIONMAX` | `P180D` | Offline Session Max; turning Offline Session Max Limited off counts as no limit |

The defaults are well above Keycloak's own defaults (5 minutes, 30 minutes, 10 hours and 30 days), so a
realm with Keycloak's settings opens nothing. The access token limit matches the token canary's
`canarealm.canary.expect.max-lifetime`.

Checks at startup, with a license only:

- Every limit is at least `PT1M` and at most 3650 days.
- Each idle limit is at most its max limit (SSO session, remember me, offline session).

A wrong value stops the start:

```
Invalid Canarealm Pro configuration (canarealm.rules): canarealm.rules.lifetimes.sso-session-idle (PT10H) must not be longer than canarealm.rules.lifetimes.sso-session-max (PT8H)
```

A value that is not a duration at all (`CANAREALM_RULES_LIFETIMES_ACCESSTOKEN=soon`) stops the start with
and without a license, like every other setting. The rules and their limits are read at startup; a
change needs a restart, and later checks use the new limits for new problems. A problem that is open keeps
the limit it was opened with. The settings page lists the rules and the limits.

## Token canary

The token canary logs in as `canarealm.keycloak.canary.client-id`, verifies the token and checks its
roles, audiences and claims. How to set up its client in Keycloak, how it works, its outcomes and its
alerts are in [canary.md](canary.md). The defaults are in `canary.yml`:

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.canary.enabled` | `CANAREALM_CANARY_ENABLED` | `true` | `false` turns the canary off, also with a license; then no canary client is needed |
| `canarealm.canary.interval` | `CANAREALM_CANARY_INTERVAL` | `PT5M` | Time between two scheduled runs; the canary also runs after every stored change. At least 10 seconds |
| `canarealm.canary.initial-delay` | `CANAREALM_CANARY_INITIALDELAY` | `PT30S` | Time from startup to the first run |
| `canarealm.canary.errors-before-warning` | `CANAREALM_CANARY_ERRORSBEFOREWARNING` | `3` | Runs in a row ending in `error` before a WARNING problem opens |
| `canarealm.canary.keys-cache` | `CANAREALM_CANARY_KEYSCACHE` | `PT10M` | How long the realm's key set is cached |
| `canarealm.canary.algorithms` | `CANAREALM_CANARY_ALGORITHMS` | RS, PS and ES with 256, 384 and 512 | Accepted signature algorithms |
| `canarealm.canary.expect.realm-access` | `CANAREALM_CANARY_EXPECT_REALMACCESS` | `true` | The token must have `realm_access` |
| `canarealm.canary.expect.realm-roles` | `CANAREALM_CANARY_EXPECT_REALMROLES` | empty | Realm roles the token must carry |
| `canarealm.canary.expect.client-roles` | `CANAREALM_CANARY_EXPECT_CLIENTROLES_0_CLIENT`, `..._0_ROLE` | empty | Client roles the token must carry, as `client` and `role` pairs |
| `canarealm.canary.expect.audience` | `CANAREALM_CANARY_EXPECT_AUDIENCE` | empty | Values that must be in `aud` |
| `canarealm.canary.expect.claims` | `CANAREALM_CANARY_EXPECT_CLAIMS_0_NAME`, `..._0_VALUE` | empty | Claims that must exist, and equal the value when one is given (`scope` is compared as a set of words) |
| `canarealm.canary.expect.max-lifetime` | `CANAREALM_CANARY_EXPECT_MAXLIFETIME` | `PT1H` | Longest allowed token lifetime; set it a little above the lifespan the realm really uses |
| `canarealm.canary.expect.issuer` | `CANAREALM_CANARY_EXPECT_ISSUER` | empty | The issuer to expect when Keycloak has a fixed public hostname; otherwise `<url>/realms/<realm>` |

While the canary is on, `canarealm.keycloak.canary.client-secret` must be set. Without it the start
stops with:

```
Description:
Invalid Canarealm Pro configuration (canarealm.keycloak.canary): canarealm.keycloak.canary.client-secret must be set when the token canary is on (CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET): create the canary client 'canarealm-canary' as described in docs/canary.md and set its secret, or turn the canary off with canarealm.canary.enabled=false (CANAREALM_CANARY_ENABLED=false)
```

With `canarealm.canary.enabled=false` and a license that includes the canary, startup logs
`Token canary is off (canarealm.canary.enabled=false); no canary client is needed` instead.

With a license, startup logs the schedule and the expectations, and every run logs one line:

```
Token canary of client 'canarealm-canary' runs every PT5M, the first one PT30S after startup, and after every stored change; it expects realm_access, realm role canarealm-canary-role, client role shop-api/orders:read, audience shop-api, lifetime at most PT10M
Canary 3 of client 'canarealm-canary' (after-change): failed, 4 expectations not met: realm_access is missing from the token; ...; audience 'shop-api' is missing from the token, 385 ms; problem 2 opened (DANGER); likely cause: Role SALES_MANAGER was added to client scope 'roles' (change 1 at <time> UTC, problem 1) (after an extra check of the realm)
```

### Accepting a problem

Some changes are intended: a mapper changed on purpose, a scope removed from a service client on purpose.
Their problems would stay open until the change is undone. The usual way to accept such a problem is the
**Accept…** button on its page in the web interface, with a reason (see
[web-ui.md](web-ui.md#accepting-a-problem)). Without the web interface, add its id to
`canarealm.problems.accepted` (the id is in the footer of every alert, `problem 7`) and restart Canarealm:

```bash
export CANAREALM_PROBLEMS_ACCEPTED=7,12
```

At the start of the next check the listed problems that are still open are closed as `accepted`, without a
"fixed" e-mail, and the check log line says `problems accepted and closed: [7, 12]`. The current state
becomes the accepted one: a later change of the same subject opens a new problem with a new id, which is
not on the list. Ids of problems that are already closed are ignored, so the list can stay as it is. The
problem page then says "accepted through the setting canarealm.problems.accepted".

## Undo

Undo puts back what a stored change did, after a preview and a confirmation; it is described in
[undo.md](undo.md). It needs a Canarealm Pro license and a writer account, a second Keycloak client that
is never the reader. The defaults are in `undo.yml`:

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.undo.enabled` | `CANAREALM_UNDO_ENABLED` | `true` | `false` turns Undo off, also with a license: no Undo pages or actions, and the writer is never used |
| `canarealm.undo.writer.realm` | `CANAREALM_UNDO_WRITER_REALM` | the watched realm | Realm of the writer client. A client in the `master` realm is recommended, see [undo.md](undo.md#the-writer-account) |
| `canarealm.undo.writer.client-id` | `CANAREALM_UNDO_WRITER_CLIENTID` | empty | The writer client. Empty means no writer: the Undo pages only show what an undo would do and what to set up |
| `canarealm.undo.writer.client-secret` | `CANAREALM_UNDO_WRITER_CLIENTSECRET` | empty | Its secret. Never logged; the settings page shows only "Set (hidden)" |
| `canarealm.undo.writer.admin-roles` | `CANAREALM_UNDO_WRITER_ADMINROLES` | empty | `realm-management` roles that the writer holds besides `manage-clients`, `manage-realm` and `manage-identity-providers`, comma-separated (for example `manage-users`). Removing such a role from a composite role needs a writer that holds it; Undo plans that step only for the roles listed here, and lists it as "Not undoable here" otherwise. `realm-admin` is always done by hand |
| `canarealm.undo.allow-http` | `CANAREALM_UNDO_ALLOWHTTP` | `false` | When `canarealm.keycloak.url` is plain `http` and not this host, Undo stays off, because the writer's secret and token would cross the network unencrypted. `true` allows it; use it only for a network you trust |

The writer signs in at `<canarealm.keycloak.url>/realms/<writer realm>/protocol/openid-connect/token` and
writes to the watched realm at the same URL; it has no URL setting of its own. Startup never connects to
Keycloak.

Checks at startup, with a license and Undo on; a wrong value stops the start:

```
Invalid Canarealm Pro configuration (canarealm.undo.writer): canarealm.undo.writer.client-id must not be the reader's client (canarealm-reader): the reader stays read-only, so Undo needs a client of its own
```

The other refusals: the writer is the token canary's client, the secret is missing
(`canarealm.undo.writer.client-secret is not set`), a secret without a client id, the secret is the
reader's or the canary's, and values with spaces at the start or end.

Startup logs which way Undo is:

```
Undo is on: Canarealm writes to realm shop as client 'canarealm-writer' of realm master, only after a confirmed undo
Undo is off: no writer account (canarealm.undo.writer.client-id is not set); the Undo pages explain what is needed
Undo is off: the Keycloak URL is plain http, not https (http://sso.internal:8080). Canarealm sends the writer's secret and token only over https or to a Keycloak on this host; use https, or set canarealm.undo.allow-http=true for a trusted network
Undo is off (canarealm.undo.enabled is false); Canarealm never uses the writer account
```

The settings page has an Undo section when a license includes Undo: whether Undo is on or why it is off,
the writer client, its realm, its secret as "Set (hidden)" or "Not set", and where Undo writes. It does not
list `admin-roles` and `allow-http`; the startup log and the preview show their effect.

## Storage

### H2 (default)

By default Canarealm keeps its data in an H2 database file, `canarealm.mv.db`, in `canarealm.data-dir`
(`./data`, relative to the working directory). Set `CANAREALM_DATA_DIR` to move it. A relative value is
turned into an absolute path at startup, and H2 creates the folder. The image sets it to `/data`, which is
a volume (see [Running the image](#running-the-image)). The repository's `.gitignore` ignores every `data/` folder. With `./gradlew :canarealm-app:bootRun`
the working directory is `canarealm-app/`, so the file ends up in `canarealm-app/data/`.

The file is locked while the application runs, so only one Canarealm can use a data folder at a time.

### PostgreSQL

PostgreSQL works through the standard Spring variables:

```bash
export SPRING_DATASOURCE_URL=jdbc:postgresql://db.example.com:5432/canarealm
export SPRING_DATASOURCE_USERNAME=canarealm
export SPRING_DATASOURCE_PASSWORD=...
```

The database must exist, and the user must be allowed to create tables in it. When
`SPRING_DATASOURCE_URL` is set, `canarealm.data-dir` is not used. Use one Canarealm per database: two
instances on the same database are not stopped by a lock and could store the same snapshot and change
twice.

Flyway creates the tables on the first start (`db/migration/V1__snapshots.sql`,
`V2__changes_problems_alerts.sql`, `V3__token_canary.sql` and `V4__problem_acceptance.sql`, the same SQL
for H2 and PostgreSQL). Flyway
logs the database URL at startup, so never put a password into the URL. The tables are described in
[snapshots.md](snapshots.md#storage).

Every start with H2 logs one harmless Flyway `WARN`: "Using H2 2.5.252 which is newer than the version
Flyway has been verified with". The migrations were tested on H2 2.5.252 and on PostgreSQL 17.12.

### When the database is down

Startup needs the database, because Flyway runs before the application is ready. If the database goes
away while Canarealm runs, the checks cannot be recorded. Each one waits up to
`spring.datasource.hikari.connection-timeout` (5 seconds) and then logs one `WARN` line such as
`Check - of realm 'shop': failed, the check could not be recorded: Failed to obtain JDBC Connection`.
`/actuator/health` answers `{"status":"DOWN"}` with HTTP 503 after the same 5 seconds, while liveness and
readiness stay UP. When the database is back, the next check is recorded again without a restart. This
was measured with PostgreSQL 17.12. Hikari and Spring Boot also log a few `WARN` lines with a stack trace
of their own when the connection breaks.

### Looking into the H2 file

Stop Canarealm first: H2 locks the file while the application runs. The H2 jar is inside the application
jar, so take it from there, then use the H2 shell. From the repository root, for the default data folder
`./data`:

```bash
unzip -o -j canarealm-app/build/libs/canarealm-app-0.1.0-SNAPSHOT.jar 'BOOT-INF/lib/h2-*.jar' -d build/h2
H2_URL="jdbc:h2:file:$PWD/data/canarealm;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE"
h2() { java -cp 'build/h2/*' org.h2.tools.Shell -url "$H2_URL" -user sa -password "" -sql "$1"; }

h2 "SELECT id, outcome, snapshot_id, error_message FROM check_run ORDER BY id"
h2 "SELECT id, captured_at, LEFT(hash, 12) AS hash, LENGTH(content) AS chars FROM snapshot ORDER BY id"
h2 "SELECT id, previous_snapshot_id, new_snapshot_id, detected_at, admin_events, analysis_attempts, analysis_error FROM change ORDER BY id"
h2 "SELECT change_id, seq, item_path, who_status, sentence FROM change_item ORDER BY change_id, seq"
h2 "SELECT change_id, operation_type, resource_type, resource_path, auth_client_id FROM change_event ORDER BY id"
h2 "SELECT id, rule_id, subject_key, severity, state, resolution, opened_change_id, resolved_change_id, resolved_reason FROM problem ORDER BY id"
h2 "SELECT id, problem_id, kind, channel, status, attempts, last_error, subject FROM notification ORDER BY id"
h2 "SELECT id, trigger_kind, outcome, error_kind, likely_change_id FROM canary_run ORDER BY id"
h2 "SELECT canary_run_id, seq, sentence FROM canary_failure ORDER BY canary_run_id, seq"
```

A query with a single column prints the whole value on the second line, so one snapshot can be shown
with `jq`, and two snapshots can be compared with `diff`. Run the queries one after another, not in
parallel, because the file allows only one open connection:

```bash
snapshot() { h2 "SELECT content FROM snapshot WHERE id = $1" | sed -n 2p | jq .; }
snapshot 2 | jq '.clientScopes.roles.scopeMappings'
snapshot 1 > /tmp/snapshot-1.json && snapshot 2 > /tmp/snapshot-2.json && diff /tmp/snapshot-1.json /tmp/snapshot-2.json
```

For PostgreSQL, use `psql` with the same SQL. While Canarealm runs, the web interface shows the same
comparison on the page of each change, side by side, and offers it as a diff file (see
[web-ui.md](web-ui.md#a-change-changesid)).

## Health and info

The actuator endpoints use the application port (8190 by default). Only two endpoints are exposed, plus
`prometheus` when metrics are on. The health endpoints are open, for container health checks;
`/actuator/info` needs a sign-in to the web interface, like every page (see
[web-ui.md](web-ui.md#signing-in)). `/actuator/prometheus` has its own rule: 404 while metrics are off, and
the bearer token instead of a sign-in when they are on (see [metrics.md](metrics.md#how-the-endpoint-is-protected)):

| Endpoint | Answer |
|---|---|
| `/actuator/health` | `{"groups":["liveness","readiness"],"status":"UP"}` |
| `/actuator/health/liveness`, `/actuator/health/readiness` | `{"status":"UP"}` |
| `/actuator/info` | build info (artifact, group, name and version, no build time) and git info (branch, short commit id, commit time) |

Spring Boot 4 enables the liveness and readiness probes by default, which is why the health body lists
the two groups. The overall `/actuator/health` also includes the database check, so it answers DOWN
(503) while the database cannot be reached. The mail server is not part of health (see [Alerts](#alerts)).
Keycloak is not part of health: a Keycloak outage shows up
as failed checks, not as a DOWN application. A `realms` component lists the watched realms with their
access state and last check, and is always UP; a realm Canarealm cannot read never makes it DOWN. Health
details are never shown (`show-details: never`), so callers see only the status; if you turn details on,
use `when-authorized`, because the health endpoints are open.
Check the `status` field, for example `jq -e '.status == "UP"'`, rather than comparing the whole body. All other actuator endpoints,
such as `env`, `configprops`, `beans` and `heapdump`, send an anonymous caller to the sign-in page and
answer 404 after a sign-in.

## Logging

Canarealm uses Logback, the Spring Boot default, with Boot's own Logback setup. There is no
`logback-spring.xml`; `logging.yml` only sets `logging.*` properties. `logging.level.*`, `logging.file.*`
and `logging.logback.rollingpolicy.*` work as usual, for example `LOGGING_LEVEL_COM_CANAREALM=DEBUG`.
Properties that only change Boot's default pattern (`logging.pattern.dateformat`, `logging.pattern.level`,
`logging.pattern.correlation`, `logging.exception-conversion-word`, `logging.include-application-name`)
have no effect, because `logging.yml` sets the whole pattern.

Each line has this layout:

```
(INFO) (2026-12-20 15:42:15.644) (scheduling-1) (CheckRunner:46) Check 1 of realm 'shop': changed, first snapshot 1 (hash 2f32a6bb0a16), 1493 ms
(WARN) (2026-12-20 15:47:16.102) (scheduling-1) (CheckRunner:54) Check 2 of realm 'shop': failed, Keycloak is not reachable at http://localhost:8180 (ConnectException) (59 ms)
(INFO) (2026-12-20 15:52:16.230) (tomcat-handler-3) (SomeController:27) (4bf92f3577b34da6a3ce929d0e0e4736,00f067aa0ba902b7) a line logged while a trace is active
```

| Part | Pattern | Meaning |
|---|---|---|
| `(INFO)` | `%clr(\(%level\))` | Level. On a terminal: `ERROR` red, `WARN` yellow, everything else green |
| `(2026-12-20 15:42:15.644)` | `\(%d{yyyy-MM-dd HH:mm:ss.SSS}\)` | Local time of the JVM, in milliseconds |
| `(scheduling-1)` | `\(%t\)` | Thread |
| `(CheckRunner:46)` | `\(%logger{0}:%L\)` | Class name without the package, and the line number |
| `(traceId,spanId)` | `%replace(...)` | Only when the MDC has `traceId` or `spanId` (magenta on a terminal) |
| message | `%m%n%wEx` | The message; a stack trace follows on the next lines |

The complete patterns are `logging.pattern.console` and `logging.pattern.file` in
`canarealm-app/src/main/resources/logging.yml`. Set either property to change the layout.

- In Logback patterns `(` and `)` group parts of the pattern, so literal brackets are written `\(` and
  `\)`.
- `%logger{0}` is the class name alone. `%logger{1}` would abbreviate the packages instead
  (`c.c.a.c.CheckRunner`).
- `%L` needs the caller's stack frame for every line. That costs a little time, which does not matter at
  Canarealm's log volume.
- Canarealm has no tracing yet. The `(traceId,spanId)` part therefore stays empty and is left out of the
  line, together with its space. When tracing is added later and puts `traceId` and `spanId` into the
  MDC, the part appears without a change to the pattern.
- Colours follow Spring Boot's ANSI detection (`spring.output.ansi.enabled`, default `detect`): a
  terminal gets colours, `docker logs`, a pipe and a file get plain text. With
  `./gradlew :canarealm-app:bootRun` the output goes through Gradle and is not a terminal, so it is plain
  too. Set `SPRING_OUTPUT_ANSI_ENABLED=always` to get colours there.

### Log file

By default Canarealm logs only to the console (stdout), which suits containers. To also write a file,
set `logging.file.name`:

```bash
LOGGING_FILE_NAME=/var/log/canarealm/canarealm.log java -jar canarealm-app-0.1.0-SNAPSHOT.jar
```

The file uses the same layout without colours (`logging.pattern.file`). It is rolled by Spring Boot's
rolling policy:

| Property | Value | Meaning |
|---|---|---|
| `logging.logback.rollingpolicy.max-file-size` | `10MB` | A file is rolled when it reaches 10 MB |
| `logging.logback.rollingpolicy.file-name-pattern` | Boot's default, `${LOG_FILE}.%d{yyyy-MM-dd}.%i.gz` | Rolled files are compressed with gzip, for example `canarealm.log.2026-12-20.0.gz` |
| `logging.logback.rollingpolicy.max-history` | `30` | Rolled files are kept for 30 days |
| `logging.logback.rollingpolicy.total-size-cap` | `500MB` | Older rolled files are deleted when all of them together pass 500 MB |

Each of them can be changed like any other setting, for example
`LOGGING_LOGBACK_ROLLINGPOLICY_MAXHISTORY=7`. In the repository, `logs/`, `*.log` and rolled `*.log.*`
files are ignored by git.

## Banner and build info

At startup Canarealm prints a banner (`banner.txt`) with its version and the git commit it was built
from:

```
                                       _
   ___ __ _ _ __   __ _ _ __ ___  __ _| |_ __ ___
  / __/ _` | '_ \ / _` | '__/ _ \/ _` | | '_ ` _ \
 | (_| (_| | | | | (_| | | |  __/ (_| | | | | | | |
  \___\__,_|_| |_|\__,_|_|  \___|\__,_|_|_| |_| |_|
canarealm-app 0.1.0-SNAPSHOT
Powered by Spring Boot 4.2.1
Version: 0.1.0-SNAPSHOT, Commit id: 1a2b3c4, Commit time: 2026-12-20T10:30:00+0000
```

Nothing in the banner is replaced at build time. The values come from two files that the build puts into
the jar, and that `application.yml` imports at runtime with `optional:`, so a missing file only leaves
its values empty:

| File | Written by | Used for |
|---|---|---|
| `META-INF/build-info.properties` | Spring Boot's `bootBuildInfo` task | `build.version` in the banner, `spring.application.version`, the `build` part of `/actuator/info` |
| `git.properties` | the `com.gorylenko.gradle-git-properties` plugin | `git.commit.id.abbrev` and `git.commit.time` in the banner, the `git` part of `/actuator/info` |

- `${application.title}` comes from the jar manifest (`Implementation-Title`), so it is empty with
  `./gradlew :canarealm-app:bootRun`, which runs from class folders. The two versions come from the build
  info and are filled in both cases.
- `git.properties` holds only the branch, the full and short commit id, the commit time and whether the
  working tree had uncommitted changes (`git.dirty`). The commit time is written in UTC, so the same
  commit gives the same file on every machine. A build from a repository without any commit leaves the
  commit values empty, and `/actuator/info` then shows `"git":{"commit":{"id":""}}`. A build without a
  `.git` folder has no `git.properties` at all.
- `/actuator/info` shows Spring Boot's short git form (branch, short commit id, commit time), for
  example `{"git":{"branch":"main","commit":{"id":"1a2b3c4","time":"2026-12-20T10:30:00Z"}},"build":{...}}`.
- The banner goes to the console only, never into the log file. `SPRING_MAIN_BANNERMODE=off` turns it
  off.

## Running the image

The image `ghcr.io/iamtechavi/canarealm:<version>` runs the same application as the jar. The ready-made
Compose files and the Helm chart are described in [install.md](install.md) and
[kubernetes.md](kubernetes.md). What the image sets:

| What | Value |
|---|---|
| Platforms | `linux/amd64` and `linux/arm64` |
| Base | a distroless Java 25 runtime: no shell, no package manager, no `curl` |
| User | `65532:65532`, not root |
| Port | `8190` (`server.port`) |
| Data | `CANAREALM_DATA_DIR=/data`; `/data` is a volume and writable for every user id |
| Java options | `JDK_JAVA_OPTIONS=-XX:MaxRAMPercentage=50 -XX:+ExitOnOutOfMemoryError` |
| Licenses | `/licenses`: `LICENSE.md`, `NOTICE`, `LICENSE-Apache-2.0.txt` and, in the official image, `LICENSE-Canarealm-Commercial.txt` |
| Labels | the OCI labels `title`, `description`, `source`, `version`, `revision` (the git commit), `created` (the commit time), `licenses`, `base.name` and `base.digest` (the pinned base image) |

- **Read-only root filesystem.** Canarealm writes only to `/data` and to `/tmp` (Tomcat's work folder and
  the JVM). Run it with a read-only root and a small `tmpfs` on `/tmp`, for example
  `--read-only --tmpfs /tmp:rw,noexec,nosuid,size=64m`.
- **Memory.** Java takes half of the container's memory limit as heap and needs about 210 MB more for
  itself. 768 MB is the default limit of the examples; less than 512 MB is not recommended. A
  `JDK_JAVA_OPTIONS` variable replaces the image's value, so repeat `-XX:+ExitOnOutOfMemoryError` when
  you set your own. Java then prints `NOTE: Picked up JDK_JAVA_OPTIONS: ...` at the start, which is
  normal.
- **Health check.** The image has no shell and no `curl`, so it brings a small probe of its own. It
  calls `http://<SERVER_ADDRESS>:<SERVER_PORT><path>`: the address is `127.0.0.1` when `SERVER_ADDRESS`
  is not set (`0.0.0.0` and `::` become the loopback address too), the port is 8190 when `SERVER_PORT`
  is not set, and the path starts with `/` and is `/actuator/health` by default. It follows no redirect,
  waits at most 5 seconds, and exits with 0 only for HTTP 200 with `"status":"UP"`. The image sets no
  `HEALTHCHECK` itself; the Compose file uses:

  ```
  java -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -XX:-UsePerfData -Xmx16m -cp /app/classes com.canarealm.app.probe.HealthProbe /actuator/health
  ```

  In Kubernetes, use plain `httpGet` probes on `/actuator/health/liveness` and
  `/actuator/health/readiness` instead.
- **Forwarded headers.** The image does not set `SERVER_FORWARDHEADERSSTRATEGY`. Set it to `native` only
  behind a reverse proxy (see [web-ui.md](web-ui.md#behind-a-reverse-proxy)).
- **Environment files.** Docker Compose's `env_file` removes the quotes around a value, so a `{bcrypt}`
  hash in single quotes stays intact. `docker run --env-file` keeps the quotes as part of the value; there,
  write the value without quotes.
- **A configuration file.** Mount a folder with an `application.yml` and set
  `SPRING_CONFIG_ADDITIONAL_LOCATION=file:/config/`.

A plain `docker run`, for a quick try:

```bash
docker run -d --name canarealm --read-only --tmpfs /tmp:rw,noexec,nosuid,size=64m \
  --memory 768m --cap-drop ALL --security-opt no-new-privileges:true \
  -p 127.0.0.1:8190:8190 -v canarealm-data:/data \
  -e CANAREALM_KEYCLOAK_URL=https://sso.example.com -e CANAREALM_KEYCLOAK_REALM=my-realm \
  -e CANAREALM_KEYCLOAK_READER_CLIENTSECRET \
  ghcr.io/iamtechavi/canarealm:0.1.0
```

The `-e` option without a value passes the secret from an exported variable of your shell, so it is not
on the command line. Without `CANAREALM_UI_ADMIN_PASSWORD`, the password is generated and written to
`docker logs canarealm` once.

## The lab profile `local`

`docker/keycloak/canarealm/application-local.yml` holds the lab values: `http://localhost:8180`, realm `shop`, the two public lab
secrets that are also in the lab's realm file, the token canary expectations of the lab client
(`canarealm-canary-role`, `shop-api`/`orders:read`, audience `shop-api`, lifetime at most `PT10M`),
mail alerts to the lab's Mailpit (`localhost:1025`, from `canarealm@lab.local` to `secops@lab.local`), the
lab administrator password of the web interface (`{noop}canarealm-admin-lab-password`) and Keycloak
sign-in through the lab realm `staff` (`http://localhost:8180/realms/staff`, client `canarealm-ui`, role
`canarealm-admin`), which needs a Pro license to take effect. It does not turn on Telegram, Slack or a
license.

- It is not in the jar or the image, so no lab secret ships with Canarealm. A build check
  (`verifyNoLabValuesInJar`) refuses a jar that contains it or one of its values.
- From the repository root, `java -jar` loads it with
  `SPRING_PROFILES_ACTIVE=local SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/`. The
  location must end with `/`, and a wrong folder stops the start.
- `SPRING_PROFILES_ACTIVE=local ./gradlew :canarealm-app:bootRun` adds the folder by itself.
- The integration tests copy the file onto their class path, so `@ActiveProfiles("local")` works there.
- Every page shows a lab warning while the profile is active. Never use this profile against a real
  Keycloak.
