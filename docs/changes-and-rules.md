# Changes and rules

When a check stores a new snapshot, Canarealm compares it with the previous one, turns every difference
into a readable change item, looks up who made it in the realm's admin events, runs the risk rules, and
keeps track of the problems they find. This note explains each step. How snapshots are read and stored is
in [snapshots.md](snapshots.md). How problems become alerts is in [alerts.md](alerts.md). The token canary,
which opens problems of its own, is in [canary.md](canary.md). The settings are in
[configuration.md](configuration.md).

Unless a line says otherwise, the facts below were measured on Keycloak 26.8.3 in the lab.

## After a new snapshot, step by step

1. **Resource index.** The ids of the raw read (clients, client scopes, protocol mappers, roles, flows,
   components, identity providers and the realm itself) are stored with their canonical path in
   `snapshot_resource`. The snapshot has no ids, but admin events name resources by id, and the index of
   the previous snapshot still knows a resource that was deleted.
2. **Renames.** A client, client scope, role, protocol mapper or identity provider whose Keycloak id is the
   same as before but whose name changed is a rename. The previous document is rewritten to the new names
   first, so a rename is one item and not a deletion plus a creation (see [Renames](#renames)).
3. **Diff.** The new document is compared with the previous one (see [The diff](#the-diff)).
4. **Change items.** Each difference becomes a change item with a plain sentence. Related differences are
   grouped (see [Change items](#change-items)).
5. **Who.** If the realm has admin events turned on, Canarealm reads the admin events of the time window
   and attaches the matching ones to each item (see [Who made the change](#who-made-the-change)).
6. **Rules.** The risk rules look at the previous document, the new one and the diff (see
   [The risk rules](#the-risk-rules)). Their findings become problems. The three free rules always run;
   the nine Pro rules run only with a Canarealm Pro license.
7. **Problems.** Open problems follow renames, open problems whose dangerous state is gone are resolved,
   a new change of a subject that already has an open problem replaces that problem, and other findings
   open new problems (see [Problems](#problems)).
8. **Outbox.** For every opened and every fixed problem, one notification is queued per alert channel
   that is on (e-mail, and with a Pro license Telegram, Slack, Teams and PagerDuty). The change items, events, problem
   updates and queued notifications are written in one database transaction. The admin events are read
   before that transaction starts.
9. **Sending.** A separate scheduled sender per channel sends the queued notifications, with retries (see
   [alerts.md](alerts.md)). A slow or broken mail server or chat service never delays or breaks a check.
10. **Token canary.** With a Pro license, a check that stored a change runs the token canary right away,
    so a change that breaks tokens is confirmed by a test login (see [canary.md](canary.md)).

The first snapshot of a realm is the baseline: only its resource index is stored, nothing is compared and
no rule runs. A check that finds nothing new stores nothing, so it never creates a problem or an e-mail.

### The check log line

The check log line ends with a summary of the analysis:

```
Check 3 of realm 'shop': changed, new snapshot 2 (hash 5edb3c506fa5) after snapshot 1, change 1, 495 ms: 2 change items, admin events read, problems opened 1, resolved 0
Check 6 of realm 'shop': changed, new snapshot 3 (hash 2f32a6bb0a16) after snapshot 2, change 2, 429 ms: 2 change items, admin events read, problems opened 0, resolved 1
```

`replaced N` and `moved N` are added when problems were replaced or followed a rename, and a note in
brackets when something needs attention (for example `more than 1000 admin events in the window; only the
newest 1000 were read`).

### When the analysis fails

If the analysis fails (for example the database is briefly unavailable), the snapshot and the change are
still stored and the check stays `changed`. The line ends with `analysis failed (attempt 1 of 5, retried
at the next check): <reason>` and is logged as `WARN`, and the reason is stored in `change.analysis_error`.
The analysis is not lost:

- At the start of every check, Canarealm analyses every change again whose analysis failed or never ran
  (also after a crash between storing the snapshot and the analysis), oldest first. The line then contains
  `change 1 analysed again: ...`, and the e-mails are queued as if nothing had happened.
- While an earlier change is not analysed, a new change waits (`analysis postponed: change 1 is not
  analysed yet`), so problems are always tracked in the order of the changes.
- After five failed attempts a change is given up (`... was given up after 5 attempts`), so one broken
  change cannot block the later ones. `change.analysis_attempts` counts the attempts.

## How two snapshots are compared

### Renames

The canonical document has no ids, but the resource index of each snapshot maps Keycloak ids to canonical
paths. An id with a new path, while the old path is gone and the new one is new, is a rename. This covers
clients (`clientId` can be edited), client scopes, realm and client roles, protocol mappers, identity
providers and their mappers. A protocol mapper that was deleted and created again under another name with
exactly the same settings counts as a rename too.

Before the diff, the previous document is rewritten to the new names, including every reference: the
default and optional scope lists, role scope mappings, composite roles and group role mappings. The diff
then shows one item ("Client 'shop-web' was renamed to 'shop-portal'") plus any real change made with the
rename, the rules see no deletion, and open problems of the renamed object follow it to its new name.

### The diff

The diff is a small keyed recursive comparison in the core, written for the canonical document. It needs
no extra library.

| Part of the document | How it is compared |
|---|---|
| `format` | First. A different `format` means a new Canarealm version changed the layout. The change gets one item, the snapshot becomes the new baseline, and no rule runs. |
| `notVisible` | A section that becomes invisible, or visible again, is one **permission** item ("Canarealm can no longer read the identity providers of this realm ..."). The section's content is not compared, so a lost permission never looks like deleted identity providers. |
| Objects (clients by `clientId`, client scopes, roles, mappers by name, ...) | Key by key. A key on one side only is one difference for the whole object: a new client is one item, not one per field. |
| Set-like arrays | As sets: each added or removed element is one difference. A missing list counts as empty, so a client-role scope mapping that appears for the first time is "role added", not "list added". |
| Every other array | By position. Equal length: each changed position is reported. Different length: one change of the whole array. |

The core knows which arrays are sets from the same list the normaliser uses to sort them
(`snapshot.CanonicalLayout`), so the two can never disagree. Order-sensitive arrays, such as the flow
executions, keep their order and are compared by position. Both documents are parsed from the stored
text, so number types can never cause a false difference.

### Changes without effect

Saving an object unchanged can add keys that change nothing. For the token switches of a protocol mapper,
Canarealm compares what Keycloak 26.8.3 actually does with a missing key (read from its
`OIDCAttributeMapperHelper` and the mappers that override it):

| Key | Missing means |
|---|---|
| `access.token.claim` | `false`; `true` for the `oidc-audience-resolve-mapper` and `oidc-allowed-origins-mapper` types |
| `introspection.token.claim` | the value of `access.token.claim`; `true` for the two types above |
| `id.token.claim`, `lightweight.claim`, `access.tokenResponse.claim` | `false` |
| `userinfo.token.claim` | the value of `id.token.claim` |

A switch that is added, removed or changed without changing its effective value is noise: the item says
"(no effect: Keycloak's default)", and the rules ignore it. So adding `introspection.token.claim = "true"`
next to `access.token.claim = "true"` is noise, but adding `userinfo.token.claim = "true"` to a mapper
without `id.token.claim` is a real change (the claim appears in the userinfo answer). The realm attributes
`clientSessionIdleTimeout`, `clientSessionMaxLifespan`, `clientOfflineSessionIdleTimeout`,
`clientOfflineSessionMaxLifespan` = `"0"` and `scimApiEnabled` = `"false"`, added by saving the realm
unchanged, are noise too.

## Change items

Every item has a category (`realm`, `permission` or `format`), a kind (`added`, `removed`, `changed`), a
JSON Pointer to the changed part, the value before and after (already masked, as stored in the snapshot)
and a sentence. Examples from the lab:

| Change | Sentence |
|---|---|
| `break-tokens.sh` | Role SALES_MANAGER was added to the realm scope mapping of client scope 'roles' |
| | Realm role SALES_MANAGER was created |
| `fix-tokens.sh --delete-role` | Role SALES_MANAGER was removed from the realm scope mapping of client scope 'roles' |
| | Realm role SALES_MANAGER was deleted |
| client-role scope mapping | Client role orders:read of client 'shop-api' was added to the scope mapping of client scope 'roles' |
| redirect URI | Client 'shop-web': redirect URI 'https://shop.example.com/*' was added |
| realm setting | Realm setting 'bruteForceProtected' changed from false to true |
| client default scope | Client scope 'roles' was removed from the default client scopes of client 'shop-web' |
| realm default scope | Client scope 'roles' was removed from the realm default client scopes |
| new client | Client 'partner-portal' was created |
| mapper settings | Client scope 'roles': protocol mapper 'realm roles' was changed: 'access.token.claim' changed from 'true' to 'false'; 'claim.name' changed from 'realm_access.roles' to 'roles' |
| deleted mapper | Client scope 'roles': protocol mapper 'realm roles' was deleted |
| many values | Realm setting 'enabledEventTypes': 102 values were added ('AUTHREQID_TO_TOKEN', 'AUTHREQID_TO_TOKEN_ERROR', 'CLIENT_DELETE' and 99 more) |
| rename | Client 'shop-web' was renamed to 'shop-portal' |
| | Client scope 'email': protocol mapper 'email verified' was renamed to 'email-verified' |
| component setting | Component 'rsa-generated': setting 'config.priority' changed from '100' to '200' |
| lost permission | Canarealm can no longer read the identity providers of this realm: the reader account lost a permission (it needs the realm-management role view-identity-providers). This is not a change of the realm itself |
| new format | The snapshot format changed from 1 to 2 after a Canarealm upgrade. This snapshot is the new baseline, and no rules were run for it |

Grouping, so that one action reads as one line:

- A new or deleted object is one item ("Client 'partner-portal' was created", not 37 field items).
- All differences inside one protocol mapper are one item.
- More than 5 values added to (or removed from) one list are one item.
- A component setting whose single value is replaced is one "changed" item.

Anything without a specific sentence gets a generic one, for example "Client 'shop-web': setting
'attributes.canarealm.test' was set to 'on'". Long names are shortened.

Values of `claim.value`, `attribute.value` and of every key that looks like a secret are never repeated in
a sentence ("protocol mapper 'tenant' was changed: 'claim.value' changed"), because hard-coded claim values
are not masked in the snapshot.

## Who made the change

Admin events are Keycloak's audit log of admin API calls. Canarealm can read them when the reader has the
`realm-management` role `view-events` and the realm has them turned on (`adminEventsEnabled`, in the admin
console under Realm settings > Events > Admin events settings).

### How the events are read

- `GET /admin/realms/{realm}/admin-events?dateFrom=<ms>&dateTo=<ms>&direction=desc&first=<n>&max=100`, with
  epoch milliseconds (both bounds are inclusive; a `yyyy-MM-dd` date would be read in the server's time
  zone), paged until a short page, at most 1000 events per change (the newest ones), de-duplicated by event
  id. When the window holds more, the change gets the note "more than 1000 admin events in the window".
- The window starts 30 seconds before the start of the last successful check and ends 5 seconds after the
  new snapshot was taken. The margin covers clock differences between Keycloak and Canarealm and changes
  made while a check was reading. Events after the last check are preferred; events inside the margin are
  used only for items that have no other match.
- Admin events are read only when the change has at least one realm item. A change with only a permission
  or format item reads none.

### How events are matched to items

- `resourcePath` names clients, client scopes and mappers by internal id. Canarealm turns the ids into
  canonical paths with the resource index of the new snapshot and, for deleted resources, of the previous
  one. Roles and identity providers are named by name.
- Deleting a role that is still mapped writes only one event (`DELETE REALM_ROLE`); the cascaded removal of
  the mapping has none. That event is attached to both items. A mapper delete event that can no longer be
  resolved is matched to the removed mapper of the same client or client scope.
- `CREATE` events are never matched to removals and `DELETE` events never to additions.
- Events can exist without a change (an unchanged save) and changes without an event (a cascade).

### What is shown

In an e-mail, each matched event becomes two lines under the item. The second line is the raw event, with
ids replaced by names from the resource index:

```
Who: added at 2026-12-21 06:32:44 UTC by an administrator of another realm (usually the master realm), through client id <client id> (realm id <realm id>)
  Admin event: CREATE REALM_SCOPE_MAPPING on client scope 'roles' > realm scope mapping
```

The caller is named as follows:

| Caller | Shown as |
|---|---|
| A client of the watched realm, for example a service account | `by client 'probe-ci' of this realm` (by id when the name is unknown) |
| An admin of another realm, usually `master` (the reader cannot read that realm) | `by an administrator of another realm (usually the master realm), through client id <id> (realm id <id>)` |
| An event without a client id | `by an unknown caller` |

The admin's user id and the IP address are never shown.

### What is stored and what is not

Kept in `change_event`: event id, time, operation type, resource type, resource path, and from
`authDetails` the realm id, client id, user id and IP address, so that an operator can trace a change.

Never stored, logged or sent:

- the event `representation` (the request body). It can hold user names, e-mail addresses and hard-coded
  claim values;
- events about users: `resourceType` `USER`, `USER_LOGIN_FAILURE`, `USER_SESSION`, `GROUP_MEMBERSHIP` or
  `ORGANIZATION_MEMBERSHIP`, or a path with a `users` or `members` segment. They are dropped as soon as they
  are read.

### When admin events are off or not readable

When nothing matches, the item says why:

| Situation | Text |
|---|---|
| Admin events are off in the realm | Who: unknown, admin events are off in this realm |
| Admin events were off before the change and are on now, and no event matches (turning them on is not recorded) | Who: unknown, admin events were off in this realm when the change was made |
| The reader has no `view-events` (HTTP 403) | Who: unknown, Canarealm cannot read admin events (the reader needs the realm-management role view-events) |
| The read failed | Who: unknown, the admin events could not be read |
| Events are on, but none matches | Who: unknown, no matching admin event was found (the change was made outside the admin API, or its events expired; see the realm attribute adminEventsExpiration) |
| A permission or format item | Who: not looked up for this kind of change |

The change is reported and the rules run in every case; only the "Who" line is missing.
`change.admin_events` records how the events were read: `read`, `off`, `denied`, `failed` or `skipped`.

## The risk rules

A rule is a pure function of the previous document, the new document and their diff. It returns
findings: rule id, severity (DANGER or WARNING), a stable subject key, title, explanation, suggested fix,
the differences that caused it, and data for its resolve condition. The resolve condition is checked
against every later snapshot and answers *open*, *fixed* (with a reason, shown in the "fixed" e-mail),
*gone* (the subject was deleted) or *unknown*. Every rule names the document sections it reads; while one
of them is not visible to the reader, the rule's problems stay open. The three free rules are open source
and live in the core (`com.canarealm.core.rules`). The nine Pro rules use the same interface and run only
with a Canarealm Pro license (see [The Pro rules](#the-pro-rules)).

| # | Rule id | Catches | Severity | Edition |
|---|---|---|---|---|
| 1 | `scope-mapping` | A role added to a client scope's scope mapping; changes of the `roles` scope | DANGER / WARNING | Free |
| 2 | `default-scope-removed` | A default client scope removed from the realm or clients, or deleted | DANGER / WARNING | Free |
| 3 | `protocol-mapper` | A protocol mapper deleted or changed | DANGER / WARNING | Free |
| 4 | `wildcard-redirect-uri` | A wildcard redirect URI on a client | DANGER (WARNING for loopback and app addresses) | Pro |
| 5 | `legacy-grant-enabled` | Direct access grants or the implicit flow turned on | WARNING | Pro |
| 6 | `client-made-public` | A confidential client made public | DANGER | Pro |
| 7 | `brute-force-off` | Brute-force detection turned off | DANGER | Pro |
| 8 | `lifetime-increased` | A token or session lifetime raised above its limit | WARNING | Pro |
| 9 | `admin-role-granted` | An admin role added to the default roles, another role, an identity provider mapper or a dedicated scope | DANGER / WARNING | Pro |
| 10 | `password-or-otp-weakened` | The password policy weakened, or one-time codes (OTP) asked for less | WARNING | Pro |
| 11 | `ssl-not-required` | Require SSL set to none | DANGER | Pro |
| 12 | `identity-provider` | An identity provider added, turned on or changed | WARNING | Pro |

Words used below:

- **Default scope:** a realm default client scope, or a default client scope of at least one client.
- **Optional scope in use:** an optional client scope of at least one client. The realm's optional list
  alone does not count, because it only seeds new clients.

### `scope-mapping`

**What it catches.**

1. A realm or client role is added to the role scope mapping (the Scope tab) of a client scope.
2. Any change of the `roles` client scope itself: a protocol mapper deleted, added or changed, another
   setting changed, or the scope deleted. Its description, consent texts, GUI order and renames are
   ignored, and so are changes without effect.

**Why it matters.** A client scope without role scope mappings applies to every user and service account.
Once it has one, Keycloak applies the scope only to those who hold one of the mapped roles (directly,
through a group or through a composite role). Everyone else silently loses the whole scope in new and
refreshed tokens: its mappers stop running and their claims disappear. For `roles` that means no
`realm_access`, no `resource_access` and no audiences from `audience resolve`; this is the incident in
[incident.md](incident.md). For `kc-admin-api`, clients that call the admin API with that scope, Canarealm's
reader included, are rejected with HTTP 401. In addition, for clients with Full scope allowed turned off, a
role scope mapping on one of their client scopes lets the mapped role into their tokens; the finding names
those clients.

| Case | Severity | Subject key |
|---|---|---|
| Role added to a default scope | DANGER | `clientScope:roles\|realmRole:SALES_MANAGER`, `clientScope:roles\|clientRole:shop-api/orders:read` |
| Role added to an optional scope in use | WARNING | as above |
| Role added to a scope that no client uses | no finding | |
| The built-in `offline_access` role on the `offline_access` scope | no finding | |
| A mapper of `roles` deleted, added or changed | DANGER | `clientScope:roles\|mapper:realm roles` |
| Another setting of `roles` changed | DANGER | `clientScope:roles\|setting:<field>` |
| `roles` deleted | DANGER | `clientScope:roles\|deleted` |

**How it resolves.**

- A role mapping: when the role is no longer in that scope mapping, whichever way it was removed (the
  mapping removed, or the role deleted). The reason says whether other role mappings still limit the
  scope ("the scope still has role scope mappings (...), see their own problems"). Deleting the scope, or
  the client of a client role, closes the problem too (see [Problems](#problems), deleted subjects).
- A mapper or setting of `roles`: when it has the state it had before the first change again (an added
  mapper is gone again). A deleted mapper that comes back with other settings closes the deletion and opens
  a new problem about the difference.
- A deleted `roles` scope: when it exists again with the same mappers and is a default scope again
  wherever it was one.

### `default-scope-removed`

**What it catches.**

1. A client scope is removed from the realm default client scopes, or from the default client scopes of
   one or more clients. Moving it from default to optional counts as a removal. All clients that lose the
   same scope in one change are one finding.
2. A client scope that was a default scope or an optional scope in use is deleted. That is one finding, not
   one per client, although Keycloak removes the scope from every client at once.

**Why it matters.** The claims written by the scope's mappers silently disappear from the tokens of the
affected clients: no error, no event in the application, only missing claims. The explanation names the
claims, also for mappers without a `claim.name`: `sub` (losing `basic` means tokens without `sub`),
`allowed-origins` (losing `web-origins` means CORS errors in browser applications), `acr`, `aud`, `name`
and `address`. A scope removed from the realm defaults does not change existing clients, but every client
created from then on lacks it.

| Case | Severity | Subject key |
|---|---|---|
| Removed from the realm default client scopes | DANGER | `realmDefault:roles` |
| Removed from the default scopes of one client | DANGER; WARNING when the client is bearer-only | `client:shop-web\|defaultScope:roles` |
| Removed from the default scopes of several clients in one change | DANGER; WARNING when all of them are bearer-only | `clients:shop-api,shop-web\|defaultScope:basic` |
| A default scope deleted | DANGER | `clientScope:email\|deleted` |
| An optional scope in use deleted | WARNING | `clientScope:email\|deleted` |

**How it resolves.**

- Realm defaults: when the scope is a realm default client scope again.
- Client defaults: when the scope is a default scope of every listed client that still exists. Deleting
  all listed clients closes the problem ("client 'shop-web' was deleted"); deleting the scope does not,
  because the clients still lack its claims.
- A deleted scope: when a scope with that name exists again and is assigned where it was before (realm
  default, client defaults, client optional scopes).

The deletion of the `roles` scope is left to `scope-mapping`, so it never sends two e-mails. Removing
`roles` from default scopes is this rule's job.

### `protocol-mapper`

**What it catches.** A protocol mapper of a client or client scope is deleted, or its settings change.
Mappers of the `roles` scope are left to `scope-mapping`. Mappers that disappear together with their whole
client or client scope are not reported one by one. A mapper rename is a rename item, not a finding.

**Why it matters.** A mapper writes a claim into the tokens of its client, or of every client that uses its
client scope. When it is deleted the claim is gone; when its settings change, applications can break or
receive data they did not get before.

| Case | Severity | Subject key |
|---|---|---|
| Mapper deleted | DANGER | `client:account-console\|mapper:audience resolve`, `clientScope:email\|mapper:email` |
| Mapper settings changed | WARNING | the same key |

**How it resolves.**

- Deleted: when a mapper of that name exists again with the previous settings (Keycloak's defaults
  ignored). With other settings, the deletion is closed and a WARNING about the difference opens.
- Changed: when the mapper has the settings it had before the first change again.
- A changed mapper that is then deleted becomes a DANGER problem that replaces the WARNING, without a
  "fixed" e-mail in between.
- Deleting the client or client scope of the mapper closes the problem with that reason.

## The Pro rules

The nine Pro rules are part of the official image only and need a Canarealm Pro license there (feature
`pro-rules`); a build from the community source does not contain them. Without a license none of them
runs: the change items stay complete, so every change in this section is still listed in plain words,
only without a risk judgement. They follow the same rules as the free ones:

- **Only changes count.** A rule compares the state before and after a change and reports a risky state
  that is new. The first snapshot is the baseline, so a realm that is already risky when Canarealm starts,
  or when the license is added, is not reported. A risky state that stays as it is opens nothing more, and
  unrelated edits of the same object do not open the problem again.
- **Hidden sections.** While a section the rule needs is not visible to the reader (for example the
  identity providers without `view-identity-providers`), the rule reports nothing from it and its
  problems in that section stay open.
- **Texts.** Titles name the setting and the new value; "Why it matters" starts with the key fact, so a
  chat message that is cut at a sentence still says it. Every fix names the admin console path and says
  when the problem is closed. Values come from the masked snapshot; client secrets and identity provider
  secrets are never shown.
- **A second change while a problem is open.** A new risky change of the same subject replaces the open
  problem. The new problem names everything that is still risky (every wildcard URI, switch, lifetime,
  admin role or setting of both changes), and it is closed only when all of it is back.
- **A fix and a new risk in one change.** When one change takes back the risky value of an open problem and
  makes a new one on the same subject (a wildcard URI replaced by another wildcard, one admin role swapped
  for another), the old problem is fixed and a new problem opens for the new value.
- **Without a license later.** Problems of a Pro rule stay open when the license is gone, has ended or was
  withdrawn, because nothing checks them any more. The problem page says so. After a renewal they are
  checked again at the next change in the realm; without one, accept them once you have checked the realm.

### `wildcard-redirect-uri`

**What it catches.** A redirect URI ending in `*` that is new on a client that uses the standard or the
implicit flow: added to a client, on a client created with it, or on a client whose standard or implicit
flow was turned on (or that stopped being bearer-only) while it already had it. The new wildcards of one
client in one change are one finding per severity. For SAML clients the texts speak of SAML responses
instead of login codes.

**Why it matters.** Keycloak sends the login code to the redirect URI the login request asks for, as long
as it matches. A wildcard lets an attacker put an address of their own in a login link: users who are
already signed in do not even see a login page, and the code goes to the attacker. For a public client the
code alone gets the tokens.

| Case | Severity | Subject key |
|---|---|---|
| `*`, `https://*`, `/*` without a root URL (or with the root URL `${authBaseUrl}`), or a path wildcard on a host (`https://shop.example.com/*`) | DANGER | `client:shop-web\|wildcardRedirect` |
| A wildcard whose start is only part of `http://` or `https://` (`https:*`, `https:/*`, `h*`): measured on Keycloak 26.8.3, these accept every website | DANGER | as above |
| A wildcard on a loopback address (`http://localhost:3000/*`, `http://127.0.0.1:*`, `[::1]`) or an app address (`com.example.app:/*`) | WARNING | `client:shop-web\|wildcardRedirect:local` |
| Wildcards Keycloak never matches (`https://*.example.com/*`, `...?x=*`), exact URIs, wildcards on bearer-only clients or clients without the standard and the implicit flow | no finding | |

**How it resolves.** When none of the listed URIs is a redirect URI of the client any more, or the client
uses neither the standard nor the implicit flow. A loopback or app wildcard opens its own WARNING, so it
never replaces an open DANGER. A new wildcard of the same severity while the problem is open replaces it:
the title names the new wildcard, and the fix lists every wildcard of both that is still there. Deleting
the client closes the problem.

**What it does not judge.** `*` in web origins (CORS for any site) and in post-logout redirect URIs (a
redirect anywhere after logout) is in the snapshot but not judged, because no login code goes there. The
Trusted Hosts client registration policy is not judged either. Which pages the application really has on
the host is unknown.

### `legacy-grant-enabled`

**What it catches.** Direct access grants or the implicit flow turned on for a client, or a client created
with either one on. Bearer-only clients are left out.

**Why it matters.** With direct access grants an application collects the user's password itself, and the
login page with its identity providers, passkeys and extra steps is skipped; for a public client anyone who
knows the client id can test passwords. The implicit flow puts the access token in the browser's address
bar, where it can leak. The OAuth security best practice (RFC 9700) says neither should be used.

| Case | Severity | Subject key |
|---|---|---|
| Direct access grants, the implicit flow, or both turned on | WARNING | `client:shop-api\|legacyGrant` |

**How it resolves.** When every switch named in the problem is off again. Deleting the client closes it.
When one switch is turned off and the other on in the same change, the problem is fixed and a new one
opens for the other switch.

**What it cannot see.** Which applications really use the grant. The device grant and CIBA switches are
not judged. A client created in the admin console may have direct access grants on by default, so a new
client can open this warning; accept it if the client needs them.

### `client-made-public`

**What it catches.** An existing confidential client is made public (Client authentication turned off).
A client created as public does not count; single-page applications are public by design.

**Why it matters.** Keycloak no longer asks the client for its secret, so anyone who knows the client id
can start logins as that client and get tokens with its audiences and roles. A service account of the
client stops working too.

| Case | Severity | Subject key |
|---|---|---|
| A confidential client made public | DANGER | `client:shop-api\|public` |

**How it resolves.** When the client is confidential again. Keycloak may create a new secret then, so check
the Credentials tab. Deleting the client closes the problem.

**What it cannot see.** The secret itself; it is masked in every snapshot and never needed.

### `brute-force-off`

**What it catches.** Brute-force detection turned off (`bruteForceProtected` from true to false).

**Why it matters.** Keycloak no longer locks accounts or slows down sign-ins after wrong passwords, so a
script can try passwords for every user without limit, also straight at the token endpoint of clients with
direct access grants.

| Case | Severity | Subject key |
|---|---|---|
| Brute-force detection turned off | DANGER | `realm\|bruteForce` |

**How it resolves.** When brute-force detection is on again. The fix names the settings it had before
(max login failures, wait increment, max wait).

**What it does not judge.** Only the switch counts. The other brute-force settings are in the snapshot,
but a higher Max login failures or a shorter wait while detection stays on opens nothing. Which users are
locked out cannot be seen; that is user data.

### `lifetime-increased`

**What it catches.** A token or session lifetime that goes up and ends above its limit. The limits are
settings (see [configuration.md](configuration.md#risk-rules)); the defaults are 1 hour for access tokens,
2 hours and 1 day for SSO sessions (idle and max), 7 and 30 days for remember me, and 60 and 180 days for
offline sessions. Canarealm compares the value Keycloak really uses:

| Setting | Value | Meaning measured on Keycloak 26.8.3 |
|---|---|---|
| Access Token Lifespan (realm, and the one for the implicit flow) | `0` / `-1` | expires at once / lasts the SSO Session Max |
| A client's Access Token Lifespan (`access.token.lifespan`) | empty / `-1` / a number | the realm value / the SSO Session Max / used as it is, also above the realm value |
| SSO Session Idle and Max | `0` | Keycloak's defaults, 30 minutes and 10 hours |
| SSO Session Idle and Max Remember Me | `0` | the SSO values; only judged while Remember Me is on |
| Offline Session Idle | `0` | 30 days |
| Offline Session Max | Offline Session Max Limited off | no maximum at all |

Client session settings are not judged: Keycloak refuses client values above the SSO values and caps client
offline values at the realm values, so only a client's own access token lifespan can make a lifetime longer.

**Why it matters.** An access token works until it expires and cannot be taken back, so a stolen token
works longer. A longer session keeps a stolen cookie or a computer left signed in useful longer. Offline
tokens keep working without a new login.

| Case | Severity | Subject key |
|---|---|---|
| Realm lifetimes raised above their limits (one finding per change, listing each setting) | WARNING | `realm\|lifetimes` |
| A client's own access token lifespan raised above the limit | WARNING | `client:shop-web\|lifetimes` |
| A value that goes up but stays within its limit, or goes down | no finding | |

A client that loses its own, shorter value while the realm value is above the limit is reported too
("its own value was removed, so the realm value applies"). A lifetime of `-1` follows SSO Session Max;
when only SSO Session Max goes up, the title says so and the change of SSO Session Max is linked as the
cause.

**How it resolves.** When every listed value is at most its limit, or at most the value it had before if
that was already higher. Removing a client's own value counts, because the realm value applies again.
Deleting the client closes the problem.

**What it cannot see.** Tokens and sessions that already exist. The token canary checks the lifetime of a
real token with its own limit (`canarealm.canary.expect.max-lifetime`), so a change of the canary client's
lifetime can open both problems.

### `admin-role-granted`

**What it catches.** An admin role of the client `realm-management` (`realm-admin`, `manage-realm`,
`manage-users`, `manage-clients`, `manage-identity-providers`, `manage-authorization`, `manage-events`,
`create-client`, `impersonation`, `manage-organizations`), or a role that contains one directly or through
other composite roles, reaches a place where the snapshot shows who gets it:

| Case | Severity | Subject key |
|---|---|---|
| The default roles (`default-roles-<realm>`) now contain an admin role, directly or through another role | DANGER | `realmRole:default-roles-shop\|adminRoles` |
| A realm role or a client role now contains an admin role | DANGER | `realmRole:support\|adminRoles`, `clientRole:shop-api/orders:write\|adminRoles` |
| A mapper of an identity provider that is on now gives an admin role | DANGER | `identityProvider:partner\|mapper:admins\|adminRoles` |
| An admin role added to the dedicated scope of a client with Full scope allowed off | WARNING | `client:canarealm-reader\|dedicatedScope\|adminRoles` |
| A read-only role of `realm-management` (`view-users`, `view-realm`, ...) now contains an admin role; everyone who holds it, often support staff and monitoring tools, gets it. The admin API of Keycloak 26.8.3 refuses this change (403), so it is a safety net for other ways in, such as an import | DANGER | `clientRole:realm-management/view-users\|adminRoles` |
| The default roles now contain a read-only role of `realm-management` (`view-users`, `query-users`, `view-clients`, ...), directly or through another role: every account can read users, clients or settings through the admin API | WARNING | `realmRole:default-roles-shop\|readRoles` |
| `view-*` and `query-*` roles given anywhere else, the built-in composites of `realm-management` (the read-only roles inside `realm-admin` do not count twice), a dedicated scope of a client with Full scope allowed on | no finding | |

In the `master` realm the realm roles `admin` and `create-realm` and the roles of the `<realm>-realm`
clients count as admin roles too; a new realm, which Keycloak adds to the `admin` role, is not a grant.
When a role that already holds an admin role is added to the default roles, the problem names that role
("through role support"). When a role gains an admin role, only that role is reported, also when an
identity provider mapper or a dedicated scope uses it; a mapper or dedicated scope is reported when its own
role changes. A role added to a client scope's scope mapping is left to `scope-mapping`, so one change
never sends two e-mails.

**Why it matters.** Whoever holds the role can now administer the realm: create users and reset passwords,
change clients and their secrets, or do everything. Through the default roles that is every account,
including any account an attacker registers or takes over.

**How it resolves.** When the role, mapper or dedicated scope no longer gives any of the listed admin roles
(or read-only roles), directly or through another role. A second admin role while the problem is open replaces it, and the new
problem lists both, so taking back only one keeps it open. Deleting the role, mapper, provider or client
closes the problem; turning the identity provider off fixes a mapper problem.

**What it cannot see.** Grants to users, groups and service accounts. Granting a role to a user, a group or
a service account does not change the snapshot, and reading role members, users or groups needs rights a
monitor must not have (see
[reader-permissions.md](reader-permissions.md#what-the-reader-cannot-see-admin-roles-of-users-groups-and-service-accounts)).
Admin events of such grants are not judged either: Canarealm reads admin events only to say who made a
change it sees in the snapshot, drops events about users, and stores no event bodies. Admins of the
`master` realm are out of reach of a reader in the watched realm. Role mappers of an LDAP user federation are
in the snapshot but not judged.

### `password-or-otp-weakened`

**What it catches.**

1. The password policy is weakened: a rule removed, or a number lowered (minimum length, digits,
   lowercase, uppercase and special characters, not recently used, hashing iterations), the maximum
   authentication age raised, a regular expression or blacklist changed, or the whole policy removed.
   The policy is read the way Keycloak reads it: a rule without a value (`length`) has Keycloak's default
   (`8`), and `notUsername(undefined)` from the admin console is the same as `notUsername`. Maximum
   length, the hashing algorithm, hashing iterations of `-1` (the algorithm's default) and forced password
   changes do not count; current guidance (NIST SP 800-63B) advises against forced changes.
2. One-time codes (OTP) are asked for less: an OTP step of the bound browser flow or direct grant flow, or
   a sub-flow that contains it, has a weaker requirement (REQUIRED > CONDITIONAL > ALTERNATIVE > DISABLED),
   the step was removed, or the flow binding moved to a flow that asks for it less. Steps are compared by
   their type and their place in the flow, not by name, so binding an unchanged copy of a flow (Keycloak
   renames the sub-flows of a copy) is not weaker. A step below a sub-flow that is already disabled has no
   effect and does not count.
3. A client's flow overrides (Advanced > Authentication flow overrides) now point at a browser or direct
   grant flow that asks for the code less than the flow the client used before.
4. The required action Configure OTP is turned off, or is no longer a default action.

**Why it matters.** Weaker password rules let users choose passwords that are easier to guess, and
passwords set meanwhile stay valid. Without the one-time code a stolen, leaked or guessed password is
enough to take over an account.

| Case | Severity | Subject key |
|---|---|---|
| The password policy weakened or removed | WARNING | `realm\|passwordPolicy` |
| OTP asked for less in the browser flow or the direct grant flow | WARNING | `realm\|otp:browserFlow`, `realm\|otp:directGrantFlow` |
| OTP asked for less through a client's flow override | WARNING | `client:shop-web\|otp:browserFlow`, `client:shop-web\|otp:directGrantFlow` |
| Configure OTP turned off or no longer a default action | WARNING | `requiredAction:CONFIGURE_TOTP` |

**How it resolves.** When the policy, the flow or the required action is at least as strict as before the
first change again.

**What it does not judge.** The OTP policy itself (code reuse, look-ahead window, period) and WebAuthn
steps are in the snapshot but not judged. Which users have OTP set up and passwords checked by an LDAP
server cannot be seen.

### `ssl-not-required`

**What it catches.** Require SSL set to none (from external requests or all requests).

**Why it matters.** Keycloak then accepts logins, tokens and admin calls over plain HTTP from every
address, so passwords, cookies and tokens can be read on any path that is not encrypted.

| Case | Severity | Subject key |
|---|---|---|
| Require SSL set to none | DANGER | `realm\|sslRequired` |

**How it resolves.** When Require SSL is external requests or all requests again.

**What it cannot see.** Whether Keycloak can really be reached over HTTP; that depends on its hostname and
proxy settings.

### `identity-provider`

**What it catches.** An identity provider that is added and on, turned on, or changed while it is on: any
setting or mapper except the display name, the order, hiding it on the login page and the derived `types`.
A setting that goes from not set to empty (Keycloak adds some on save) is not a change. Turning a provider
off, deleting it or deleting one of its mappers removes something and is not reported. Mappers that give
or gave admin roles are left to `admin-role-granted`, so removing such a mapper or pointing it at a
harmless role opens nothing here. Titles use the names of the admin console (Client ID, Token URL, Trust
Email); other settings are shown by their key.

**Why it matters.** Everyone who can sign in at that provider can reach the realm through it, and with
Trust Email or another first login flow an outside account can be linked to an existing user. A wrong
issuer or token URL hands logins to a server you do not control.

| Case | Severity | Subject key |
|---|---|---|
| A provider added or turned on | WARNING | `identityProvider:partner-oidc` |
| Settings or mappers of a provider changed | WARNING | as above |

**How it resolves.** An added provider when it is turned off or deleted; a change of a provider while that
problem is open keeps this condition. A changed provider when the changed settings have their earlier
values again, or it is turned off or deleted. The fix shows earlier values only
for a short list of plain settings (URLs, client id, switches, flows); other values are only named.

**What it cannot see.** The client secret of a provider is masked on both sides, so a new secret is not a
change. What the provider itself allows.

## Problems

A problem is a finding that Canarealm remembers until the dangerous state is gone.

- **Identity.** A problem is identified by realm, rule id and subject key. At most one problem with that
  identity is open at any time; the database enforces it.
- **Opening.** A finding without an open problem opens a new one: `state` is `open`, and the opening
  change and snapshot are recorded. When mail alerts are on, one e-mail is queued (see
  [alerts.md](alerts.md)).
- **Fixing.** A later snapshot in which the resolve condition holds resolves the problem: `state` becomes
  `resolved`, `resolution` is `fixed`, and `resolved_reason` says why ("role SALES_MANAGER is no longer in
  the scope mapping of client scope 'roles', so the scope applies to every user and service account
  again"). One "fixed" e-mail is queued. The change that resolves a problem never opens it again in the
  same step: re-creating a deleted mapper closes the "deleted" problem and does not report the mapper as
  "added". Only a new risk of that subject in the same change, which the rule names itself, opens a new
  problem right away (a mapper re-created with other settings, a wildcard URI replaced by another one).
- **Undone.** When the Pro Undo writes the change back and its own check fixes the problem, the problem
  closes as `fixed` in the same way, and the reason starts with who did it ("it was undone in Canarealm by
  admin (administrator password), undo 1; role SALES_MANAGER is no longer ..."). The "fixed" e-mail carries
  that reason; no other alert is sent (see [undo.md](undo.md)).
- **Replacing.** A new change of a subject that already has an open problem (a mapper changed twice, a
  changed mapper that is then deleted) closes the open problem as `replaced`, without a "fixed" e-mail, and
  opens a new problem with a new e-mail. The new e-mail names the problem it replaces, and the state to
  return to stays the one from before the first change.
- **Deleted subjects.** When the subject of a problem is deleted (the client of a mapper, the scope of a
  role mapping), the problem is closed as `replaced` if the same change opens a problem about that deletion,
  and otherwise as `fixed` with the reason ("client 'account-console' was deleted").
- **Renames.** When an object is renamed, its open problems follow it: subject key and resolve data get the
  new name, and no e-mail is sent.
- **Coming back.** When the dangerous state returns after a fix, a new problem with a new id is opened.
- **Accepting.** A change that is meant to stay can be accepted. An administrator does it with the
  **Accept…** button on the problem's page in the web interface, with a reason; the problem closes at once
  as `accepted`, without an e-mail, and Canarealm keeps who accepted it, when and why (see
  [web-ui.md](web-ui.md#accepting-a-problem)). Without the web interface, listing the problem id (in the
  footer of every alert) in `canarealm.problems.accepted` closes the problem at the next check in the
  same way (see [configuration.md](configuration.md#accepting-a-problem)). Later changes of the
  same subject open new problems.
- **Token canary problems.** The token canary (a Pro feature) opens problems of its own, with rule id
  `token-canary` and subject key `canary:<client id>` (see [Token canary problems](#token-canary-problems)).
- **Staying open.** Problems of rules that are not loaded (for example a Pro rule without a license) stay
  open as they are. A resolve check that fails, or that needs a section the reader cannot see, keeps the
  problem open and adds a note to the change.

```
           finding                    resolve condition holds
 (none) -----------> open --------------------------------------> resolved (fixed)     "fixed" e-mail
                      |  \--- new change of the same subject ----> resolved (replaced)  no e-mail; new problem opens
                      \------ accepted in the web interface ----> resolved (accepted)  no e-mail
                              or with canarealm.problems.accepted
```

A check without a new snapshot opens or fixes problems only when it retries an earlier analysis that
failed; at its start it also closes accepted problems. A change that no rule cares about opens and
resolves nothing, but its change items are stored.

### Token canary problems

The token canary (a Pro feature, see [canary.md](canary.md)) logs in as a test client and checks the
roles, audiences and claims of its token. Its problems use the same `problem` table, the same "one open
problem" rule and the same outbox, but they are opened and resolved by canary runs, not by snapshots:

| | Change rule problems | Token canary problems |
|---|---|---|
| Rule id, subject key | the free and Pro rule ids above; one subject per changed object | `token-canary`, `canary:<client id>` |
| Opened by | a change whose finding has no open problem | a `failed` run (DANGER), or `errors-before-warning` runs in a row that end in `error` (WARNING) |
| Replaced by | a new change of the same subject | a failed run that breaks an expectation the open DANGER does not list, or a failed run while a WARNING is open |
| Resolved as `fixed` by | a snapshot in which the resolve condition holds | the next `passed` run |
| Recorded in | `opened_change_id`, `resolved_change_id` | `opened_canary_run_id`, `resolved_canary_run_id` |
| The alert names | the change items and who made them | the failed expectations, the likely cause (a recorded change) and who made it |

A change analysis never opens, resolves or replaces a canary problem; it leaves it open as it is. The
incident usually opens both kinds: the `scope-mapping` problem of the change and the canary's DANGER,
which names that change as the likely cause. Fixing the change resolves both: the first when a check sees
the fix, the second at the next passing canary run, right after that check at the latest. Accepting a
canary problem closes it, but the next failing run opens a new one.

## What is stored

| Table | Columns |
|---|---|
| `snapshot_resource` | `snapshot_id`, `resource_id`, `canonical_path` (JSON Pointer) |
| `change` (new columns) | `analyzed_at`, `admin_events`, `analysis_note` (for example "more than 1000 admin events in the window"), `analysis_error`, `analysis_attempts` |
| `change_item` | `change_id`, `seq`, `category`, `operation`, `item_path`, `before_json`, `after_json`, `sentence`, `who_status` |
| `change_event` | `change_id`, `event_id`, `event_time`, `operation_type`, `resource_type`, `resource_path`, `auth_realm_id`, `auth_client_id`, `auth_user_id`, `auth_ip_address` |
| `change_item_event` | `change_item_id`, `change_event_id` |
| `problem` | `realm_id`, `rule_id`, `subject_key`, `severity`, `title`, `explanation`, `suggested_fix`, `resolve_data` (JSON), `state` (`open`, `resolved`), `resolution` (`fixed`, `replaced`, `accepted`), `resolved_reason`, `opened_change_id`, `opened_snapshot_id`, `opened_at`, `resolved_change_id` (empty for `accepted`), `resolved_snapshot_id`, `resolved_at`, and for accepted problems `accepted_at`, `accepted_by` (the signed-in user, or `canarealm.problems.accepted`) and `accepted_reason` |
| `problem_change_item` | `problem_id`, `change_item_id` |
| `notification` | the e-mail outbox, see [alerts.md](alerts.md#what-is-stored) |

They are created by `db/migration/V2__changes_problems_alerts.sql`, which runs on H2 and PostgreSQL.
`V3__token_canary.sql` adds the canary tables and lets a problem be opened and resolved by a canary run
instead of a change (`opened_canary_run_id`, `resolved_canary_run_id`; see
[canary.md](canary.md#what-is-stored)). `V4__problem_acceptance.sql` adds the three `accepted_*` columns
and the indexes the web interface needs. The
"one open problem" rule uses a nullable `open_marker` column in a unique key, because H2 has no partial
indexes. How to look at the rows is in [configuration.md](configuration.md#looking-into-the-h2-file).

## Privacy

- The admin user id and the IP address of each matched admin event are personal data. They are stored in
  `change_event` so that an operator can trace a change, and they are never e-mailed or logged. There is
  no retention setting for them yet.
- Event representations and events about users are never stored.
- Change items, problems and e-mails contain only the realm configuration that changed, already masked as
  in the snapshot, without hard-coded claim values.

## Known limits

- **The baseline is not audited.** The first snapshot of a realm only starts the history. A realm that is
  already misconfigured when Canarealm starts is not reported by these change rules, free or Pro; the token
  canary reports broken tokens from its first run. Adding a Pro license later does not judge earlier
  changes again.
- **Admin roles of users, groups and service accounts are not seen.** `admin-role-granted` covers what the
  snapshot shows (composite and default roles, identity provider mappers, dedicated scopes); a role granted
  directly to a user, a group or a service account changes no snapshot (see
  [`admin-role-granted`](#admin-role-granted)).
- **The Pro rules are fixed at startup.** A license added or removed, or a changed lifetime limit, takes
  effect after a restart. The end of a license and its renewal take effect without one (see
  [license.md](license.md#before-the-end-grace-and-after-the-end)).
- **"Who" is a best match, not a proof.** Admin events must be on in the realm, and they expire after
  `adminEventsExpiration` seconds when that realm attribute is set. A change made while a check was reading
  can show up in either snapshot, and an event in the 30-second margin can belong to the previous change.
  Admins of another realm (usually `master`) are shown by id only.
- **Who holds a role is unknown.** `scope-mapping` cannot tell how many users still hold the mapped role,
  because listing role members needs `view-users`, which the reader never gets.
- **New mappers outside `roles` do not alert.** Adding a claim is usually harmless; a new mapper that
  overwrites a claim applications trust is not detected yet.
- **Mappers of identity providers and LDAP mapper components** are in the snapshot and in the change items,
  but `protocol-mapper` checks only the mappers of clients and client scopes. With a Pro license,
  `identity-provider` reports changed identity provider mappers; LDAP mappers are not judged.
- **Bulk edits of many mappers** open one problem, and send one e-mail, per mapper.
- **Accepting with the setting needs a restart**, because `canarealm.problems.accepted` is read at
  startup. The web interface accepts at once.
- **Renames** are found through Keycloak ids, so they need the resource index of both snapshots; without it
  only a protocol mapper re-created under another name with the same settings is seen as a rename.
- **A new snapshot format** starts a new baseline without rules. Only format 1 exists today.
- **Only one Canarealm may use a database** (see [snapshots.md](snapshots.md#limits)).
