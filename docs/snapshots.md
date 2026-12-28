# Snapshots

A snapshot is one copy of a realm's configuration, read through the Keycloak admin REST API by the
`canarealm-reader` client. Canarealm turns it into a canonical JSON document, hashes it with SHA-256 and
stores it only when the hash differs from the last stored one. This note explains what is read, how the
document is made stable, which secrets are masked, how it is stored, and which risk rules the data can
support. What happens after a new snapshot is stored (the comparison with the previous one, the readable
change items and the risk rules) is in [changes-and-rules.md](changes-and-rules.md).

Unless a line says otherwise, the facts below were measured on Keycloak 26.8.3 in the lab (see the end of
this note).

## One check, step by step

1. `ReaderTokenProvider` gets a token for `canarealm-reader` (client_credentials grant, client id and
   secret in an HTTP Basic header, never in the URL or the body). The token is kept until 30 seconds
   before it expires (half its lifetime for very short tokens). Every token request writes a
   `CLIENT_LOGIN` event in Keycloak, so a cached token keeps the event log small.
2. `RealmCollector` (core) reads every section listed below through the `KeycloakAdminApi` port.
   `RestKeycloakAdminApi` (app) implements the port with Spring's `RestClient`: JDK HTTP client, HTTP/1.1,
   connect timeout 5 s, read timeout 30 s, no redirects.
3. `RealmNormalizer` (core) masks secrets and builds the canonical document.
4. `CanonicalSnapshot` writes it as compact JSON with sorted keys and computes the SHA-256 of the UTF-8
   bytes. The stored `hash` is always the SHA-256 of the stored `content`.
5. `SnapshotRecorder` (core) compares the hash with the latest stored snapshot of the realm. Only a
   different hash creates a new `snapshot` row, plus a `change` row when there was a previous snapshot.
   Each check also writes one `check_run` row: `changed`, `unchanged` or `failed` (see
   [Rows written by a check](#rows-written-by-a-check) for the exceptions).
6. After a new snapshot and its change are stored, the change analysis compares the two documents and
   runs the risk rules (see [changes-and-rules.md](changes-and-rules.md)).

A 401 from the admin API is retried once with a new token. A second 401 fails the check with a hint
about the `kc-admin-api` scope and the base URL (see [reader-permissions.md](reader-permissions.md)).

## What is read

| Section | Requests | If the reader gets 403 |
|---|---|---|
| Realm settings | `GET /admin/realms/{realm}` | check fails |
| Clients | `/clients` (paged), then per client `/scope-mappings` and `/roles?briefRepresentation=false` (paged) | check fails |
| Client scopes | `/client-scopes`, then per scope `/scope-mappings` | check fails |
| Realm default client scopes | `/default-default-client-scopes`, `/default-optional-client-scopes` | check fails |
| Realm roles | `/roles?briefRepresentation=false` (paged) | check fails |
| Role composites | `/roles-by-id/{id}/composites` for every realm or client role with `composite: true` | check fails |
| Groups | `/groups?briefRepresentation=false` (paged), `/groups/{id}/children` (paged), `/default-groups` | "not visible" |
| Identity providers | `/identity-provider/instances` (paged), then `/{alias}/mappers` | "not visible" |
| Authentication flows | `/authentication/flows`, then `/flows/{alias}/executions` and `/authentication/config/{id}` | "not visible" |
| Required actions | `/authentication/required-actions` | "not visible" |
| Components | `/components` (user federation, LDAP mappers, key providers, client registration policies) | "not visible" |

All paths are relative to `/admin/realms/{realm}`. A 403 on a "check fails" section ends the check with
a message that names the missing `realm-management` role.

Notes:

- `partial-export` is not used. It needs `manage-realm`, which a monitor must never have.
- Protocol mappers come from the `protocolMappers` lists inside `/clients` and `/client-scopes`. The
  `/protocol-mappers/models` endpoints add default config keys that are not stored, so they are not
  used.
- Paged lists are read with `first` and `max=100` until a page is shorter than 100. Keycloak silently
  stops the identity provider list at 100 and `/groups/{id}/children` at 10 when no `max` is given, and
  `/roles` ignores `first` without `max`. If a server ignores `max` and sends more than 100 items, that
  answer is taken as the whole list. If it sends the same full page again (it ignores `first`), the check
  fails instead of storing a cut list, which would look like a big change. A list with more than 100,000
  items also fails the check.
- The realm settings must contain `accessTokenLifespan`. Without `view-realm` Keycloak answers 200 with
  only 5 fields. Such a cut-down answer fails the check and is never stored.
- Groups are "not visible" for the least-privilege reader (403). An empty `/groups` list is only trusted
  when `/groups/count` says 0, because `query-groups` alone gives an empty list for a realm with groups.
  Default groups are read only when groups are visible.
- A "not visible" section is left out of the document and listed in `notVisible`. If a section becomes
  visible or invisible, the hash changes, so a lost permission shows up as a change.
- Admin events and login events are never read for snapshots. After a new snapshot, the change analysis
  reads admin events to find who made the change (see
  [changes-and-rules.md](changes-and-rules.md#who-made-the-change)).
- The built-in `saml ecp` flow is not listed by `/authentication/flows`, so it is not in the snapshot.
- A 3xx answer is never followed (`spring.http.clients.redirects: dont-follow`). It fails the check with
  a hint about `canarealm.keycloak.url`, so a wrong scheme or context path shows up at once, and the
  reader's credentials are never sent to another address.
- If a client or client scope is deleted between the list call and its detail call, that check fails
  with HTTP 404. The next check reads a consistent realm again.

## The canonical document

Top-level keys:

```
format                    1 (the version of this layout)
realm                     realm settings
clients                   { clientId: client }
clientScopes              { name: client scope }
realmDefaultClientScopes  { default: [names], optional: [names] }
roles                     { name: realm role }
groups, defaultGroups     { path: group }, [paths]           only when visible
identityProviders         { alias: provider }                 only when visible
authenticationFlows       { alias: flow }                     only when visible
requiredActions           { alias: required action }          only when visible
components                { providerType: { key: component } } only when visible
notVisible                [section names]
```

Inside a client, `scopeMappings` holds the client's own (dedicated) scope and `roles` its client roles.
Inside a client scope, `scopeMappings` holds the roles that decide who may use the scope. That is where
the incident lives: `clientScopes.roles.scopeMappings.realm`.

Rules, all based on the lab measurements:

- Lists without a meaning for their order become objects keyed by a stable name: clients by `clientId`;
  client scopes, roles, protocol mappers and identity-provider mappers by `name`; identity providers,
  flows and required actions by `alias`; groups by `path`. Components are keyed by `name`, with
  ` [subType]` when there is a subtype and `parent/` when the parent is another component (LDAP
  mappers), because names repeat (two `Allowed Client Scopes` policies, anonymous and authenticated).
- If two entries still get the same key, they are sorted by their content and the later ones get
  ` #2`, ` #3`. The result does not depend on the order Keycloak used.
- Set-like lists are sorted, and duplicates are dropped: `redirectUris`, `webOrigins`, the client's
  `defaultClientScopes` and `optionalClientScopes`, the parts of the `post.logout.redirect.uris`
  attribute (split on `##`, sorted, joined again), `eventsListeners`, `enabledEventTypes`,
  `supportedLocales`, `requiredCredentials`, identity provider `types`, group `realmRoles` and
  `clientRoles`, and every component config list.
- Scope mappings become role names: `{ "realm": [names], "client": { clientId: [names] } }`. Composites
  have the same shape. Client roles are found by `containerId` and written under their `clientId`.
- Order is kept where it matters: the flattened flow executions (`level`, `index`, `priority`), realm
  preference lists such as `webAuthnPolicySignatureAlgorithms` and `otpSupportedApplications`, and
  multi-valued role attributes. The nested `authenticationExecutions` of a top-level flow are sorted by
  `priority`.
- Identifiers are removed: `id`, `containerId`, `internalId`, `flowId`, `parentId`, the `id` of mappers,
  roles, flows and configs, and the `identityProviderAlias` of an identity-provider mapper (it is already
  the key of its parent). Ids are stable over time but different in every installation. References are
  replaced by names: `authenticationFlowBindingOverrides` point to flow aliases, an execution's
  `authenticationConfig` id is replaced by the config itself (`configuration: {alias, config}`).
- `access` is removed from clients and groups. It describes the caller's rights, not the configuration.
- A client's `registeredNodes` (host to registration time) keeps only the sorted host names, and the sync
  times of user federation are removed (see the next section).
- A missing list or mapping is the same as an empty one: missing `protocolMappers` becomes `{}`, an empty
  scope-mapping answer `{}` becomes `{"realm": [], "client": {}}`, missing role `attributes` becomes `{}`.
- Object keys are sorted at every depth when the document is written. Core uses its own Jackson mapper
  for this, so Spring's `spring.jackson.*` settings cannot change the form.

The same realm imported into two different Keycloaks gives the same hash: the lab and the
Testcontainers Keycloak in the integration test both produced `2f32a6bb0a16...` for the pristine `shop`
realm and `5edb3c506fa5...` after the incident.

### Fields that change by themselves

The lab measurements found none. Every reader endpoint was fetched twice, 11 to 14 seconds
apart: 239 of 240 responses were byte-identical, and the only difference was `/events`, which Canarealm
does not read. A restart, a cache clear and unchanged `PUT`s did not change the configuration either.
The real noise was the order of lists, mainly `defaultClientScopes` and `optionalClientScopes` inside
`/clients`, which changed between two fetches for 9 of 10 clients in the pristine realm. Both measured
`/clients` responses are test fixtures in `canarealm-core/src/test/resources/com/canarealm/core/snapshot/`,
and a test proves that they give the same hash.

The lab has no LDAP server and no application that registers cluster nodes, so two fields that Keycloak
writes by itself could not show up there. They were found in the Keycloak 26.8.3 code instead, not
measured:

- **User federation sync times.** After every full or changed-users sync, Keycloak writes the time into
  the component config keys `lastSync_FULL`, `lastSync_CHANGED` and the older `lastSync`
  (`UserStorageSyncTask.updateLastSyncInterval`, then `RealmModel.updateComponent`).
  `UserStorageProviderSpi` declares these keys, so `GET /components` returns them. An LDAP provider that
  syncs changed users every 5 minutes would create a new snapshot every 5 minutes. Canarealm removes
  `lastSync` and every `lastSync_*` key from components of type `org.keycloak.storage.UserStorageProvider`.
  The sync settings themselves (`fullSyncPeriod`, `changedSyncPeriod`, ...) stay. Other component types
  keep a key with that name. `cacheInvalidBefore` is not written by Keycloak itself and stays too.
- **Cluster node registration.** A client application that uses node registration calls
  `/clients-managements/register-node` at startup and then again every registration period. Keycloak
  stores the current time for that host in the client's `registeredNodes` map
  (`ClientsManagementService.registerNode`), and `/clients` returns the map. Canarealm keeps only the
  sorted host names: a new or removed node is still a change, a re-registration is not.

So the removed fields are the caller-dependent `access`, the installation-dependent ids, the sync times of
user federation and the node registration times. `client.secret.creation.time` is kept: it changes only
when a secret is regenerated, which is a real and useful signal because the secret itself is masked.

One write side effect is worth knowing when two snapshots are compared: saving a protocol mapper unchanged
stores token switches such as `introspection.token.claim: "true"` that were missing. The next snapshot then
shows a new config key, although tokens do not change, because the stored value is the one Keycloak used
anyway. The change analysis compares the effective value of each switch, marks such keys as "no effect", and
the rules ignore them (see [changes-and-rules.md](changes-and-rules.md#changes-without-effect)).

## Secrets

Keycloak already masks known secrets for a `view-*` reader (`"**********"`): client secrets, rotated
secrets, the SMTP password, the identity provider `clientSecret`, the LDAP `bindCredential` and unknown
authenticator-config keys. Key-provider secrets are not returned at all. Canarealm adds two layers:

1. By key name, in every object at every depth: a value is masked when the key ends with `secret`,
   `password`, `passwd`, `passphrase`, `credential`, `privatekey`, `apikey`, `secretkey`,
   `secretrotated`, `accesstoken`, `apitoken`, `authtoken` or `bearertoken` (upper and lower case and
   every character other than letters and digits are ignored), or when its last word is `pwd`. Examples:
   `clientSecret`, `bindCredential`, `saml.signing.private.key`, `registrationAccessToken`,
   `client.secret.rotated`, `keystorePassword`, `apiToken`, `x-auth-token`. Not masked:
   `passwordPolicy`, `resetPasswordAllowed`, `requiredCredentials`, `client.secret.creation.time`,
   `jwt.credential.certificate`, `access.token.claim`, `storeToken`, `use.refresh.tokens`,
   `client_credentials.use_refresh_token`. `refreshtoken` is not an ending on purpose: it would hide the
   `use_refresh_token` switch.
2. By value: a string that equals the configured reader or canary secret is masked, wherever it is. A
   string that contains it is masked too when the secret is at least 8 characters long; shorter secrets
   would match too much ordinary text. Keycloak's generated secrets are 32 characters or longer. A canary
   secret that is not set (empty or blank) is no value to look for.

Masked values become `"**********"`. Empty strings, `null`, booleans and vault references
(`${vault.name}`) are kept, so "a secret is set" and "it moved to the vault" stay visible. Whole objects
are never replaced, and maps keyed by client ids (`clientRoles`, `clientMappings`) are not treated as
key names. Keys are never masked, so names such as the required action `UPDATE_PASSWORD` stay readable.
As a last guard the recorder walks every key and string value of the finished document with the same
rule and refuses to store a snapshot that still contains the reader or canary secret. Such a check is
recorded as `failed`.

Not masked, because Keycloak does not mark them as secret and Canarealm cannot know: hard-coded claim
values in protocol mappers, custom client and realm attributes, and the config of custom providers. The
public `jwt.credential.certificate` and `saml.signing.certificate` are kept on purpose, so certificate
changes stay visible.

Error messages are cleaned too: the configured secrets, values after `client_secret`, `password`,
`access_token` and `refresh_token`, and bearer tokens are replaced, and the text is cut to 2000
characters before it goes into `check_run.error_message` and the log.

## Limits

What a snapshot does not contain, or cannot guard against:

- **Role grants to users, groups and service accounts.** `/users/{id}/role-mappings`, `/roles/{name}/users`
  and every `/groups` call answer 403 to the least-privilege reader. So "realm-admin was given to the
  service account of client X" is not in the snapshot. What is covered and what is not is listed in
  [reader-permissions.md](reader-permissions.md#what-the-reader-cannot-see-admin-roles-of-users-groups-and-service-accounts).
- **Flow references while flows are not visible.** `authenticationFlowBindingOverrides` of a client point
  to flow ids. They become flow aliases only when the flows are readable. Without that, the raw ids stay:
  stable, but different in every installation.
- **The user profile configuration** (`GET /users/profile`, readable by the reader) is not collected yet.
  Its attribute permissions decide which user attributes users can edit, and protocol mappers can copy
  those attributes into tokens. It needs a new section and a new `format`.
- **The built-in `saml ecp` flow** (see above). It is readable by name, but adding it changes the
  document, so it waits for a new `format` too.
- **One Canarealm per database.** The guard against two checks at once is a lock inside one process. Two
  Canarealm instances on the same PostgreSQL database could both store the same new snapshot and change.
  With H2 the file lock already stops a second instance.

## Storage

Flyway migration `canarealm-app/src/main/resources/db/migration/V1__snapshots.sql` creates the four tables
below. `V2__changes_problems_alerts.sql` adds the change items, admin events, problems and the e-mail
outbox, described in [changes-and-rules.md](changes-and-rules.md#what-is-stored) and
[alerts.md](alerts.md#what-is-stored). `V3__token_canary.sql` adds the token canary's runs and failed
expectations ([canary.md](canary.md#what-is-stored)) and the short chat form of each alert.
`V4__problem_acceptance.sql` records who accepted a problem, when and why, and `V5__undo.sql` the undo
audit (`undo_run`, `undo_step`, see [undo.md](undo.md#audit-and-logs)). `V6__app_state.sql` adds
`app_state`, a few named values of Canarealm itself, which the license clock uses (see
[security.md](security.md#what-canarealm-stores) and [license.md](license.md#the-clock)). The web interface reads these
tables to show the snapshots of each change side by side ([web-ui.md](web-ui.md#a-change-changesid)).
The same SQL runs on H2 (PostgreSQL mode) and PostgreSQL. It avoids `JSONB`, `SERIAL`, `ON CONFLICT` and
`MERGE`.

| Table | Columns |
|---|---|
| `realm` | `id`, `server_url`, `name`, `created_at`; unique `(server_url, name)` |
| `snapshot` | `id`, `realm_id`, `captured_at`, `hash` (64 hex characters), `content` (canonical JSON, `TEXT`) |
| `change` | `id`, `realm_id`, `previous_snapshot_id`, `new_snapshot_id`, `detected_at`; one change per new snapshot (unique `new_snapshot_id`). Its items are in `change_item` |
| `check_run` | `id`, `realm_id`, `started_at`, `finished_at`, `outcome` (`unchanged`, `changed`, `failed`), `snapshot_id`, `error_message` (at most 2000 characters) |

- A `realm` row is created by the first check of that server URL and realm name.
- Timestamps are `TIMESTAMP WITH TIME ZONE` in UTC, with microseconds.
- A pristine snapshot of the lab realm is 63,147 characters; the incident adds 212. Rows are written only
  on a change, so the table grows slowly even for large realms.

### Rows written by a check

| What happened | `snapshot` | `change` | `check_run` |
|---|---|---|---|
| First successful check of a realm | 1 new row | none | `changed`, `snapshot_id` = the new snapshot |
| Hash equals the latest stored snapshot | none | none | `unchanged`, `snapshot_id` = the latest snapshot |
| Hash differs from the latest stored snapshot | 1 new row | 1 new row (latest to new) | `changed`, `snapshot_id` = the new snapshot |
| Keycloak unreachable, a needed role missing, a cut-down or cut list, or a secret left in the document | none | none | `failed`, with a cleaned `error_message` |
| The database cannot be reached | none | none | none; only a `WARN` log line `Check - of realm ...` |
| Another check is still running (the scheduler never does this; only a second caller can) | none | none | none; only an `INFO` log line "skipped" |

- A check run is inserted when the check starts (no outcome yet) and updated when it ends, so a run that
  was cut off by a crash stays visible without an outcome.
- A snapshot and its change row are written in one transaction. If that fails, neither is stored and the
  run is `failed`.
- When a change is undone, the new snapshot has the same hash as an older one. That is still a new
  snapshot and a new change, because the realm changed twice. In the lab, snapshot 1 and snapshot 3 both
  have the pristine hash.

How to look at the stored rows is in [configuration.md](configuration.md#looking-into-the-h2-file).

## What the snapshot covers for the risk rules

Canarealm has 12 risk rules (see [changes-and-rules.md](changes-and-rules.md#the-risk-rules)). Rules 1 to
3 are free: `scope-mapping`, `default-scope-removed` and `protocol-mapper`. Rules 4 to 12 are Pro features:
`wildcard-redirect-uri`, `legacy-grant-enabled`, `client-made-public`, `brute-force-off`,
`lifetime-increased`, `admin-role-granted`, `password-or-otp-weakened`, `ssl-not-required` and
`identity-provider`. They read only the snapshot; none of them needs a reader role beyond the ones below.
Each rule was checked against the canonical document. Paths use the keys of the document: `<clientId>`,
`<scope>`, `<role>` and `<alias>` stand for a key, and `*` for every field with that prefix.

| # | Rule | Where it is in the snapshot | Coverage | Reader role |
|---|---|---|---|---|
| 1 | A role is added to a client scope's scope mapping, or the `roles` scope or its mappers change | `clientScopes.<scope>.scopeMappings.realm` and `.client.<clientId>`; `clientScopes.roles.protocolMappers` and `.attributes`; a client's dedicated scope in `clients.<clientId>.scopeMappings`. To judge who is hit: `roles.<role>.composites`, `realm.defaultRole`, `roles.default-roles-<realm>.composites` | Full, but who holds a role cannot be read | `view-clients`, `view-realm` |
| 2 | A default client scope is removed from a client or the realm | `clients.<clientId>.defaultClientScopes` and `.optionalClientScopes`; `realmDefaultClientScopes.default` and `.optional` | Full | `view-clients` |
| 3 | A protocol mapper is deleted or changed | `clients.<clientId>.protocolMappers.<name>`, `clientScopes.<scope>.protocolMappers.<name>`; also `identityProviders.<alias>.mappers` and the LDAP mapper components | Full; mind the `introspection.token.claim` side effect above | `view-clients` |
| 4 | A wildcard redirect URI is added | `clients.<clientId>.redirectUris`, `.webOrigins`, `.attributes."post.logout.redirect.uris"`, `.rootUrl`, `.baseUrl`, `.adminUrl`; the `Trusted Hosts` client registration policies in `components` | Full | `view-clients` |
| 5 | Direct access grants or the implicit flow are turned on | `clients.<clientId>.directAccessGrantsEnabled`, `.implicitFlowEnabled`, the device and CIBA switches in `.attributes` (`oauth2.device.authorization.grant.enabled`, `oidc.ciba.grant.enabled`); `realm.directGrantFlow` and `clients.<clientId>.authenticationFlowBindingOverrides` | Full | `view-clients` |
| 6 | A confidential client becomes public | `clients.<clientId>.publicClient`, `.bearerOnly`, `.clientAuthenticatorType`, `.secret` (masked, but present or absent), `.attributes."client.secret.creation.time"` | Full | `view-clients` |
| 7 | Brute-force detection is turned off | `realm.bruteForceProtected`, `.bruteForceStrategy`, `.permanentLockout`, `.failureFactor`, `.maxTemporaryLockouts`, `.waitIncrementSeconds`, `.maxFailureWaitSeconds` | Full | `view-realm` |
| 8 | A token or session lifetime goes above a limit | `realm.accessTokenLifespan*`, `.ssoSession*`, `.clientSession*`, `.clientOfflineSession*`, `.offlineSession*`, `.accessCodeLifespan*`, `.actionTokenGeneratedBy*`, `.revokeRefreshToken`, `.refreshTokenMaxReuse`; per-client overrides in `clients.<clientId>.attributes` (`access.token.lifespan`, `client.session.idle.timeout`, `client.session.max.lifespan`, ...) | Full | `view-realm`, `view-clients` |
| 9 | An admin role (`realm-admin`, `manage-users`, ...) is given to a user, group or service account | Only indirect signs: `roles.<role>.composites` and `clients.<clientId>.roles.<role>.composites`; `realm-management` roles in `clients.<clientId>.scopeMappings` and `clientScopes.<scope>.scopeMappings`; `clients.<clientId>.fullScopeAllowed` and `.serviceAccountsEnabled`; identity provider mappers and LDAP role mappers; `realm.adminEventsEnabled`, `.adminEventsDetailsEnabled`, `.adminPermissionsEnabled` | **Partial** (see below) | `view-realm`, `view-clients` |
| 10 | The password policy is weakened, or OTP is made optional | `realm.passwordPolicy` (missing means no policy), `realm.otpPolicy*`, `realm.requiredCredentials`, `requiredActions.CONFIGURE_TOTP`, the `requirement` of each step in `authenticationFlows.<alias>.executions`, `realm.browserFlow`, `realm.directGrantFlow`, `clients.<clientId>.authenticationFlowBindingOverrides` | Full, except the hidden `saml ecp` flow | `view-realm`, `view-clients` |
| 11 | "SSL required" is set to none | `realm.sslRequired` | Full | `view-realm` |
| 12 | An identity provider is added or changed | `identityProviders.<alias>` (its `config` with `clientSecret` masked) and `identityProviders.<alias>.mappers` | Full | `view-identity-providers` |

If a reader role is missing, a "check fails" section stops every check, and an optional section
(identity providers, flows, required actions, components) shows up in `notVisible` instead.

### What needs permissions Canarealm will not take

Rule 9 stays partial on purpose. The missing data needs rights that a monitor must not have:

| Data | Needs | Canarealm |
|---|---|---|
| Role mappings of users and service-account users, and the members of a role | `view-users` or `query-users` | never asks for them |
| Groups, group role mappings and default groups | `view-users`, or the customer's fine-grained admin permissions v2 opt-in ("Groups: view") | `view-users` never; the opt-in is documented but not offered yet |
| `partial-export` | `manage-realm` (and `query-groups` for groups) | never |
| Plain client secrets (`/clients/{id}/client-secret`) | manage rights on the client | never |
| Admins of the `master` realm | a reader in the `master` realm | out of scope |
| Fine-grained admin permissions themselves | not measured | not read |

Admin events could fill part of the gap without extra rights: with `view-events` and admin events turned on
in the realm, a role grant shows up as a `REALM_ROLE_MAPPING` or `CLIENT_ROLE_MAPPING` event. Canarealm
does not read admin events for snapshots; the change analysis reads them only to say who made a change it
sees, drops events about users, and stores no event representations. The Pro rule `admin-role-granted`
therefore covers the composite and default roles, identity provider mappers and dedicated scopes, and does
not see grants to users, groups or service accounts. Details are in
[reader-permissions.md](reader-permissions.md#what-the-reader-cannot-see-admin-roles-of-users-groups-and-service-accounts).

## Lab measurements

The measurements behind these rules were made with the `canarealm-reader` token against the lab: a
pristine import of `shop-realm.json` fetched twice; the realm with extra identity providers, an LDAP
provider, SMTP settings, extra roles, scopes, mappers, subgroups and a copied flow, fetched several
times and after a restart, a cache clear and unchanged updates; the incident before, during and after
`break-tokens.sh` / `fix-tokens.sh --delete-role`; and a bulk realm with 120 clients, 120 roles, 112
identity providers and 113 groups for paging. The partial export of the admin account was used only as a
reference: the integration test checks that every scope mapping, client, client scope, realm role,
client role, role composite, client default and optional scope, realm default scope, required action and
top-level flow in Canarealm's snapshot matches the partial export.
