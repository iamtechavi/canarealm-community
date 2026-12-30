# Architecture

## Modules

```
canarealm-core     ->  Jackson 3 (jackson-databind)     Apache-2.0, plain Java, no Spring
canarealm-app      ->  canarealm-core                   Apache-2.0, Spring Boot 4.2
extension modules  ->  canarealm-app (provided)         optional, added at run time only
```

The community source has the two open modules. The official image adds one closed extension module, the
Pro module (see [Editions and extension points](#editions-and-extension-points)).

| Module | Packages | Today |
|---|---|---|
| `canarealm-core` | `com.canarealm.core..` | `CanarealmVersion`, `config.KeycloakTarget` (the validated target realm and its two clients), `keycloak` (the admin API port), `snapshot` (collector, normaliser, hashing, store port, recorder), `diff`, `describe`, `events`, `rules`, `problem`, `alert` (texts, chat summaries, the `Notifier` port), `analysis` (change analysis, the three free rules, problems and alert texts), `canary` (the token canary's ports and records), `http` (the outbound HTTP port) |
| `canarealm-app` | `com.canarealm.app..` | `CanarealmApplication`, `config` (binds `canarealm.keycloak.*`, startup failure analyzer), `keycloak` (RestClient adapter, token cache, client_credentials login, canary token and key set adapters, error messages), `storage` (JDBC stores, data folder), `check` (wiring, scheduler, log line, steps after a check), `alert` (mail settings, mail sender, outbox senders, channel list), `http` (JDK client for chat channels), `web` (the web interface: pages, `security` for sign-in), `edition` (the defaults when no Pro module is present) |
| Extension modules | their own packages, outside `com.canarealm.app` | Spring Boot auto-configurations that supply beans of the app's extension point types; the official image has one, the closed Pro module |

## Ports

The core defines small interfaces (ports). The app implements the admin API with HTTP and the stores with
SQL. The core tests use fakes for all of them, so a whole check, including its analysis, can be tested
without Spring, Keycloak or a database.

| Port (core) | Implemented by | Test double (core tests) |
|---|---|---|
| `keycloak.KeycloakAdminApi`: `JsonNode get(AdminRequest)` | `keycloak.RestKeycloakAdminApi` (app) | `FakeAdminApi` |
| `snapshot.SnapshotSource`: `JsonNode collect()` | `snapshot.RealmCollector` (in core, on top of `KeycloakAdminApi`) | `MutableSource` in `SnapshotRecorderTest` |
| `snapshot.SnapshotStore`: realms, snapshots, changes, check runs | `storage.JdbcSnapshotStore` (app) | `InMemorySnapshotStore` |
| `snapshot.ChangeListener`: called after a new snapshot is stored, and at the start of every check for analyses that are still pending | `analysis.ChangeAnalyzer` (in core) | lambdas in `SnapshotRecorderTest` |
| `analysis.AnalysisStore`: resource indexes, open problems, the analysis of a change, pending analyses, accepted problems | `storage.JdbcAnalysisStore` (app) | `InMemoryAnalysisStore` |
| `alert.NotificationOutbox`: due notifications and their delivery state | `storage.JdbcNotificationOutbox` (app) | `FakeOutbox` in `OutboxSenderTest` |
| `alert.Notifier`: `channel()`, `send(PendingNotification)`; throws `DeliveryException` with retry-after or "permanent" | `alert.MailNotifier` (app); the Telegram, Slack, Teams and PagerDuty notifiers of the Pro module | anonymous notifiers in `OutboxSenderTest` |
| `http.OutboundHttp`: `HttpReply postJson(URI, String)`; its errors never contain the URL | `http.JdkOutboundHttp` (app) | fakes in the Pro module's tests |
| `canary.CanaryTokenSource`: one fresh token per call | the Pro module (the canary client's login, with `keycloak.ClientCredentialsLogin`) | lambdas signing test tokens (Pro module tests) |
| `canary.KeySetSource`: the realm's JWKS as text | the Pro module (a GET of the realm's key set) | lambdas (Pro module tests) |
| `canary.CanaryStore`: canary runs, the open canary problem, the latest change and the likely cause in a window, the number of changes in it, saving a run with its problems and notifications in one transaction | `storage.JdbcCanaryStore` (app) | an in-memory store (Pro module tests) |
| `analysis.FixNotes`: an optional note for a problem that a change fixes, put in front of its reason | none in the open code (`FixNotes.NONE`); the Pro undo supplies one | lambdas in `ChangeAnalyzerTest` |

```
CheckScheduling -> CheckRunner -> SnapshotRecorder -> SnapshotSource (RealmCollector -> KeycloakAdminApi)
                                                   -> RealmNormalizer -> CanonicalSnapshot
                                                   -> SnapshotStore
                                                   -> ChangeListener (ChangeAnalyzer)
                                                        -> Renames -> CanonicalDiff -> ChangeDescriber
                                                        -> AdminEventReader (KeycloakAdminApi) -> EventMatcher
                                                        -> Rule (FreeRules) -> ProblemTracker -> AlertRenderer
                                                        -> AnalysisStore (items, events, problems, outbox)

CheckRunner (after a stored change) -> AfterCheck beans (the token canary of the Pro module)
Pro module: token canary -> CanaryTokenSource (the canary client's login)
                         -> KeySetSource (the realm's key set)
                         -> CanaryStore (runs, problems, outbox) -> wakes the OutboxSenders

AlertScheduling -> OutboxSender (one per channel) -> NotificationOutbox -> MailNotifier (JavaMailSender)
                                                                        -> Pro module: Telegram, Slack, Teams,
                                                                           PagerDuty (OutboundHttp)

/actuator/prometheus -> metrics filter chain (bearer token) -> ScrapeRefresh beans -> Prometheus registry
                                                               (stored metrics from the database)
```

## Snapshot classes

The core knows what to read and how to compare it. The app knows how to talk HTTP and SQL.

| Class | Module | Job |
|---|---|---|
| `keycloak.KeycloakAdminApi` | core | Port: `JsonNode get(AdminRequest)`. 403 is `KeycloakAccessDeniedException`, everything else `KeycloakApiException` |
| `keycloak.AdminRequest` | core | Path segments and query, encoded once; its text (`GET /clients?first=0&max=100`) is used in messages |
| `keycloak.IncompleteRealmReadException` | core | The realm answer has no `accessTokenLifespan` (reader without `view-realm`) |
| `snapshot.SnapshotSource` | core | Port: one raw realm document |
| `snapshot.RealmCollector` | core | Reads every section through `KeycloakAdminApi`, with paging, and builds one raw document |
| `snapshot.RealmDocument` | core | The section and field names of the document (`clients`, `clientScopes`, `notVisible`, ...) |
| `snapshot.RealmNormalizer` | core | Masks secrets and builds the canonical document (keyed maps, sorted sets, no ids, `format: 1`) |
| `snapshot.SecretMasker`, `snapshot.SecretRedactor` | core | Secret masking in documents and in error messages |
| `snapshot.CanonicalJson`, `snapshot.CanonicalSnapshot` | core | Sorted compact JSON and its SHA-256 |
| `snapshot.SnapshotStore` | core | Port for realms, snapshots, changes and check runs |
| `snapshot.SnapshotRecorder` | core | One check: collect, normalise, hash, compare, store, record. Never throws and never overlaps |
| `snapshot.CheckResult`, `CheckOutcome`, `StoredSnapshot`, `SavedSnapshot` | core | Records and the enum (`unchanged`, `changed`, `failed`) passed between recorder, store and log |
| `keycloak.ReaderTokenProvider` | app | client_credentials token for the reader, cached until 30 s before expiry |
| `keycloak.RestKeycloakAdminApi` | app | The port with `RestClient`; one retry with a new token after a 401; 3xx is an error |
| `keycloak.KeycloakHttpErrors` | app | Short, secret-free messages for unreachable Keycloaks and redirects |
| `keycloak.KeycloakClientConfiguration` | app | Builds both from Boot's `RestClient.Builder`, forces HTTP/1.1 on the JDK client |
| `storage.JdbcSnapshotStore` | app | The store port with `JdbcClient`; snapshot and change in one transaction |
| `storage.StorageConfiguration` | app | Creates the store bean |
| `storage.DataDirectoryEnvironmentPostProcessor` | app | Turns `canarealm.data-dir` into an absolute path before the data source is built |
| `check.SnapshotConfiguration` | app | Creates the core objects (collector, normaliser, recorder, runner) as beans |
| `check.SchedulerProperties` | app | Binds `canarealm.scheduler.enabled`, `canarealm.scheduler.initial-delay` and `canarealm.scheduler.parallel-checks` |
| `check.CheckScheduling` | app | Fixed-rate task from `KeycloakTarget.checkInterval()` that runs a round of checks (`check.RealmChecks`); off with `canarealm.scheduler.enabled=false` |
| `check.ProblemProperties` | app | Binds `canarealm.problems.accepted` |
| `check.CheckRunner` | app | Runs one check of one realm and writes the one log line |
| `check.WatchedRealms`, `check.RealmWatch` | app | The extension point that says which realms are watched, with each realm's core objects (target, admin API, collector, runner), the realm settings and the reader access; the pages, the health component and the Pro module read it |
| `check.RealmChecks` | app | The extension point for one round of checks, with `checkNow` and `afterWrite` per realm |
| `check.FirstRealm`, `check.FirstRealmChecks` | app | The defaults: watch the first realm and say why when more are configured; check it every interval and skip a check while the last one runs. The Pro module supplies the versions that watch every realm of the server |
| `realms.RealmStates` | app | In memory: each realm's reader access (readable, cannot read, not found) and last check, with the one-time warning that names the missing roles |
| `web.RealmScope` | app | Picks the realm of a request from `?realm=` or from the stored item, redirects list pages to the first realm when several are watched |
| `health.RealmsHealthIndicator` | app | The `realms` health component: always UP, details per realm |

## Change analysis classes

| Class | Module | Job |
|---|---|---|
| `snapshot.CanonicalLayout` | core | Which arrays of the canonical document are sets; shared by the normaliser and the diff |
| `snapshot.CanonicalPath`, `snapshot.ResourceIndex` | core | JSON Pointers into the document; the map from Keycloak ids to canonical paths (built by `RealmNormalizer.index`) |
| `snapshot.StoredChange` | core | What the listener gets: ids, times, both documents as stored text and the resource index |
| `diff.CanonicalDiff`, `Diff`, `Difference`, `KeycloakDefaults` | core | The keyed recursive diff, and the effective values of the mapper token flags (a change without effect is noise) |
| `diff.Renames` | core | Finds renamed objects (the same Keycloak id under a new name) and rewrites the previous document to the new names before the diff |
| `describe.ChangeDescriber`, `ChangeItem`, `Names` | core | Change items with sentences, grouping, quoting and shortening |
| `events.AdminEventReader`, `AdminEvent`, `EventWindow` | core | Reads `/admin-events` through the admin API port, pages, drops user events and representations |
| `events.EventMatcher`, `WhoLine`, `WhoStatus`, `AttributedItem` | core | Matches events to items and writes the "Who" lines |
| `rules.Rule`, `RuleInput`, `Finding`, `Resolution`, `Moved`, `Severity`, `FreeRules` | core | The rule interface and the three free rules (`ScopeMappingRule`, `DefaultScopeRemovedRule`, `ProtocolMapperRule`) |
| `problem.ProblemTracker`, `OpenProblem`, `TrackResult`, `Opening`, `Closing` | core | Moves, resolves, replaces, keeps and opens problems |
| `alert.AlertRenderer`, `Alert`, `RetryPolicy`, `NotificationKind`, `PendingNotification` | core | The e-mail subject and body, and the retry backoff |
| `analysis.ChangeAnalyzer`, `ChangeAnalysis` | core | Runs all of the above after a new snapshot and saves the result in one call |
| `storage.JdbcAnalysisStore`, `storage.JdbcNotificationOutbox` | app | The analysis in one transaction; the outbox with guarded single-row updates |
| `alert.AlertProperties` | app | Binds and checks `canarealm.alerts.*` |
| `alert.MailNotifier`, `alert.OutboxSender` | app | Sends one notification as a plain-text e-mail; sends the due outbox of one channel with retries, holds the channel after a 429 for the retry-after time, honours permanent failures, and pauses between chat messages |
| `alert.AlertConfiguration`, `alert.MailAlertConfiguration`, `alert.AlertChannels`, `alert.InvalidAlertConfigurationFailureAnalyzer` | app | The list of channels that are on; one fixed-rate task per outbox sender; the mail sender when mail alerts are on; a short startup report when the mail server is missing |

## Token canary and chat classes

The token canary, the Telegram, Slack, Teams and PagerDuty notifiers, the license gate and the nine Pro
risk rules are in the closed Pro module. These open classes are the ports and hooks they use:

| Class | Module | Job |
|---|---|---|
| `alert.ChatSummary`, `alert.DeliveryException` | core | The short chat form of an alert, stored with each notification; a delivery failure with retry-after or "permanent" |
| `canary.*` (core) | core | `CanaryStore`, `CanaryTokenSource`, `KeySetSource`, `CanaryException`, `CanaryOutcome`, `CanaryError`, `CanaryRunRecord`, `RecentChange` and the other records the ports use |
| `keycloak.ClientCredentialsLogin` | app | The shared client_credentials login (HTTP Basic, form-encoded id and secret), used by the reader's token cache and by the canary of the Pro module |
| `http.JdkOutboundHttp`, `http.HttpConfiguration` | app | JDK `HttpClient` over HTTP/1.1, no redirects, `spring.http.clients.*` timeouts, errors that name only the host |
| `storage.JdbcCanaryStore`, `storage.ProblemRows` | app | Canary runs and failures; problem rows and notifications shared with `JdbcAnalysisStore` |
| `check.AfterCheck` | app | A step that runs after each scheduled check; the Pro module's canary uses it to run after a stored change |
| `check.ExtraRules`, `check.RiskRules` | app | Rules supplied by an extension module; the list of rules that run (the free rules plus the extra ones), logged at startup and used by the analyzer and the pages |
| `check.CheckRunner.afterWrite` | app | Runs a piece of work while scheduled checks wait (the recorder's lock, `SnapshotRecorder.exclusive`), then one check and the steps after it; the Pro undo writes its steps through it |
| `storage.JdbcUndoStore`, `storage.UndoRows` | app | The undo audit (`undo_run`, `undo_step`, `V5__undo.sql`): one running undo per realm, enforced by a unique marker, step results, the change an undo made, and the queries the undo pages need |

How the analysis and the rules work is described in [changes-and-rules.md](changes-and-rules.md), and the
e-mail outbox in [alerts.md](alerts.md).

## Web interface classes

The pages are server-rendered Thymeleaf templates in `canarealm-app/src/main/resources/templates/`, with
the static files in `static/assets/` (Canarealm's own style sheet and two small scripts, and the vendored
htmx, Geist fonts and PrimeIcons with their licenses). How the interface behaves is described in
[web-ui.md](web-ui.md), and how the style sheet and the scripts are built in
[development.md](development.md#web-interface-styles-and-scripts).

| Class | Module | Job |
|---|---|---|
| `web.dashboard.DashboardController` | app | `/` and the `/dashboard/cards` fragment that htmx refreshes; only the "Updated" line (`HX-Reswap: none` plus an out-of-band swap) when nothing changed |
| `web.changes.ChangesController`, `SnapshotDiff` | app | `/changes`, `/changes/{id}` and the diff file; the pretty-printed snapshots with the JSON location of each line, compared with java-diff-utils into hunks with 3 lines of context |
| `web.problems.ProblemsController` | app | `/problems`, `/problems/{id}`, the accept form and the accept POST |
| `web.canary.CanaryController`, `web.settings.SettingsController`, `web.LicensesController` | app | `/canary`, `/settings` (masked), `/licenses` |
| `web.realms.RealmsController`, `RealmOverviewSource` | app | `/realms` (All realms) shows the overview an extension module supplies; without one, or with one watched realm, it redirects to `/`. The realm switcher and the other-realms line of the dashboard come from the same source |
| `web.PageModelAdvice`, `PageContext`, `Formats`, `Masking`, `Channels`, `Pages` | app | What every page needs (realm, user, open problems, banners, CSRF header for htmx); UTC times; masking of secrets, addresses and URLs |
| `web.AssetCaching` | app | Lets browsers cache the versioned third-party files under `/assets/vendor/` for a year |
| `web.undo.UndoController`, `UndoDesk`, `UndoPreview`, `UndoRequest`, `UndoSubmission` | app | `/changes/{id}/undo` (preview), `/changes/{id}/undo/confirm`, the confirming `POST` with its single-use token, `/undo/{id}` (result) and `/undo` (history); every page answers 404 without an `UndoDesk` bean, and the result and history pages read the audit through `JdbcUndoStore` |
| `web.PageActions`, `PageAction`, `UndoOverview` | app | Optional actions for the change and problem pages (the "Undo this change" card and the undo line next to **Accept…**) and the Undo rows of the settings page, supplied by an extension module |
| `web.ProStatus`, `web.CanaryOverview`, `web.RulesOverview` | app | Plain records an extension module supplies to the pages, so `app.web` never imports its code; `ProStatus` also says whether a Pro module is in the build at all |
| `edition.EditionAutoConfiguration` | app | An auto-configuration (outside the component scan) that supplies a `ProStatus` "not in this build" and the one-realm defaults (`check.FirstRealm`, `check.FirstRealmChecks`) when no extension module supplies them, and logs once at startup that Pro settings are ignored |
| `web.UiProperties` | app | Binds `canarealm.ui.*`; masks the password and the client secret in `toString()` |
| `web.security.WebSecurityConfiguration` | app | The one filter chain: what is open, form sign-in, sign-out, request cache, entry point, CSP and headers, session lifetime |
| `web.security.AdminAccount`, `AdminPasswordEncoder`, `LoginAttempts`, `LockingAuthenticationProvider`, `SignInFailureHandler`, `SignInEntryPoint`, `ExpiredFormHandler`, `SessionLifetimeFilter`, `LoginController` | app | The administrator account (bcrypt, noop or generated) and a dummy hash of the same cost for unknown user names; the lockout per user name and address with places reserved before the password check, the slowdown per user name, at most 4 password checks at once; `401` with `HX-Redirect` for htmx; forms of an ended session lead to the sign-in page; the sign-in and refusal pages |
| `web.security.SignInMethod` | app | The hook through which an extension module adds a sign-in method (Keycloak sign-in in the Pro module) to the filter chain |
| `storage.JdbcUiQueries`, `UiRows`, `WhoLines` | app | Read-only queries for the pages, returning plain records; the Who lines shared with the canary store |


Accepting a problem uses the same SQL guard as resolving one (`WHERE ... AND state = 'open'`), and a
"fixed" alert is only queued when that update changed a row. Whichever comes first wins, so a problem
accepted in the interface never gets a "fixed" alert later. Who accepted it, when and why are stored on
the problem row: `V4__problem_acceptance.sql` adds `accepted_at`, `accepted_by` and `accepted_reason`,
fills them for problems accepted earlier with `canarealm.problems.accepted`, adds a check that only
accepted problems have them, and adds the indexes the pages need. Accepting and, with the Pro undo, the
undo audit are the only things the pages write to the database; everything else they read through
`JdbcUiQueries` and `JdbcUndoStore`.

The database schema lives in `canarealm-app/src/main/resources/db/migration/` and is applied by Flyway.
The details of the snapshot format and the tables are in [snapshots.md](snapshots.md).

## Editions and extension points

Canarealm has two editions from one source:

- **The community source** ([iamtechavi/canarealm-community](https://github.com/iamtechavi/canarealm-community))
  holds `canarealm-core`, `canarealm-app`, the build, the lab, the deployment files and the docs. A build
  from it has the free features only and is Apache-2.0 throughout.
- **The official image** `ghcr.io/iamtechavi/canarealm` is built from the same source plus one closed
  extension module, the Pro module. Its features stay off without a license key.

The app never names an extension module. `settings.gradle.kts` includes every `canarealm-*` folder with a
build file, and the app build adds every sibling module that ships a Spring Boot
`AutoConfiguration.imports` file to its run-time class path only (`bootJar`, `bootRun`, Jib), never to its
tests (see [development.md](development.md#extension-modules)). The module registers its beans through
auto-configuration in a package outside `com.canarealm.app`, so the component scan never reaches it. The
app reads what a module supplies through these extension points, all optional:

| Extension point (app) | Read by | Without a module | What the Pro module supplies |
|---|---|---|---|
| `check.ExtraRules` | `SnapshotConfiguration` (the `RiskRules` bean) | the three free rules only | the nine Pro risk rules |
| `check.AfterCheck` | `CheckRunner` | nothing runs after a check | the token canary, after a stored change |
| `core.alert.Notifier` and `alert.OutboxSender` beans | `AlertConfiguration` (channel list and schedule) | e-mail only | Telegram, Slack, Microsoft Teams and PagerDuty; the PagerDuty sender also uses `storage.JdbcNotificationOutbox.queueClosings` to resolve replaced and accepted problems |
| `metrics.ScrapeRefresh` and Micrometer `MeterBinder` beans | the metrics filter chain (before a scrape) and Spring Boot's meter registry | the free metrics (checks, problems, changes, alerts, snapshot size) | the canary, undo, license and realm access metrics |
| `web.security.SignInMethod` | `WebSecurityConfiguration`, `LoginController`, `SettingsController` | the administrator password only | Keycloak sign-in |
| `web.ProStatusSource` (a `web.ProStatus` per request) | the page model, the dashboard, the canary, settings and problem pages | "not in this build" (from `edition.EditionAutoConfiguration`) | the license status, the "Licensed to" line, the banner, the license details and the feature list, which change while Canarealm runs |
| `keycloak.KeycloakClock`, `storage.JdbcAppState` | the settings page (Keycloak's clock); the Pro license clock | a note on the settings page when Keycloak's clock is off by more than a minute | the license time rules (see [license.md](license.md#the-clock)) |
| `web.CanaryOverview`, `web.RulesOverview` | the canary, dashboard and settings pages | placeholders | the canary settings; the Pro rules and limits |
| `web.undo.UndoDesk`, `web.PageActions`, `web.UndoOverview` | the undo pages, the change and problem pages, the menu and the settings page | no undo pages (404), no actions, no settings rows | Undo: the plan, the live check, the writer and the audit |
| `core.analysis.FixNotes` | `SnapshotConfiguration` (the `ChangeAnalyzer`) | no note | "it was undone in Canarealm by <user>, undo <id>" for the problems an undo fixes |
| `check.WatchedRealms`, `check.RealmChecks` | the scheduler, the pages, the health component, the canary and Undo | `check.FirstRealm` and `check.FirstRealmChecks`: the first realm only | every realm of the server while the license allows `all-realms`: the named realms, the realms the reader can list, the round with a few realms at a time |
| `realms.RealmAllowance` | `check.FirstRealm` (only the reason it gives when more realms are configured) | "this build has no Pro module, so it watches one realm" | "watching more than one realm needs a Canarealm Pro license" when the key has no `all-realms` |
| `web.realms.RealmOverviewSource` | `web.realms.RealmsController` (`/realms`), `web.PageModelAdvice` (the realm switcher), the dashboard (the other-realms line) | none: no switcher, no other-realms line, `/realms` redirects to `/` | the All realms overview (state, open problems, last check, last change and canary of each realm), the switcher entries with their counts and badges, and the line that points to other realms with problems |
| `realms.ExtraSecrets` | `config.KeycloakTargetConfiguration` (the known secrets of every redactor and masker) | the reader and canary secrets only | the canary secrets of other realms and the writer secret |
| `web.CanaryOverviews` | the dashboard, canary, All realms and settings pages | the canary of the first realm only | the canary settings of each realm |

The database schema is the same in both editions, including the canary tables, so a database can move
from a community build to the official image and back.

The boundary is enforced in three places:

- Gradle. `canarealm-core` has no project dependencies and only one library, Jackson 3, and the app has
  no dependency on any extension module. Repositories are declared only in `settings.gradle.kts`
  (`FAIL_ON_PROJECT_REPOS`), so a module cannot quietly add one.
- ArchUnit, in `canarealm-app/src/test/java/com/canarealm/app/ArchitectureTest.java`. Core must not use
  Spring or the app and may only use the JDK and Jackson; the app may only use its own libraries, the core
  and itself, so it can never name an extension module; no class besides the core and the app is on the
  app's test class path; storage must not know the alert channels or the web interface; only the web
  interface may use Spring Security; every controller lives in `com.canarealm.app.web`; the app builds the
  checks of one realm only (it never derives the target of another realm, builds the objects of a realm
  only in the bean methods that own them, has no other watched-realms or round class than `check.FirstRealm`
  and `check.FirstRealmChecks`, which hold no list of realms, runs no checks side by side, and leaves the
  data across realms to an extension module); and packages have no cycles. A control test
  checks that the same kind of rules do report real dependencies, so the rules cannot pass by checking
  nothing.
- The Pro module has an architecture test of its own, run in the official build: the app never depends on
  it, it is the only code that uses Pro classes, and every Pro bean sits behind the license gate.

## What is open and what is in the official image only

The rule is short: what customers pay for lives in the closed Pro module, everything else is open.

Open, in the community source:

- every free feature: one realm, snapshots, changes and their diff, the three free risk rules, problems,
  e-mail alerts and the web interface with the administrator account;
- what both editions share: the database schema (also the tables that only Pro features fill), the
  settings and their checks (also the settings of Pro features, so that a free build can say what it
  ignores), the page shells, and small extension points with free defaults;
- the docs, also the pages that describe Pro features.

Only in the official image, in the Pro module:

- the logic of each Pro feature: the token canary with its login and key set adapters, Telegram, Slack,
  Microsoft Teams (the Adaptive Card and the workflow rules) and PagerDuty (the events, the dedup keys and
  the resolves of closed problems), the Pro metrics,
  the nine Pro rules, Keycloak sign-in with roles, guided Undo and the license checks;
- watching more than one realm: working out which realms are watched, listing the realms of the server,
  building the checks of each realm, the round that checks several realms with a few at a time, the
  access states of found and lost realms, and the data across realms (the All realms page, the realm
  switcher and the dashboard line about other realms).

A build from the community source therefore watches the first realm and nothing else. There is no setting
or default to flip: the code that would watch a second realm is not in the source. When more realms are
configured, it says so once in the log, on the dashboard and in Settings, and the stored history of the
other realms stays readable. `ArchitectureTest` keeps it that way (see above).

## Pro features

A license grants Pro features by stable keys. `token-canary`, `chat-alerts`, `sso-and-roles`, `pro-rules`,
`guided-undo` and `all-realms` exist in the official image; the others are planned, and the list will change. A build from the
community source has none of them.

| Key | Feature |
|---|---|
| `token-canary` | The token canary (see [canary.md](canary.md)) |
| `chat-alerts` | Telegram, Slack, Microsoft Teams and PagerDuty alerts (see [alerts.md](alerts.md#telegram-and-slack), [Teams](alerts.md#microsoft-teams) and [PagerDuty](alerts.md#pagerduty)) |
| `pro-rules` | Nine more risk rules on the same `Rule` interface as the free rules (see [changes-and-rules.md](changes-and-rules.md#the-pro-rules)) |
| `all-realms` | Watch every realm of one Keycloak server from one installation: named realms or all the reader can list, a realm switcher and an All realms page, a token canary per realm (see [realms.md](realms.md)) |
| `multi-server` | Watch several Keycloak servers from one installation (planned) |
| `guided-undo` | Undo a stored change from the web interface: a checked preview, a confirmation (typed for deletions), targeted admin API steps through a separate writer client, and an audit trail (see [undo.md](undo.md)) |
| `custom-risk-rules` | Organisation-specific risk rules in addition to the built-in ones |
| `change-history-export` | Export the change and alert history for audits and compliance reports |
| `audit-report` | A report for auditors (planned). Business license keys already name it; this version lists it as "Not in this version of Canarealm" |
| `sso-and-roles` | Sign in to the web interface through Keycloak (OIDC) with a required role (see [web-ui.md](web-ui.md#keycloak-sign-in-pro)); later also separate roles for viewing, accepting and undoing |

## Configuration flow

1. Spring binds `canarealm.keycloak.*` into the record `KeycloakProperties`. Bean Validation reports
   missing values (`@NotNull`, `@NotBlank`, and `realm` unless `realms` names one). The realm settings
   become the record `realms.RealmSettings` (the first realm, the list without duplicates, the exclusions
   and the limit).
2. `KeycloakTargetConfiguration` converts it once, at startup, into the core record `KeycloakTarget`,
   which checks everything else (URL rules, minimum interval, whitespace in ids and secrets).
3. An invalid value becomes an `InvalidKeycloakConfigurationException`, and
   `InvalidKeycloakConfigurationFailureAnalyzer` (registered in `META-INF/spring.factories`) turns it
   into a short startup report instead of a stack trace.

Both records mask client secrets in `toString()`.

Before these steps, while Spring prepares the environment, `DataDirectoryEnvironmentPostProcessor` (also
registered in `META-INF/spring.factories`) makes `canarealm.data-dir` absolute, because H2 refuses a
relative path such as `data/canarealm`.

## Design decisions

The main technical choices and the reason for each. The details are in the other docs.

### Build

- **Two open Gradle modules (core, app) and optional extension modules.** The compiler enforces the
  open-core boundary, the community source builds and tests without the closed module, and the official
  build adds it without a change to the open code.
- **Gradle Kotlin DSL, convention plugins in `build-logic/`, one version catalog.** Build files are
  type-checked, shared settings live in one place, and versions are declared once.
- **The Spring Boot BOM as a Gradle `platform`, without the `io.spring.dependency-management` plugin.**
  Gradle does this natively.
- **Repositories only in `settings.gradle.kts` (`FAIL_ON_PROJECT_REPOS`).** A module cannot add a
  repository quietly.
- **Build cache, parallel builds and the configuration cache are on.** Builds are faster. Every task
  works with the configuration cache except the Jib image tasks, because Jib reads the project while it
  runs (see [development.md](development.md#container-image)); only `generateGitProperties` stays out of
  the build cache on purpose (see [development.md](development.md#version-and-build-info)).
- **The version comes from generated build metadata (`canarealm-version.properties`,
  `META-INF/build-info.properties`, `git.properties`), and the build info has no build time.** It is
  build metadata, not configuration, and the jar stays reproducible.

### Configuration and runtime

- **Runtime configuration only: environment variables or a mounted YAML file.** Customers run the
  official image, so one image must work for every installation. Nothing is replaced at build time.
- **`application.yml` imports one file per topic.** Each file stays small and easy to find.
- **Required values are empty in `keycloak.yml`.** An unconfigured installation stops at startup instead
  of talking to some Keycloak by accident.
- **All rules for the target live in the core record `KeycloakTarget`; a FailureAnalyzer turns a bad
  value into a short report.** One place for the rules, and one clear line for the user instead of a
  stack trace.
- **Error messages and logs never contain secrets or URL credentials.** Logs are often shared.
- **Startup never connects to Keycloak.** Canarealm starts and reports healthy while Keycloak is down.
- **Only `health` and `info` are exposed, with `show-details: never`.** Nothing sensitive is reachable
  over HTTP.
- **Logback, the Spring Boot default, configured only through `logging.*` properties.** No extra
  dependency and no Logback XML file; the console and file patterns live in `logging.yml`.
- **Logs go to stdout; a log file is opt-in.** Containers should log to stdout, and the platform collects
  the output.
- **Java records instead of Lombok.** Records give small immutable types without an annotation
  processor.

### Reading and storing snapshots

- **Snapshots come from single GET calls, not from `partial-export`.** `partial-export` needs
  `manage-realm`, which a monitor must never have.
- **The collector and the normaliser live in the core, behind the `KeycloakAdminApi` port.** The logic
  can be tested with a fake API, and the app only does HTTP and SQL.
- **The core uses its own Jackson 3 mapper.** `spring.jackson.*` settings must not change the canonical
  form.
- **A 403 on realm settings, clients, client scopes, default scopes or roles fails the check; a 403 on
  the optional sections marks them "not visible".** The incident lives in the first group, and "not
  visible" must never look like "empty".
- **Keyed maps, sorted sets, no ids, and order kept only where it matters.** The same realm must give the
  same hash in every installation.
- **Secrets are masked twice, by key name and by the configured secret values, and a document that still
  contains a configured secret is never stored.** Keycloak masks only the keys it knows.
- **H2 file by default, PostgreSQL through `SPRING_DATASOURCE_*`, one portable Flyway migration.** A
  single container needs no database server.
- **A snapshot is stored whenever its hash differs from the latest one; snapshot and change are written
  in one transaction.** Undoing a change is a change too, and there is never a change without its
  snapshot.
- **One Canarealm per database.** The only guard against overlapping checks is a lock inside the process,
  and H2's file lock covers the default setup.

### Changes, rules and alerts

- **A small keyed diff in the core instead of a JSON Patch library.** Every unordered list is already a
  keyed map, so a recursive comparison is enough, and the core keeps Jackson as its only dependency.
- **The diff uses the normaliser's list of set-like arrays; every other array is compared by position.**
  Order matters only where Keycloak keeps it, and one list of sets cannot drift apart.
- **A permission change is its own category, and the hidden section is not compared.** A lost reader
  permission must never look like deleted configuration.
- **The analysis runs after the snapshot and change are committed, as a listener of the recorder.** A
  failed analysis never loses a snapshot; it is recorded on the change and retried at the start of the
  next check, up to five attempts, and later changes wait for it so that problems are tracked in order.
- **Admin events are read through the existing admin API port, with epoch milliseconds, newest first and
  a hard cap.** No new adapter, no time-zone surprise, and a busy realm cannot slow a check without limit.
- **A resource index is stored per snapshot.** Events name resources by internal id; the previous index
  still knows a deleted resource.
- **Event representations and user events are never stored.** They can hold user data; the "Who" lines
  need only type, path, time and the caller.
- **Rules are pure functions of the previous document, the new document and the diff, with a resolve
  condition.** They are easy to test, and further rules follow the same interface. A resolve check
  answers open, fixed (with a reason), gone (the subject was deleted) or unknown, and a rule names the
  sections it reads, so a section the reader can no longer see never closes a problem.
- **Renames are found through the stored Keycloak ids and applied to the previous document before the
  diff.** A renamed client or scope is one "renamed" item instead of a deletion and a creation, and its
  open problems follow it.
- **One open problem per realm, rule and subject, enforced by the database.** A new change of a subject
  that has an open problem replaces it with a new problem and a new e-mail; the state to return to is kept.
  A rule merges the resolve data of the open problem into the new one (`Rule.carryOver`), and may rebuild
  the replacing finding from both (`Rule.replacing`, used by Pro rules to name everything that is still
  risky); if that fails, the tracker falls back to `carryOver` and adds a note to the change.
- **The three free rules live in the open-source core.** Anyone can read and test what they report; Pro
  rules implement the same `Rule` interface.
- **Pro rules reach the analyzer as an `ExtraRules` bean of the license-gated Pro module.**
  `SnapshotConfiguration` adds whatever `ExtraRules` exist to the free rules, so `app.check` never imports
  Pro classes, and without the license no Pro rule object exists. The list is fixed at startup.
- **Pro rules compare states, not diff paths, and report only a risky state that is new.** A section that
  becomes visible, an unrelated edit or a realm that was risky from the start opens nothing, and a fixed
  problem never reopens in the same step. Their causes are the real differences, so the alert's "What
  changed" lists the right change items.
- **Pro rules read only the snapshot.** Grants to users, groups and service accounts are not in it and stay
  out of reach; Canarealm stores no admin event bodies, so a rule cannot use them either.
- **E-mails go through an outbox written in the analysis transaction and sent by a separate fixed-rate
  task.** SMTP never slows or breaks a check, and an e-mail is never lost when the mail server is down.
- **An e-mail is rendered when its problem opens or is fixed, and stored with subject and body.** The
  sender needs no snapshot, and after a restart it sends exactly what was decided.
- **Retries back off from 30 seconds to 30 minutes over ten attempts, and the alert of a problem always goes
  before its "fixed" e-mail.** About two hours of mail server outage are covered, and the order never
  confuses a reader. Delivery is at least once, marked by an `X-Canarealm-Notification` header.
- **Mail alerts are off by default, use Spring Boot's `spring.mail.*`, and the mail health check is off.**
  An unconfigured installation never sends, the settings are the familiar ones, and an SMTP outage does not
  make Canarealm unhealthy.
- **Only `com.canarealm.app.alert` may use the mail APIs (ArchUnit).** New channels plug in next to the mail
  notifier without touching storage or the core.

### Pro features and the token canary

- **The Pro module verifies tokens with the JDK and adds no library to the application.** RSA,
  RSASSA-PSS and ECDSA are in the JDK, and the JWS and JWKS parsing needed for the canary is small; a JWT
  library would have been its only library besides the core and the Spring libraries the app already
  uses. The algorithm comes from an allow-list and must match the key type; `none` and HMAC are never
  accepted.
- **Pro features come as an extension module found by Spring Boot auto-configuration.** The app stays the
  same in both editions, and the module's beans arrive through small extension point types that the app
  defines.
- **One license gate, inside the Pro module.** Every Pro bean is created behind it, so without the license
  the Pro beans do not exist at all; the open code never checks a license or uses Pro classes. Which beans
  exist is decided once at startup by the signed key alone; whether a Pro feature works at a given moment
  (the end date, the grace period, a withdrawn license) is decided at run time, so a license can end and be
  renewed without a restart and without losing data. The key format and its check are in a small library
  of plain Java and Jackson inside the Pro module, see [license.md](license.md).
- **Failed and error are different outcomes.** A token with a valid signature but missing claims is the
  incident and opens a DANGER problem at once; no token or a bad signature says nothing about the realm,
  so only several errors in a row open a WARNING. A wrong issuer or a clock difference does not stop the
  content check once the signature is verified, so it cannot hide a broken token.
- **The canary has its own small problem policy instead of the change rules' tracker.** A failed run every
  five minutes must not send an alert every five minutes: one alert when the problem opens, none while it
  stays with the same or fewer broken expectations, a replacing DANGER when something else breaks, one
  "fixed" message when a run passes.
- **The canary runs right after a stored change, checks the realm once when it opens a DANGER, and once
  when it closes a DANGER without a change since the last failing run.** Keycloak applies a change to the
  next token, so the alert can name the change whichever of the two scheduled tasks runs first, and even
  when a check caught only part of an administrator's edits. The likely cause prefers the change whose
  DANGER is still open.
- **Expectations check presence and values, never the exact claim set, and the sentences never repeat a
  value from the token.** Keycloak adds claims on its own (for example when a client is saved in the
  admin console), and tokens hold personal and secret data. The token is never cached, logged or stored.
- **Each chat channel is one more outbox channel with its own sender.** Retries, ordering and "a slow
  channel never delays a check" come from the outbox; chat failures can never affect the canary, which
  only wakes the senders on another thread.
- **Chat messages are rendered from a short summary stored with each notification.** The e-mail stays the
  complete text; Telegram and Slack get their own escaping and limits at send time.
- **Bot tokens and webhook URLs never reach a log or an error column.** The chat HTTP client builds its
  error messages without the URL, settings are checked by Canarealm itself so that Spring's bind report
  cannot print them, and both values are redacted from every stored error. The same holds for the Teams
  workflow URL (and its `sig` value on its own) and the PagerDuty routing key.
- **Teams cards put every dynamic text into a plain text run.** Adaptive Card text blocks read Markdown,
  text runs do not, so a client or role name cannot add a link, bold text or a mention, and no escaping
  table is needed. Cards stay below 20 KB, and Canarealm keeps to about 25 cards in 5 minutes itself,
  because the workflow would otherwise throttle without telling the caller.
- **PagerDuty gets one dedup key per problem, `canarealm-<tag>-problem-<id>`.** The random tag, kept in
  `app_state`, separates installations on one service and survives restarts. A replaced problem resolves
  the old key and triggers a new one instead of reusing it, because a trigger on an open key only adds to
  the old alert, whose title and severity would stay. The new trigger goes out before the old resolve.
- **Closings that send no "fixed" message are caught up from the database.** Replaced and accepted
  problems, and problems closed while PagerDuty was off or the license was missing, get their resolve from
  one query at each PagerDuty run (closed problems with a sent or pending trigger and no resolve yet), so
  no close path had to change. FIXED problems keep getting their row in the same transaction as before.
- **While the license is paused, PagerDuty still resolves.** New triggers are marked failed like the other
  chat channels, but resolves go out, so no incident stays open for a problem that was fixed. A resolve for
  a key that never triggered does nothing at PagerDuty.
- **Metrics use a bearer token on the application port, not a localhost management port.** A port bound
  to localhost cannot be reached by Prometheus in another container, and a separate management port would
  move the health endpoints the probes use. The endpoint has its own stateless security chain (404 while
  metrics are off, 401 without the token) in front of the sign-in chain, which is unchanged.
- **Frequent events are counted in memory, everything else is read from the database before a scrape.**
  Check and canary runs are in-memory counters that start at 0 after a restart, as Prometheus expects;
  changes, alerts, undo runs, open problems and the snapshot size come from the database, cached for 15
  seconds, so they survive restarts and include every realm. Labels are only realm, severity, channel,
  outcome, phase, feature and state.

### Web interface

- **Server-rendered pages with Thymeleaf and htmx, no single-page app and no JavaScript build.** The pages
  work without JavaScript, the jar is the only artifact, and MockMvc tests can check the real HTML.
- **Every third-party file is in the jar.** The interface works without an internet connection, and the
  Content Security Policy can allow `'self'` only. htmx is configured without `eval`, inline styles and
  history copies.
- **One style sheet of Canarealm's own, no CSS framework.** The pages use a small, fixed set of parts
  (navigation, cards, tables, tags, messages, the diff). One file with colour tokens for the light and the
  dark theme is smaller than a framework plus overrides. The theme is set before the page is drawn by a
  tiny blocking script in the page head, so a dark page never flashes white; it is a file because the
  policy allows no inline script.
- **The before-and-after view is computed on the server with java-diff-utils and rendered as a table.** It
  needs no script, works with screen readers and under the strict policy, and every line is escaped like
  any other text. Each hunk is headed by its place in the snapshot, because the line `"roles": {` is
  usually far above the change.
- **One administrator password, kept as a way in next to Keycloak sign-in.** The incident Canarealm
  watches for removes the roles from every token of a realm, which would also lock administrators out of
  Keycloak sign-in.
- **The lockout key is the user name together with the address.** A lockout per user name alone would let
  anybody lock the administrator out. Per user name there is only a slowdown (a token bucket: 20 checks,
  then one every 12 seconds), which limits guessing from many addresses but never refuses a correct
  password for long. Each sign-in reserves its place before bcrypt runs, so parallel requests cannot get
  around the limit.
- **Keycloak sign-in is registered from the issuer without asking Keycloak.** Startup never connects to
  Keycloak, so Canarealm starts even while it is down. Roles are read from the ID token, the user info and
  the verified access token, because Keycloak puts them into the access token by default.
- **`/actuator/info` needs a sign-in.** It names the version and the commit; only the health endpoints are
  needed without one.
- **A strict Content Security Policy (`'self'` only, no inline scripts or styles) and a CSRF token on every
  form, which htmx sends as a header.** A page that shows realm configuration written by other people must
  not run anything from it; `TemplateSafetyTest` refuses unescaped output and inline code in every template.
- **Sessions end after 30 minutes without a request and at the latest after 12 hours.** The dashboard
  refreshes every 30 seconds, so without the upper limit an open tab would keep a session alive forever.
- **Accepting is stored on the problem row and uses the same guard as resolving.** There is no second
  table to keep in step, and an accepted problem can never get a "fixed" alert afterwards.

### Undo

- **The undo pages are served by the open web interface; the extension module supplies only the plan and
  the writes.** Every page keeps the same security rules, page model and template checks, and a build
  without the module answers 404 for every undo URL.
- **The open code never writes to Keycloak.** The admin API port has only `GET`, and architecture tests
  refuse any `PUT`, `PATCH`, `DELETE` or other method in the application, through `RestClient`, the JDK HTTP
  client or `HttpURLConnection`, and any use of `RestTemplate` or `WebClient`. The only `POST` through
  `RestClient` is the token request, and the only other one is the JSON webhook of the alert channels. The
  writer and its HTTP client live in the extension module, which allows only `POST`, `PUT` and `DELETE`.
- **The plan is computed again from the two stored snapshots, not parsed from the stored change items.**
  The full objects around each item are needed, and a plan that no longer matches the stored items (a newer
  version describing the change differently) is refused.
- **Small, targeted writes instead of a full restore.** Snapshots have no ids and no secrets, so a restore
  through Keycloak's partial import would re-create objects with new ids, drop users' role mappings and write
  masked secrets (measured). Each step writes only the fields it restores, through the narrowest endpoint.
  The one exception is the realm: a partial realm `PUT` resets the settings stored in the realm's attributes
  (CIBA, PAR, the device flow) and missing OTP fields, so the step also sends the current attributes, the
  device-flow fields and, when an OTP setting is restored, the whole OTP policy, read with the reader just
  before (measured: only the restored field changes).
- **Reads with the reader, writes with the writer.** The live check before the preview and again right
  before the first write uses the same collector and normaliser as a check, so it compares like with like,
  and the writer, which Keycloak gives real secrets, never reads.
- **A conflict refuses the whole undo, and every step is checked again right before its write.** An object
  that changed since the change could be overwritten; the preview names the step and the later change.
  Renames and objects re-created under the same name are found through Keycloak's ids, which the snapshots
  index.
- **An undo is rated like a change.** The planner runs the risk rules on the change the undo would make,
  with the open problems, the same way a check does. An undo that would open a problem, or bring back one
  that the change fixed, is shown with a banner and needs the realm name typed.
- **The undo holds the check lock from the first write to its own check.** A scheduled check never stores a
  half-written state, and the change the undo makes is the one its own check records, which is how the
  problem gets the "undone in Canarealm by" note without a second alert.
- **One undo per realm, enforced by the database, and a single-use confirmation bound to the plan's
  fingerprint.** Two administrators or a double submit cannot run two undos at once.

### Talking to Keycloak

- **The reader token uses HTTP Basic client authentication and is cached until 30 seconds before it
  expires; a 401 is retried once with a new token.** The secret never travels in a body or a URL, and
  every token request writes a Keycloak event.
- **JDK HTTP client over HTTP/1.1, timeouts from `spring.http.clients.*`, redirects not followed.** The
  JDK client would otherwise try an HTTP/2 upgrade on plain-HTTP Keycloaks, and a monitor must talk only
  to the configured address.

### Scheduling and tests

- **A fixed rate taken from `KeycloakTarget.checkInterval()`, and the recorder refuses to run twice at
  once.** Checks never overlap, the interval has one source, and with virtual threads a running check
  never holds back the e-mail sender (fixed-delay tasks would share one scheduler thread). With several
  realms the fixed-rate task runs a round, and a round is skipped while the last one still runs, because on
  virtual threads two fixed-rate runs can overlap.
- **Realms are checked one after another by default.** That keeps Keycloak's load the same as for one realm
  per check; `parallel-checks` allows up to four at once. Each realm has its own recorder, lock and error,
  so one slow or failing realm never blocks the others.
- **Several realms stay in the open code; only the permission to watch them is Pro.** The schema already
  keeps everything per realm, so both editions share the same tables and pages, and a database moves between
  them. The free edition watches the first realm and says so; the Pro module supplies the allowance, the
  realm listing and the canary of each realm.
- **One log line per check: `INFO` for changed and unchanged, `WARN` for failed.** Operators can follow
  checks with `grep`, and failures stand out.
- **JUnit Jupiter, AssertJ, ArchUnit, and a separate `integrationTest` suite wired into `check`.** Fast
  unit tests stay apart from tests that start the application or containers.
- **Integration tests fail without Docker instead of being skipped.** A green build must mean the
  snapshot cycle really ran against Keycloak.

### Image, deployment and releases

- **Jib builds the image, without a Dockerfile.** The layers come straight from Gradle's outputs, the
  creation time is the commit time, and the same commit gives the same digest. Pushing needs no Docker
  daemon.
- **A distroless Java 25 base, pinned by digest, and a health probe written in Java.** The image has no
  shell, no package manager and no `curl`, which leaves little to attack; the probe uses only `java.base`.
- **Non-root user, read-only root filesystem, data in `/data`.** The container needs no capability and
  no writable path besides its data and `/tmp`.
- **One replica, and `Recreate` in the Helm chart.** H2 locks its file, sessions and lockouts are in
  memory, and two instances on one database would store the same change twice.
- **Half of the memory limit for the heap.** Outside the heap Java needs about 210 MB (metaspace, code
  cache, threads), so the usual 75 % does not fit a small limit.
- **Development versions are never published.** The push task refuses `-SNAPSHOT` versions; a release
  takes its version from the git tag, and is tested at the `-SNAPSHOT` version of the same commit.
- **Keyless signatures, SBOMs and a vulnerability gate.** Users can check where an image came from with
  cosign alone, without a key from us; the release stops when a fixable HIGH or CRITICAL vulnerability is
  found. See [security.md](security.md#how-releases-are-built).
- **Deployment examples in the repository, checked by CI.** The Compose files and the Helm chart carry
  the release version (checked by the build), and CI lints and validates them on every push.
