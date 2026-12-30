# Development

## Toolchain

- Gradle 9.9.4 through the wrapper. Its distribution SHA-256 is pinned in
  `gradle/wrapper/gradle-wrapper.properties`.
- Java comes from `javaVersion=25` in `gradle.properties`. The convention plugin uses it for both the
  toolchain and `--release`, so there is no second place to update.
- The build cache, parallel execution and the configuration cache are enabled in `gradle.properties`.

## Build logic

`build-logic/` is an included build with the convention plugin `canarealm.java-conventions`, applied by
every module, and `canarealm.integration-tests`, applied by the modules with integration tests. It sets up:

- the Java toolchain, UTF-8 sources and `-parameters`, which keeps constructor and method parameter names
  for Spring's record binding and for readable stack traces;
- JUnit Jupiter and AssertJ for every test suite, including `integrationTest`, and test logging with full
  exception output;
- `Implementation-Title` and `Implementation-Version` in every jar manifest, plus the module's `LICENSE`
  and the repository `NOTICE` in `META-INF/`.

Module build files should not repeat any of this.

The version catalog `gradle/libs.versions.toml` is imported automatically as `libs`. Do not declare it
again in `settings.gradle.kts`, because Gradle fails if `from(...)` is called twice.

## Tasks

| Command | What it runs |
|---|---|
| `./gradlew test` | Unit tests of all modules (no Docker needed) |
| `./gradlew integrationTest` | Integration tests of the application and of every extension module in the build (needs Docker) |
| `./gradlew check` | Both of the above |
| `./gradlew build` | `check` plus all jars, including the executable `canarealm-app/build/libs/canarealm-app-<version>.jar` |
| `SPRING_PROFILES_ACTIVE=local ./gradlew :canarealm-app:bootRun` | Runs the application against the lab (stop it with Ctrl+C); `bootRun` adds the lab folder `docker/keycloak/canarealm/` to `SPRING_CONFIG_ADDITIONAL_LOCATION` |
| `./gradlew :canarealm-app:bootJar` | Builds only the executable jar, without running any test |
| `./gradlew :canarealm-app:jibDockerBuild` | Builds the image for this machine's CPU type into the local Docker, as `canarealm-community:<version>` from the community source (see [Container image](#container-image)) |
| `./gradlew :canarealm-app:jib` | Builds the image for both platforms and pushes it; refuses development versions (see [Container image](#container-image)) |
| `./gradlew -q :canarealm-app:printVersion` | Prints the project version, or the one given with `-Pversion=X.Y.Z` |
| `./gradlew checkPublicDocs` | One of the hygiene checks; all of them run in `check` (see [Hygiene checks](#hygiene-checks)) |

## Extension modules

`settings.gradle.kts` includes `canarealm-core`, `canarealm-app` and every other top-level folder named
`canarealm-*` that has a `build.gradle.kts`. A module that ships
`src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` is an
extension module: `canarealm-app` adds it to its run-time class path (`bootJar`, `bootRun` and Jib) through
the configuration `extensionModules`, but never to its own tests. So the app's tests are the same in
every build, and the app's source never names a module.

The community source has no extension module and builds the free edition. The official build adds the
closed Pro module, which registers its beans through Spring Boot auto-configuration. When no such module
is present, `edition.EditionAutoConfiguration` supplies the defaults: a `ProStatus` that says the Pro
features are not in this build, and one startup log line.

An extension module uses the app as a provided dependency (never packaged with it), the app's test
fixtures in `canarealm-app/src/testFixtures/java` (`H2TestDatabase`, `MutableClock`, `ShopRealm`,
`KeycloakTestImage`, `KeycloakAdmin`, `Browser`, `UiFixtures`, `ChatStandIn`) and the plugin
`canarealm.integration-tests`.

## Tests

- Unit tests live in `src/test/java` and are named `*Test`. They do not start a Spring context and do
  not need Docker. The storage tests use an in-memory H2 database with the real Flyway migrations.
- The core tests for the diff, the sentences, the rules, the problem tracker, the event matcher and the
  analyzer use a measured lab snapshot as fixture
  (`canarealm-core/src/testFixtures/resources/com/canarealm/core/lab/pristine.json`, the pristine `shop` realm)
  and derive the other lab states from it in `LabSamples`, which lives in the core test fixtures so that the
  rule tests of other modules use the same documents. `LabSamplesTest` checks that each derived document
  has the hash that was measured in the lab for that state, so the fixtures are exact. `admin-events.json`
  holds measured admin events of the same lab steps without their `representation`, and
  `resource-ids.json` the lab's ids of clients, client scopes and mappers.
  The core test classes for this part are `CanonicalDiffTest`, `RenamesTest`, `ChangeDescriberTest`,
  `AdminEventReaderTest`, `EventMatcherTest`, `WhoLineTest`, `ScopeMappingRuleTest`,
  `DefaultScopeRemovedRuleTest`, `ProtocolMapperRuleTest`, `ProblemTrackerTest`, `RetryPolicyTest`,
  `ChangeAnalyzerTest` and `CanonicalLayoutTest`. `InMemoryAnalysisStore` is the analysis store fake.
- `check.AlertPipelineTest` (app) runs the whole chain without Spring or Docker: recorder, analyzer, the
  JDBC stores on H2, the outbox sender and an in-JVM SMTP server (GreenMail). It covers baseline, incident,
  unchanged checks, fix, a second incident, an SMTP outage with a later retry, admin events turned off, and
  a failed analysis that is retried at the next check and still sends its alert. It decodes the e-mails
  before it checks them, because long bodies are sent quoted-printable.
- The other alert unit tests: `alert.MailNotifierTest` (one plain-text message for all recipients, the
  subject prefix, partial delivery), `alert.OutboxSenderTest` (the doubling retry delay, giving up, no
  overlapping runs, a sent mail that cannot be marked), `alert.AlertPropertiesTest` (defaults, address and
  sender checks), `storage.JdbcNotificationOutboxTest` (due order with the alert before its "fixed" e-mail,
  retries, batch size), `storage.JdbcAnalysisStoreTest` (resource index, failed analyses, accepted
  problems, one open problem per subject) and `storage.JdbcUndoStoreTest` (the undo audit: one running
  undo per realm, every step kept, a finished record cannot be finished again, running ones are marked
  as interrupted at startup).
- `ArchitectureTest` (app) checks that the core uses only the JDK and Jackson and never the app, that the
  app uses only its own libraries, the core and itself (so it never names an extension module), that no
  class outside the core and the app is on the app's test class path, that only `com.canarealm.app.alert`
  uses `org.springframework.mail` and `jakarta.mail`, that the storage package does not know the alert
  channels or the web interface, that the edition defaults in `com.canarealm.app.edition` are an
  auto-configuration that the web interface does not know, that only the web interface uses Spring
  Security, that controllers live only in `com.canarealm.app.web`, that the health probe uses only
  `java.base`, that the app never writes to Keycloak (no `PUT`, `PATCH`, `DELETE` or other method through
  `RestClient`, the JDK HTTP client or `HttpURLConnection`, no `RestTemplate` or `WebClient`, the only
  `POST`s being the token request and the alert webhook), that the app builds the checks of one realm
  only (no target for another realm, the objects of a realm only in the `@Bean` methods of
  `SnapshotConfiguration` and `KeycloakClientConfiguration`, `check.FirstRealm` and
  `check.FirstRealmChecks` as the only watched-realms and round classes, with no field or constructor
  parameter that could hold more realms, no parallel round, no `RealmOverviewSource` in the app), that the
  open code has no class named after Teams or PagerDuty and none of their protocol words (the events
  address, the Adaptive Card type, `dedup_key`, `routing_key`), and that packages have no cycles. A control test checks that the same kind of rules do
  report real dependencies. `edition.EditionAutoConfigurationTest` checks the "not in this build" default,
  that a status from an extension module replaces it, that the one-realm defaults exist only with the first
  realm's beans, and that an allowance that says yes still watches one realm.
- `metrics.MetricsTokenTest`, `metrics.MetricsConfigurationTest`, `metrics.CheckMetricsTest` and
  `metrics.PrometheusRulesFileTest` (app): the constant-time token, the startup checks (a missing or short
  token, `management.server.port`), the check counters, and that every rule of
  `deploy/prometheus/canarealm-rules.yml` has a delay, a severity and a summary and uses only metrics
  Canarealm exports. `storage.JdbcNotificationOutboxTest` also covers the closing rows of replaced and
  accepted problems.
- `check.FirstRealmTest` and `check.FirstRealmChecksTest` (app): one realm never asks the allowance, more
  realms give one warning with the reason, the entries and startup notes; the round checks the first realm,
  skips an overlapping round with the one-realm line and answers on-demand checks only for that realm.
- App unit tests for the canary and chat ports: `storage.JdbcCanaryStoreTest` (runs, failures, canary problems and
  their notifications on H2, the latest change with its "Who" line, the likely cause that prefers a change
  whose DANGER is still open)
  and `http.JdkOutboundHttpTest` (a local JDK HTTP server: no redirects, timeouts, errors without the URL
  path).
- App unit tests for the web interface: `web.TemplateSafetyTest` reads every template and refuses
  `th:utext`, inlined expressions (`[(`, `__${`), `style=` attributes, `<style>`, inline scripts, `on...=`
  handlers, `javascript:`, `hx-on`, remote assets and HTML comments, and checks the htmx settings, that
  the theme script `theme.js` runs in the page head before the style sheets (no flash of the wrong theme),
  that Canarealm's own scripts and style sheet use no `eval`, `innerHTML` or inline styles and load no
  file except the two vendored Geist fonts, and that every icon the style sheet draws has an empty text
  for screen readers;
  `web.changes.SnapshotDiffTest` (the incident gives two hunks, `clientScopes › roles › scopeMappings ›
  realm` and `roles › SALES_MANAGER`, with 3 lines of context; identical snapshots give none; masked
  secrets stay masked; the length limit); `web.MaskingTest`; `web.security.AdminAccountTest` (bcrypt from
  `htpasswd`, noop, generated, refused values without printing them); `web.security.LoginAttemptsTest`
  (lockout per user name and address and per address, doubling, expiry with a `MutableClock`, places
  reserved for parallel attempts, the slowdown per user name, long user names kept as short keys, quiet
  entries dropped, bounded memory); `web.security.LockingAuthenticationProviderTest` (50 parallel wrong
  passwords get only 5 password checks, at most 4 run at once, a full queue turns a sign-in away);
  `web.security.AdminPasswordEncoderTest` (the dummy hash for unknown user names has the cost of the
  configured one); `web.security.SignedInUserTest` (line breaks in a Keycloak user name are removed).
- App unit tests for the image and the build: `probe.HealthProbeTest` runs the health probe against a
  local JDK HTTP server (exit 0 only for an UP answer; 1 for anything else, a redirect, a closed port, a
  bad path or port; the address and port come from `SERVER_ADDRESS` and `SERVER_PORT`);
  `NoLabValuesTest` checks that the main resources hold no lab profile and the topic files no lab
  values.
- `LogPatternTest` formats log events with the two patterns from `logging.yml` and Spring Boot's
  converters, in a Logback context of its own, with and without trace ids in the MDC and with colours on
  and off. It does not change the logging of other tests.
- Integration tests live in `canarealm-app` (an extension module has its own). They live in
  `src/integrationTest/java`, are named
  `*IT`, and `check` runs them after the unit tests. They need a running Docker, and fail without it.
  "Keycloak 26.8.3" below is the default test image; see [Keycloak versions](#keycloak-versions).
  - `CanarealmApplicationIT` starts the application on a random port with the `local` profile and calls
    it over HTTP. It needs no Keycloak. It also checks that the Keycloak client is the JDK client with
    HTTP/1.1, the configured timeouts and no redirects, that the build info is imported, so the banner
    gets `build.version` and `spring.application.version`, that `/actuator/info` and the other actuator
    endpoints need a sign-in, the session cookie flags, and the error pages (404, 400, an expired form).
  - `web.WebSecurityIT`, `web.PagesIT` and `web.GeneratedPasswordIT` use MockMvc with
    Spring Security's test support and need no Keycloak. They check what is open without a sign-in, `401`
    with `HX-Redirect` for htmx, the exact CSP and security headers, password sign-in and the return to the
    page that was asked for, the lockout, CSRF on every form, forms of an ended session, sign-out, which
    files may be cached (also the fonts as `font/woff2`), the same page shell everywhere (skip link,
    landmarks, the active navigation item, a name on every icon button, no inline script or style), the
    sign-in page without the realm, every page with seeded incident data
    (`web.UiFixtures`, with a hostile mapper name that must come out escaped, and an admin user id and IP
    address that must never appear), the accept flow without any new notification row, the settings page
    without secrets, the placeholders of the Pro features in a build without them (and no Undo anywhere:
    no card, no menu entry, 404 for every undo URL), and the password that is generated and logged exactly
    once.
  - `web.UndoPagesIT` serves the Undo pages with a stand-in for the extension module's plan and writes,
    without Keycloak: the actions on the change and problem pages, the preview with its escaped values,
    the conflict and no-writer pages, the confirmation dialog and the page without JavaScript, the typed
    names (a wrong one gives 400 and changes nothing), the predicted-weakening banner, CSRF, the single-use
    confirmation and a second submit, and the result and history pages, including a step whose answer did
    not come back and written steps that were not checked yet.
  - `keycloak.KeycloakHttpClientIT` points the real `KeycloakAdminApi` bean at a small local HTTP server
    (the JDK's `com.sun.net.httpserver`). It checks what really goes over the wire: HTTP/1.1 without an
    `Upgrade` header, one cached reader token, a 302 that is not followed, and a read timeout taken from
    `spring.http.clients.read-timeout`.
  - `RuntimeConfigurationIT` starts the application with a fixed set of environment variables. It
    replaces the real process environment, so the developer's shell cannot influence the result. It also
    checks that `CANAREALM_DATA_DIR` and `CANAREALM_DATADIR` move the H2 file, and that a plain relative
    folder such as `build/relative-data-...` works.
  - `snapshot.SnapshotRecorderIT` starts Keycloak 26.8.3 with Testcontainers, imports
    `docker/keycloak/realm/shop-realm.json` and runs the whole snapshot sequence: first capture, no
    change, the incident, no change, the fix, no change. It also compares the snapshot with the admin's partial
    export (scope mappings, clients, client scopes, roles, role composites, client and realm default
    scopes, required actions, top-level flows) and checks that no lab secret is stored.
  - `storage.JdbcSnapshotStorePostgresIT` runs the Flyway migrations and the stores on PostgreSQL 17.12,
    including the analysis tables, the "one open problem" constraint and the outbox order.
  - `alert.AlertsIT` starts Keycloak 26.8.3 with the lab realm and GreenMail on a free port, and checks the
    whole alert cycle against the real admin API and admin events: baseline and an unchanged check send
    nothing, the incident sends exactly one DANGER e-mail naming `SALES_MANAGER`, the `roles` client scope
    and the admin event's client id, another unchanged check sends nothing, the fix sends exactly one FIXED
    e-mail. It also checks that no lab secret, admin user id or representation is in the e-mails, the stored
    rows or the log. It calls the outbox sender directly, with the scheduler off.
  - `check.SchedulerIT` points the application at a closed port and checks that the scheduled check is
    recorded as `failed` while health stays UP.
  - `web.WebUiIT` starts the application on a random port against Keycloak 26.8.3 with the lab realm
    `shop` and GreenMail. Over plain HTTP with a cookie jar (`web.Browser`) it signs in with the password,
    checks the green dashboard, causes the incident, runs a check, and fetches the dashboard, the change
    page (sentence, Who line, admin event and the side-by-side diff of the `roles` scope mapping), the
    problem page and the alert state. It causes a WARNING (a role mapped to the optional `phone` scope),
    accepts it in the interface and checks that its fix sends no "fixed" e-mail, fixes the incident and
    checks the FIXED e-mail, and checks that no lab secret, admin user id or IP address is in any page.
  - `alert.AlertsIT` also turns Telegram, Slack, Teams and PagerDuty on in a build without the Pro
    module, pointed at stand-ins, and checks that they receive nothing and that the startup log says the
    settings have no effect.
  - `metrics.MetricsEndpointIT` turns metrics on with a token, seeds checks, problems, changes and
    alerts, and checks the answers of `/actuator/prometheus` (401 without or with a wrong token, also for a
    signed-in session or a token in the query string; 200 with the token), the strict headers, the metric
    names and values, that the labels come from the allowed list, and that no secret, address or URL is in
    the scrape. `WebSecurityIT` checks that the endpoint answers 404 while metrics are off.
  - `RuntimeConfigurationIT` also checks a build without the Pro module: no bean of another module, only
    the three free rules, no chat channel and no Keycloak sign-in, and one log line for every Pro switch
    that is set. With more realms and `all-realms` configured, it watches the first realm only, with
    exactly one target, admin API, collector, analyzer, recorder, runner and realm watch, and no source of
    data across realms.
- Every integration test turns the scheduler off (`canarealm.scheduler.enabled=false`) and uses an
  in-memory H2 database, except where it tests exactly those things. No test writes into `./data`.
- The Gradle task passes the realm files as the system properties `canarealm.lab-realm-file` (`shop`)
  and `canarealm.lab-staff-realm-file` (`staff`), the lab folder as `canarealm.lab-config-dir`, and the
  Keycloak image as `canarealm.keycloak-image`. Run the Keycloak tests from the IDE through Gradle, or
  set those properties yourself.
- `processIntegrationTestResources` copies the lab file `docker/keycloak/canarealm/application-local.yml`
  onto the integration test class path, so the tests with `@ActiveProfiles("local")` get the lab values.
  The file is not in the main resources: `NoLabValuesTest` checks that the jar has no lab profile, and
  `RuntimeConfigurationIT` checks that `SPRING_CONFIG_ADDITIONAL_LOCATION` loads it from the folder.
- Core tests use two real `/clients` answers from the lab as fixtures
  (`canarealm-core/src/test/resources/com/canarealm/core/snapshot/`). They differ only in the order of
  the client scopes, which is the measured noise, and must give the same hash. They contain no secrets.
- Mockito is attached with `-javaagent` when the test JVM starts (configurations `mockitoAgent` and
  `mockitoAgentClasspath` of the `canarealm.integration-tests` plugin) instead of attaching itself at
  runtime. That avoids the dynamic-agent warning,
  which future JDKs turn into an error.
- `canarealm-core` passes the system property `canarealm.expected-version` to its tests, so that
  `CanarealmVersionTest` can check the generated version resource against the build version.

### Integration tests, Docker and the lab

The integration tests start their own containers with Testcontainers: the Keycloak image named by
`keycloakImage` in `gradle.properties` (`quay.io/keycloak/keycloak:26.8.3`; another one with
`-PkeycloakImage=quay.io/keycloak/keycloak:26.8.4`) for `SnapshotRecorderIT`, `AlertsIT` and
`web.WebUiIT`, and `postgres:17.12-alpine` for `JdbcSnapshotStorePostgresIT`. The Keycloak test classes run
one after the other, never at the same time, and a shared build service lets only one module's
`integrationTest` task run at a time, also with parallel builds. So Docker must be running, and the suite fails (it does not skip) when
Docker is missing. A green `check` therefore always
means that the snapshot cycle really ran against Keycloak.

The lab must be down while they run. The lab Keycloak and the test Keycloak together need more memory
than a small Docker setup has, especially when other containers run as well. Stop the lab and delete its
data first, then run the tests:

```bash
docker compose -f docker/keycloak/docker-compose.yml down -v
docker compose -f docker/keycloak/docker-compose.yml ps        # must list no container
./gradlew check
```

Memory and cleanup:

- The test Keycloak gets a container memory limit of 1.5 GB (the same as the lab's `mem_limit: 1536m`)
  and a JVM heap of 25 to 50 percent of it. PostgreSQL needs little. Plan for about 2 GB of free Docker
  memory.
- The images are pulled only when they are not there yet, so the local lab image is reused.
- Testcontainers also starts its `testcontainers/ryuk` helper, which removes the test containers when
  the tests end. No test container is left behind, and the tests touch no other container.
- `SnapshotRecorderIT` and `AlertsIT` take about 20 seconds each, most of it for the Keycloak
  start, and `web.WebUiIT` about 30 seconds. The whole `check` takes about 2 minutes.

To run one test class: `./gradlew :canarealm-app:integrationTest --tests '*SnapshotRecorderIT'`. The alert
cycle alone: `./gradlew :canarealm-app:test --tests '*AlertPipelineTest'` (no Docker) and
`./gradlew :canarealm-app:integrationTest --tests '*AlertsIT'` (Keycloak and GreenMail).

### Why GreenMail

The tests need an SMTP server that accepts mail and lets the test read it back. GreenMail runs inside the
test JVM on a free port, so no extra container is started next to the test Keycloak, and a test can stop
it to simulate an outage. The lab uses Mailpit instead, because it has a web UI and an HTTP API for manual
checks (see [alerts.md](alerts.md#testing-with-the-lab-mailpit)). GreenMail logs the recipient addresses it
creates; tests that check the log for addresses must ignore its own lines.

### Stand-ins for the chat channels

The tests need no real bot token, Slack webhook, Teams workflow or PagerDuty key:

- The integration tests use `alert.ChatStandIn` (in the test fixtures, `canarealm-app/src/testFixtures/java`,
  shared with extension modules): one JDK
  `com.sun.net.httpserver` server per channel on `127.0.0.1` and a free port. It answers like the real
  service (`{"ok":true,"result":{"message_id":1}}` for Telegram, `ok` for Slack, or any status and body
  with `ChatStandIn.answering(202, ...)`) and records the path, the query and the JSON body of every
  request. `AlertsIT` points `canarealm.alerts.telegram.api-url` and
  `canarealm.alerts.slack.webhook-url` (with a made-up `/services/...` path) at the stand-ins, so the test
  can check that nothing at all is sent when the channels are not part of the build.
- For a manual run against the lab, the small recorder in
  [alerts.md](alerts.md#trying-it-without-a-real-bot) does the same job on the host. It is a test aid and
  stays out of the source folders.

### Keycloak versions

The integration tests run against the Keycloak image named by `keycloakImage` in `gradle.properties`,
`quay.io/keycloak/keycloak:26.8.3` by default. Another image is one Gradle property away, and it is an
input of the test task, so changing it runs the tests again:

```bash
docker compose -f docker/keycloak/docker-compose.yml down -v
./gradlew integrationTest -PkeycloakImage=quay.io/keycloak/keycloak:26.7.5
```

The test task passes the image to the tests as `canarealm.keycloak-image` (read by `KeycloakTestImage`).
`SnapshotRecorderIT`, `AlertsIT` and `web.WebUiIT` start Keycloak (and the Keycloak tests of an extension
module); a run takes about 100 seconds per version and module.

| Keycloak | Result |
|---|---|
| 26.8.4 | passes |
| 26.8.3 | passes (the default) |
| 26.7.5 | passes |
| 26.6.4 | passes |
| 26.5.7 | passes |

On every version before 26.8.2 (26.7.5, 26.6.4 and 26.5.7) the realm import logs
`Referenced client scope 'kc-admin-api' doesn't exist. Ignoring`, because that scope exists only from 26.8.2
on.

These are the newest patches of the last four 26.x lines on quay.io when they were tested. There is no
Keycloak 27 image yet. CI runs the same four versions on every push (see
[Continuous integration](#continuous-integration)). The supported range in the user docs is therefore
Keycloak 26.5 to 26.8. The lab and the measured snapshot hashes stay on 26.8.3.

## Container image

The image is built with Jib (plugin `com.google.cloud.tools.jib`, catalog alias `jib`), without a
Dockerfile. The setup is the `jib { }` block in `canarealm-app/build.gradle.kts`.

- **Base:** `gcr.io/distroless/java25-debian13:nonroot`, pinned by its digest. It has a Java 25 runtime,
  no shell and no package manager. The reference is the single `FROM` line of
  `canarealm-app/src/jib/base-image/Dockerfile`, which the build reads; the image is not built from that
  file. It exists so that Dependabot's `docker` updater opens a pull request when the digest changes. The
  release workflow checks the base image's cosign signature (identity
  `keyless@distroless.iam.gserviceaccount.com`, issuer `https://accounts.google.com`) before it builds.
- **Platforms:** `linux/amd64` and `linux/arm64`, pushed as one Docker manifest list.
- **Layout:** Jib's own (`/app/libs`, `/app/resources`, `/app/classes`), started with
  `java -cp @/app/jib-classpath-file com.canarealm.app.CanarealmApplication`.
- **Runtime:** user `65532:65532`, port 8190, `/data` as a volume (mode 777, so any user id can write),
  `CANAREALM_DATA_DIR=/data`, `JDK_JAVA_OPTIONS=-XX:MaxRAMPercentage=50 -XX:+ExitOnOutOfMemoryError`. The
  task `prepareJibExtra` adds the empty `/data` folder and `/licenses` (`LICENSE.md`, `NOTICE` and one
  `LICENSE-<id>.txt` for each license of the modules in the build, read from their `LICENSE` files:
  `LICENSE-Apache-2.0.txt` in a community build, and the Pro module's license as well in the official
  image).
- **Labels:** `org.opencontainers.image.title`, `description`, `source` (the community repository),
  `version`, `revision` (the commit), `created` (the commit time; `1970-01-01T00:00:00Z` in a repository
  without commits), `licenses` (the SPDX identifiers of the modules in the build, joined with `AND`;
  `Apache-2.0` for a community build), `base.name` and `base.digest`.
- **Reproducible:** the creation time is the commit time and Jib fixes the file times, so the same commit
  gives the same digest, also in another clone.
- **Memory:** the resident memory is about the maximum heap plus 210 MB. With a 768 MB limit and a heap
  of 50 %, the incident cycle of the lab used about 300 MB and a load test of many parallel page loads
  about 530 MB.
- **Health probe:** `com.canarealm.app.probe.HealthProbe` uses only `java.base` (an ArchUnit rule checks
  it), so it starts fast with a tiny heap. See
  [configuration.md](configuration.md#running-the-image) for its command.

Building and naming:

- `./gradlew :canarealm-app:jibDockerBuild` builds into the local Docker, for the CPU type of the
  machine; `-Djib.from.platforms=linux/amd64` (or `linux/arm64`) builds the other one. The build looks
  for `docker` on the `PATH` of the Gradle command and in `/usr/local/bin`, `/opt/homebrew/bin` and
  `/usr/bin`, because a Gradle daemon started from an IDE may have a shorter `PATH`.
  `-Djib.dockerClient.executable=<path>` overrides it.
- The image name defaults to `canarealm-community` in a build without extension modules, such as one from
  the community source, and to the official `ghcr.io/iamtechavi/canarealm` in the official build. Change
  it with `-Pcanarealm.image=<repository>` or the environment variable `CANAREALM_IMAGE_REPOSITORY`. The
  tag is the project version. `jib` refuses to push the official name from a build without extension
  modules.
- `./gradlew :canarealm-app:jib` pushes both platforms. Unless the target starts with `localhost:` or
  `127.0.0.1:`, it refuses a `-SNAPSHOT` version, any version that is not `X.Y.Z`, a repository without
  commits (the image would have no revision) and a working tree with changes that are not committed. A
  release build sets the version with `-Pversion=X.Y.Z`. The digest of the pushed index is in
  `canarealm-app/build/jib-image.digest`.
- `jibBuildTar` cannot write two platforms into one tar; add `-Djib.from.platforms=linux/amd64`.
- Jib reads the project at execution time, so its tasks do not use the configuration cache. Gradle then
  prints a configuration cache report with a few problems of the Jib task and discards the cache entry;
  that is expected.

To try a push and the release tools without a remote registry, run a local registry:

```bash
docker run -d --name canarealm-registry -p 127.0.0.1:5055:5000 registry:3.1.5
./gradlew -Pversion=0.1.0 -Djib.to.image=127.0.0.1:5055/canarealm/canarealm:candidate-0.1.0 \
  -Djib.allowInsecureRegistries=true :canarealm-app:jib
docker buildx imagetools inspect 127.0.0.1:5055/canarealm/canarealm:candidate-0.1.0
docker rm -f -v canarealm-registry
```

### The image against the lab

[docker/keycloak/README.md](../docker/keycloak/README.md#the-image-against-the-lab) shows how to run the
image against the lab.

## Hygiene checks

`check` also runs these tasks. They need no Docker and take less than a second, so CI runs them on every
push. Each prints what it checked and fails with a list of every problem.

| Task | What it checks |
|---|---|
| `checkModuleLicenses` | Every module folder (`canarealm-*` with a build file) has its own `LICENSE` file |
| `checkSourceHeaders` | Every `.java` file starts with `// SPDX-License-Identifier: <id>` and the copyright line. `<id>` is the SPDX identifier in the `LICENSE` file of the file's top-level folder, and `Apache-2.0` where that file names none |
| `checkNoComments` | No comments in Java, Kotlin, Gradle, YAML, SQL, properties, shell, TOML and Helm template files, in the Thymeleaf templates, Canarealm's own JavaScript and CSS, the Caddyfile, the env examples, `.helmignore`, the base image `Dockerfile` and the deployment text files. Allowed: the SPDX and copyright lines at the top, `# LAB ONLY` under `docker/keycloak/`, and a version comment after an action pinned to a full commit SHA (`uses: actions/checkout@<sha> # v7.0.1`). Shell code in a workflow's `run:` block is checked as shell |
| `checkPublicDocs` | In every Markdown file: each relative link and `#anchor` resolves (GitHub's heading rules; links in code blocks are ignored), no link leaves the repository or points into the private notes, and no internal planning terms appear |
| `checkDeployVersions` | `version` and `appVersion` in `deploy/helm/canarealm/Chart.yaml` and every `ghcr.io/iamtechavi/canarealm:<tag>` in the stamped files (`deploy/compose/docker-compose.yml` and `.env.example`) name the version this build releases: the project version without `-SNAPSHOT`. The docs name no version of their own; they download the files of the latest release |
| `:canarealm-app:checkVendoredAssets` | The vendored files match their SHA-256 pins in `canarealm-app/build.gradle.kts`, every pin is listed in this file (see [Dependencies](#dependencies)), and every other vendored file is a `LICENSE.txt` |
| `:canarealm-app:verifyNoLabValuesInJar` | The executable jar, and the `canarealm-*` jars inside it, have no `application-local.*` file and none of the lab values in their text entries |

The first five are root tasks from the `canarealm.hygiene` plugin in `build-logic/`
(`com.canarealm.gradle.hygiene`).

## Continuous integration

`.github/workflows/ci.yml` runs on every push to `main` and every pull request:

| Job | What it runs |
|---|---|
| Build, tests and hygiene checks | `./gradlew check` |
| Keycloak `<version>` | `./gradlew integrationTest -PkeycloakImage=...` for 26.8.4, 26.7.5, 26.6.4 and 26.5.7 |
| Workflows, Helm chart and Compose files | actionlint and zizmor on the workflows, `helm lint --strict` and kubeconform (Kubernetes 1.29.0 and 1.37.0) with each file in `deploy/helm/canarealm/ci/`, a check that the chart refuses values without `keycloak.url`, and `docker compose config` of the three Compose variants |

- The workflow has no permissions by default (`permissions: {}`); each job gets only `contents: read`.
- Every `run:` step uses `bash` with `-e` and `pipefail`, so a failing command in a pipe fails the step.
- Every action is pinned to a full commit SHA, with its version as a comment. The lint tools run from
  their container images, pinned by digest.
- The Gradle cache uses the `basic` cache provider of `gradle/actions/setup-gradle`; the matrix jobs only
  read it.
- The workflow publishes nothing. The official image is built, scanned and signed by the release workflow
  of the maintainer's build repository (see [Release process](#release-process)).
- Dependabot runs in the maintainer's private build repository. Every week, with a cooldown of seven days, it
  updates the actions, the Gradle dependencies, the base image digest (in
  `canarealm-app/src/jib/base-image/Dockerfile`) and the PostgreSQL and Caddy images of the Compose files
  (no PostgreSQL major versions); the updates reach the community repository with the next export. The
  tool images in the workflows (actionlint, zizmor, kubeconform) are updated by hand.

To run the workflow checks locally:

```bash
docker run --rm -v "$PWD:/repo:ro" -w /repo rhysd/actionlint:1.7.12 -color
docker run --rm -v "$PWD:/repo:ro" -w /repo ghcr.io/zizmorcore/zizmor:1.33.1 --offline .
```

## Release process

`main` always carries the next version with `-SNAPSHOT`, for example `version=0.1.0-SNAPSHOT`, while the
chart and the Compose files already name `0.1.0` (`checkDeployVersions` enforces that). The install docs
name no version: they download the Compose files of the latest release, whose `.env` names its image.

Official releases (the image `ghcr.io/iamtechavi/canarealm`, the Helm chart and the release files) are
built from the same source plus the closed Pro module, in the maintainer's private build repository. Its
release workflow runs every test, builds the image with Jib for both platforms, scans it with Trivy,
starts it once to check that it accepts only license keys signed with the production keys and keeps the
Pro features off without one, signs it keyless with
cosign and attests the SBOMs. It then publishes the Compose files, the SBOMs, the chart and `SHA256SUMS` as
a release of the [community repository](https://github.com/iamtechavi/canarealm-community/releases). How
to check a release is in
[security.md](security.md#checking-a-release). A build from the community source is never published as
the official image (see [Container image](#container-image)).

## Dependencies

- Gradle checks the SHA-256 of every downloaded plugin, library and POM against
  `gradle/verification-metadata.xml` (dependency verification). Sources and Javadoc jars, which IDEs
  download, are trusted without a checksum. After a dependency update, for example a Dependabot pull
  request, write the new checksums and review the change before you commit it:

  ```bash
  docker compose -f docker/keycloak/docker-compose.yml down -v
  ./gradlew --write-verification-metadata sha256 --no-configuration-cache check
  git diff gradle/verification-metadata.xml
  ```

  A build that downloads an artifact with an unknown or a different checksum fails with
  `Dependency verification failed` and names the artifact.
- The Spring Boot BOM is imported as a Gradle platform. The `io.spring.dependency-management` plugin is
  not used.
- The web starter is `spring-boot-starter-webmvc`. `spring-boot-starter-web` is deprecated in Spring Boot 4.
- `junit` (6.1.3) and `assertj` (3.27.7) in the catalog match the versions managed by the Spring Boot
  4.2.1 BOM. Update them together with Spring Boot.
- `mockito-core` has no version in the catalog. It comes from the Boot BOM (5.24.0).
- `spring-boot-configuration-processor` generates `META-INF/spring-configuration-metadata.json`, which
  gives IDE completion for `canarealm.*`.
- Logging is Logback, the Spring Boot default, set up only through `logging.*` properties in
  `logging.yml` (no `logback-spring.xml`). Lombok is not used.
- `com.gorylenko.gradle-git-properties` (catalog alias `gitProperties`) writes `git.properties` for the
  banner and `/actuator/info`. See "Version and build info" below.
- `canarealm-core` depends only on `tools.jackson.core:jackson-databind`, with the `tools.jackson:jackson-bom`
  platform at `jackson = "3.1.9"` in the catalog. Keep that equal to the Jackson 3 version of the Spring
  Boot BOM.
- `canarealm-app` uses `spring-boot-starter-restclient`, `spring-boot-starter-jdbc` and
  `spring-boot-starter-flyway`. In Spring Boot 4 `flyway-core` alone does not run migrations, and
  PostgreSQL also needs `flyway-database-postgresql` (runtime only, like the `h2` and `postgresql`
  drivers). All of them are managed by the Boot BOM.
- The closed Pro module adds no library to the application: besides the core it uses only Spring
  libraries the app already has. The token canary verifies JWS signatures with the JDK's
  `java.security.Signature` and parses tokens and key sets with the core's Jackson; Telegram and Slack go
  through the core's `OutboundHttp` port, which the app implements with the JDK `HttpClient`.
- E-mail uses `spring-boot-starter-mail` (Jakarta Mail 2.1 with Eclipse Angus, managed by the Boot BOM).
  Only `com.canarealm.app.alert` may use `org.springframework.mail` and `jakarta.mail`; an ArchUnit rule
  checks it.
- The tests use GreenMail (`com.icegreen:greenmail-junit5` 2.1.18, catalog alias `greenmailJunit5`) as an
  in-JVM SMTP server. Its `junit:junit` and the second copy of the Angus mail classes
  (`org.eclipse.angus:jakarta.mail`) are excluded.
- The integration tests use `spring-boot-testcontainers`, `testcontainers-junit-jupiter`,
  `testcontainers-postgresql` (Testcontainers 2.x names, version 2.0.5 from the Boot BOM) and
  `com.github.dasniko:testcontainers-keycloak` 4.4.1. The Keycloak module brings the Keycloak admin
  client with Jackson 2, but only into the integration test classpath; Spring keeps using Jackson 3.
- The web interface uses `spring-boot-starter-thymeleaf`, `spring-boot-starter-security` and
  `spring-boot-starter-security-oauth2-client` (Spring Security 7.2, Thymeleaf 3.1, both from the Boot
  BOM; the old `spring-boot-starter-oauth2-client` is deprecated). `thymeleaf-extras-springsecurity` is
  not used: the pages get the signed-in user and the CSRF header from a controller advice. The diff of two
  snapshots uses `io.github.java-diff-utils:java-diff-utils` 4.18 (Apache-2.0, no dependencies; catalog
  alias `javaDiffUtils`). The integration tests add `spring-boot-starter-webmvc-test` (MockMvc) and
  `spring-boot-starter-security-oauth2-client-test` (Spring Security's test support).
- The web interface vendors three third-party packages into
  `canarealm-app/src/main/resources/static/assets/vendor/`, each copied unchanged from its official npm
  tarball (the tarball checked against the registry's integrity value first) with its license file:
  - htmx 2.0.11 from the npm package `htmx.org` (Zero-Clause BSD): `htmx-2.0.11/htmx.min.js`, SHA-256
    `d6fdc75f204e6bdefa99b69bf1e6d4ac69b8a364f77929f45c13476b4000f717`.
  - Geist and Geist Mono 1.10.0 from the npm package `geist` (SIL Open Font License 1.1; tarball SHA-256
    `99d857a86c158a2b509beabc19cf3a2fc06526baf915a39d760a2a7f8c450d56`): the two variable fonts
    `geist-1.10.0/Geist-Variable.woff2` (from `dist/fonts/geist-sans/`, SHA-256
    `67bf41ef6cef0fc7d3e1e5abe1e04e1e1d4ba0792ae2da13658b72c1b6b7c2ef`) and
    `geist-1.10.0/GeistMono-Variable.woff2` (from `dist/fonts/geist-mono/`, SHA-256
    `a3046bc79f8898944237f1a313717eb814d269de934e00f8ab9501d473f84c6e`). The `@font-face` rules are in
    Canarealm's own `canarealm.css`; the static and other font families of the package are not needed.
  - PrimeIcons 7.0.0 from the npm package `primeicons` (MIT; tarball SHA-256
    `74fa5e13924747d4d99bbfcc2b4944b7f806f23dc5b24cf9e5fbd8c99ad4afcf`): `primeicons-7.0.0/primeicons.css`
    (SHA-256 `deaffeeecc7da86b2329ac9d565877306603999be0c4d436da8f2eb2f161d89b`) and
    `primeicons-7.0.0/fonts/primeicons.woff2` (SHA-256
    `9eea6e0bcb974ec568fdcb1eec182d3b5383a3a23899a690140b2c0167886882`), in the same layout as in the
    package, because the style sheet loads `./fonts/`. Browsers use only the `woff2` file, so the `eot`,
    `woff`, `ttf` and `svg` files of the package are left out. Stay on 7.0.0: the 8.x releases are no
    longer MIT licensed.

  Each folder name carries the version (`vendor/htmx-2.0.11/`, `vendor/geist-1.10.0/`,
  `vendor/primeicons-7.0.0/`), which is why browsers may cache these files for a year
  (`web.AssetCaching`). The license files are named `LICENSE.txt`, so that they open as text. To update
  one, put the new version into a new folder, check the license of the new version, change the paths in
  `templates/fragments/page.html`, `error-head.html`, `licenses.html` and `static/assets/canarealm.css`
  and in `web.WebSecurityIT`, `web.PagesIT` and `web.TemplateSafetyTest`, update the pins in
  `canarealm-app/build.gradle.kts`, `NOTICE` and this list, and delete the old folder. `.gitattributes`
  marks the folder as vendored. The third-party licenses are also listed on the `/licenses` page and in
  [LICENSE.md](../LICENSE.md).

## Web interface styles and scripts

The look of every page comes from one style sheet of Canarealm's own,
`canarealm-app/src/main/resources/static/assets/canarealm.css`. There is no CSS framework and no CSS
build step.

- **Tokens.** The `:root` rule at the top holds every colour, font, radius and size as a custom property
  (`--primary`, `--card`, `--border`, `--muted`, `--tag-danger-fg`, `--radius`, `--sb-width` and so on).
  Each colour is a `light-dark(<light>, <dark>)` pair, so one change covers both themes. The navigation
  (`--sb-*`) is dark in both themes; its values for the dark theme are set again in
  `:root[data-theme="dark"]` and in the `prefers-color-scheme: dark` block below it. Change a colour in
  the tokens, not in the rules further down, and check it in both themes: text needs a contrast of at
  least 4.5:1 with its background, field borders and icons at least 3:1.
- **Fonts and icons.** The two `@font-face` rules at the top load the vendored Geist fonts;
  `--font-sans` and `--font-mono` name them, with system fonts as fallback. Icons are PrimeIcons classes
  in the templates, for example `<i class="pi pi-history" aria-hidden="true"></i>`. A button that shows
  only an icon needs an `aria-label`. An icon that the style sheet draws with `content` is written twice,
  `content: "\e922";` and then `content: "\e922" / "";`, so that screen readers skip it;
  `web.TemplateSafetyTest` checks this.
- **Themes and widths.** `data-theme="light"` or `data-theme="dark"` on `<html>` picks the theme; without
  it the system setting decides. The navigation becomes a drawer below 992 px; tables and the diff change
  again below 768 px, 640 px and 480 px. `prefers-reduced-motion` turns off every animation and
  transition, `forced-colors` adds outlines, and `print` gives a light page without the navigation.
- **No comments.** `checkNoComments` refuses comments in the style sheet and in the scripts.

Two small scripts of Canarealm's own go with it:

- `theme.js` is loaded in `<head>` before the style sheets and without `defer`, so it runs before the page
  is drawn. It adds the class `js` to `<html>` (elements marked `js-only`, such as the menu button and
  the theme switch, stay hidden without it), sets `data-theme` from the local storage key
  `canarealm.theme` or the system setting, and adds `sb-collapsed` when `canarealm.sidebar` is
  `collapsed`. It blocks the page while it runs, so keep it this small.
- `canarealm.js` runs once the page is loaded (`defer`). It handles the menu button, the navigation
  drawer on narrow screens (Escape and a click next to it close it; the focus moves into it and back),
  the theme switch, Space on links that work as buttons, and the Accept dialog.

Both are plain files with no inline code, so the [Content Security Policy](web-ui.md#security-headers)
stays at `'self'`. `web.TemplateSafetyTest` checks that `theme.js` comes before the style sheets in every
page head, and `web.PagesIT` checks the page frame (skip link, landmarks, the current navigation item,
the names of the icon buttons).

## Version and build info

- `canarealm-core` has a `generateVersionResource` task that writes
  `com/canarealm/core/canarealm-version.properties` from the project version. `CanarealmVersion` reads it,
  and reports `unknown` if it is missing. This is build metadata, not configuration.
- `canarealm-app` writes `META-INF/build-info.properties` for `/actuator/info`. It leaves out the build
  time, so the task stays cacheable and the jar reproducible.
- `canarealm-app` also runs `generateGitProperties` (plugin `com.gorylenko.gradle-git-properties`), which
  writes `git.properties` with only `git.branch`, `git.commit.id`, `git.commit.id.abbrev`,
  `git.commit.time` and `git.dirty`. The plugin's other keys are left out on purpose: they would put the
  build user's name, e-mail and host name into the jar.
  - It works with the configuration cache and with a repository that has no commit yet (then the commit
    values are empty and `git.dirty` is `true`). Without a `.git` folder it writes no file, removes the
    file of an earlier build, and the build goes on (`failOnNoGitDirectory = false`).
  - The commit time is written in UTC (`dateFormatTimeZone = "UTC"`), so the file does not depend on the
    time zone of the build machine.
  - The task runs on every build and never comes from the build cache. The plugin tracks only `HEAD`,
    the refs and the project version, so uncommitted changes (`git.dirty`) or a changed key list would
    otherwise leave a stale file. The tasks after it compare file content, so an unchanged repository
    does not rebuild the jar.
  - `git.properties` is ignored in the runtime classpath of the tests (`normalization` in
    `canarealm-app/build.gradle.kts`). A new commit or an edited file changes it, but does not make the
    unit and integration tests run again.
- The application reads both files at runtime (`spring.config.import` with `optional:` in
  `application.yml`). Nothing is replaced in the resources at build time. How the banner uses them is in
  [configuration.md](configuration.md#banner-and-build-info).

## Source conventions

- Every `.java` file starts with its SPDX identifier and the copyright line. Core, app and their tests
  use `Apache-2.0`; an extension module uses the identifier in its own `LICENSE` file.
- Source files carry no comments, and neither do workflows, the Helm chart and the Compose files
  (`checkNoComments` lists the exceptions). Explanations belong in `docs/` or in
  `docker/keycloak/README.md`.
- Shell scripts run with bash 3.2.
- `.editorconfig` sets the formatting basics. `.gitattributes` keeps LF for `*.sh` and `gradlew`, and CRLF
  for `*.bat`.
