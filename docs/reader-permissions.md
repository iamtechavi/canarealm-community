# What the canarealm-reader account needs (and what it must not have)

Canarealm reads a customer's realm configuration through the Keycloak Admin REST API. It uses a
dedicated confidential client with a service account (`canarealm-reader`) and the client_credentials
grant. This note lists the least-privilege setup, how it was found, and the surprises. Everything below
was measured on **Keycloak 26.8.3** in the lab ([`docker/keycloak/`](../docker/keycloak/README.md)) with
[`check-reader.sh`](../docker/keycloak/scripts/check-reader.sh) and one-off experiments.
Source references are to tag `26.8.3` of https://github.com/keycloak/keycloak.

This page is about a reader inside the watched realm. To watch several realms with one reader in the master
realm (Pro), see [realms.md](realms.md#the-reader-account): it needs the same four roles, taken from each
realm's client `<realm>-realm` in master, and `docker/keycloak/scripts/check-master-reader.sh` checks it the
same way as `check-reader.sh`.

The reader stays read-only in every edition. The Pro Undo, which writes the confirmed undo steps, uses a
second, separate client with `manage-*` roles; never give those roles to the reader. The writer is described
in [undo.md](undo.md#the-writer-account).

## Result

| Setting on client `canarealm-reader` | Value |
|---|---|
| Client authentication | on (confidential), secret |
| Service account roles | on; standard flow, direct access grants, implicit, device and CIBA all off |
| Service-account roles (client `realm-management`) | **`view-realm`, `view-clients`, `view-events`, `view-identity-providers`** |
| Realm roles | none (not even `default-roles-<realm>`) |
| Full scope allowed | **off**; the same four `realm-management` roles are assigned in the client's dedicated scope (see surprise 8) |
| Client scopes | **`kc-admin-api`**, required since Keycloak 26.8.2. Default is recommended; Optional also works if Canarealm requests `scope=kc-admin-api`. The lab also has `basic`, `roles`, `service_account` |

`view-clients` is a composite role that includes `query-clients`, so the token shows five
`realm-management` roles.

Never grant `view-users`, `query-users`, `query-groups`, `manage-*`, `realm-admin` or `impersonation`.

### Why each role is needed (measured by removing one role at a time)

| Role removed | What stops working (probes that then fail) |
|---|---|
| `view-realm` | `GET /roles`, `/roles/{name}`, `/roles/{name}/composites`, `/authentication/required-actions`, `/components?type=...` (user federation). `GET /admin/realms/{realm}` **still answers 200, but with only 5 fields** (`realm`, `displayName`, `bruteForceProtected`, `organizationsEnabled`, `supportedLocales`). |
| `view-clients` | `GET /clients` and everything below it (client roles, protocol mappers, default/optional scopes, scope mappings), `GET /client-scopes` and everything below it (protocol mappers, realm and client scope mappings), `/default-default-client-scopes`, `/default-optional-client-scopes`. |
| `view-events` | `GET /admin-events`, `GET /events` |
| `view-identity-providers` | `GET /identity-provider/instances` (and `/{alias}/mappers`). **`view-realm` does not include it.** |

`GET /authentication/flows` keeps working with either `view-realm` or `view-clients`
(`RealmPermissions.requireViewAuthenticationFlows`: `canViewRealm() || QUERY_CLIENTS`).

## Surprises

### 1. Admin-API tokens need the `kc-admin-api` scope (Keycloak 26.8.2+)

With only the roles, every admin call returned **401**, not 403. Since 26.8.2 the Admin REST API only
accepts access tokens that carry the realm's admin-API URL as an audience (for example
`http://localhost:8180/admin/realms/shop`) **and** the scope `kc-admin-api`. The built-in client scope
`kc-admin-api` adds both. On upgrade, Keycloak assigns it only to `admin-cli` and
`security-admin-console`. A realm import does not add it to custom clients either.

- Code: `AdminRoot.authenticateRealmAdminRequest` lines 217-230 (audience via
  `AdminApiAudienceMapper.getAdminApiAudience`, then `TokenUtil.hasScope(..., "kc-admin-api")`). The
  server-wide switch is `--spi-admin--audience-check-enabled` (default `true`).
- Docs: upgrading guide "Admin REST API now enforces an audience check"
  (https://www.keycloak.org/docs/latest/upgrading/index.html#admin-rest-api-now-enforces-an-audience-check)
  and Server Admin Guide "Accessing the Admin REST API with your own clients"
  (https://www.keycloak.org/docs/latest/server_admin/index.html#_admin_api_audience).
- The audience comes from the frontend URL. In the lab (dynamic hostname), a token obtained via
  `http://localhost:8180` was rejected with **401** when the admin call went to `http://127.0.0.1:8180`,
  and vice versa. Canarealm must fetch tokens and call the admin API through the **same base URL**.
  Production Keycloaks should have a fixed hostname.
- Older Keycloaks do not have this scope. Assign it only where it exists: on 26.8.2+ it is required,
  before that it is absent.

### 2. `partial-export` needs `manage-realm`, so a read-only account cannot use it

`POST /admin/realms/{realm}/partial-export` returned **403** for the reader with any flags, even with
none. The code checks for a write role first (`RealmAdminResource.partialExport`, line 1401:
`auth.realm().requireManageRealm()`). With `exportGroupsAndRoles=true` it also requires group listing
(line 1407, `query-groups` or `view-users`), and with `exportClients=true` it requires `view-clients`.

Measured with temporary extra roles:

| Extra roles on top of the four | `partial-export` (no flags / `exportClients`) | `exportGroupsAndRoles=true` |
|---|---|---|
| none | 403 | 403 |
| `manage-realm` | 200 | 403 |
| `manage-realm` + `query-groups` | 200 | 200 (groups with their roles, plus the two service-account users) |

`manage-realm` lets the account change almost every realm setting. That is unacceptable for a monitor.
**Conclusion: Canarealm cannot use partial-export with a least-privilege reader and must build its
snapshot from individual GET endpoints.** These are all in the "need" rows below. Client secrets in a
partial export are masked (`**********`) in any case.

### 3. Groups are invisible without `view-users`, and with `query-groups` you get a silent empty list

| Reader roles | `GET /groups` | `GET /groups/count` | `GET /groups/{id}`, `/role-mappings` | `/groups/{id}/members` |
|---|---|---|---|---|
| the four roles | 403 | 403 | 403 | 403 |
| + `query-groups` | **200 `[]`** (the realm has 1 group) | 200 `{"count":1}` | 403 | 403 |
| + `view-users` | 200, with roles (`briefRepresentation=false`) | 200 | 200 | 200, **and all users become readable** |
| + FGAP v2 permission "Groups: view" (no extra role) | 200, with roles | 200 | 200 | 403 (users stay 403) |

Why: listing needs `query-groups` or `view-users` (`GroupPermissions.canList`, lines 148-150). Without
fine-grained admin permissions, every group is then filtered through `canView(group)` (lines 254-264).
That requires `view-users` or `manage-users` (`canView()`, lines 286-288), and the filter runs in
`GroupsResource.getGroups`: line 115 passes `groupsEvaluator` into
`GroupUtils.populateGroupHierarchyFromSubGroups(...)`, and line 124 applies
`stream.filter(groupsEvaluator::canView)`. So `query-groups` alone yields HTTP 200 with an empty list,
which looks exactly like "this realm has no groups".

Options for Canarealm:

- Default: do not read groups. Detect group changes from admin events (`resourceType=GROUP`,
  `GROUP_MEMBERSHIP`) instead.
- Opt-in, least privilege: the customer enables fine-grained admin permissions v2 on the realm
  (`adminPermissionsEnabled`). They then create a user policy for `service-account-canarealm-reader` and
  a scope permission with resource type `Groups` and scope `view`. Tested in the lab: groups, their
  attributes and role mappings become readable, while members and `/users` stay 403. This changes the
  customer's realm, so it must be a documented opt-in.
- Never: `view-users`.
- Never trust an empty 200 from `/groups`. If `query-groups` is ever present, compare with
  `/groups/count`.

### 4. A 200 does not prove a complete read

Besides the empty `/groups` above: without `view-realm`, `GET /admin/realms/{realm}` still answers 200
with a name-only representation (5 fields instead of about 106). `check-reader.sh` therefore also checks
the content (`accessTokenLifespan` and `smtpServer` must be present). Canarealm runs a similar check on
every read: a realm answer without `accessTokenLifespan` fails the check and is never stored (see
[snapshots.md](snapshots.md)).

Default groups are a second silent gap. `RealmAdminResource.getRealm` (lines 435-439) filters
`realm.getDefaultGroupsStream()` through `auth.groups()::canView`, which needs `view-users`. Measured with
`support-team` temporarily made a default group: the admin saw `"defaultGroups": ["/support-team"]`, the
reader's realm representation had no `defaultGroups` at all, and `GET /default-groups` answered the
reader with **200 `[]`**. The least-privilege reader therefore cannot snapshot default groups. Canarealm
must report them as "not visible", never as "none".

### 5. `view-events` shows user data

`view-events` is needed for admin events, but it also opens `GET /events` (login events). Those carry
`userId`, `ipAddress` and `details.username`. Admin-event representations show whatever an admin sent:
creating a user produced `{"username":...,"firstName":...,"lastName":...,"email":...,"enabled":true}`
(credentials stripped). This is the only way the reader sees user data. Keycloak has no admin-events-only
role, so a reader with `view-events` can always see this data. Canarealm never reads login events. After a
new snapshot it reads admin events to show who made a change, and keeps only the event's type, resource,
time and caller (realm, client, user id and IP address). It never stores, logs or e-mails the
representation, drops events about users entirely, and leaves the user id and IP address out of e-mails
and logs (see [changes-and-rules.md](changes-and-rules.md#who-made-the-change)). Without `view-events`
every change is still reported, with "Who: unknown, Canarealm cannot read admin events".

### 6. Secrets stay masked with `view-*`

- `GET /clients` and `GET /clients/{id}` return `"secret": "**********"` for every confidential client,
  because the caller cannot manage the client (`ClientsResource.getClients` lines 137-139,
  `StripSecretsUtils.stripClient`).
- `GET /clients/{id}/client-secret` needs manage rights (`ClientResource`, line 388:
  `requireManage(client)`), and the reader gets 403.
- Identity-provider `clientSecret` came back as `**********` with `view-identity-providers`, both from
  `GET /identity-provider/instances` and inside the admin-event representation of the provider's
  creation. This was tested with a temporary disabled OIDC provider, which was then deleted.

### 7. The reader keeps working during the incident

Admin-API authorisation is decided from the server-side model (`AdminAuth.hasAppRole`:
`user.hasRole(role) && client.hasScope(role)`, lines 96-105), not from the token's `resource_access`.
During `break-tokens.sh` the reader's token lost `resource_access` like everyone else's, but every admin
call still succeeded (checked by `verify-incident.sh`). The `kc-admin-api` scope has no role scope
mappings, so the incident rule does not apply to it. If someone adds a role scope mapping to
`kc-admin-api`, the reader is locked out with 401. Canarealm should alert on that.

### 8. With Full scope allowed off, the roles must also be in the dedicated scope

Keycloak 26.8 deprecates the client switch *Full scope allowed* and logs a WARN for every token of a
client that still has it on. A reader set up with only the four service-account roles and Full scope
allowed off gets **403 on every admin call**. Admin-API authorisation needs both
`user.hasRole(role)` and `client.hasScope(role)` (`AdminAuth.hasRealmRole` / `hasAppRole`, lines 76-105),
and `ClientAdapter.hasScope` (JPA model) only returns true for full scope allowed, the client's own
scope mappings or the client's own roles.

Measured on 26.8.3:

| Reader setup | Token `resource_access["realm-management"]` | Admin calls | `check-reader.sh` |
|---|---|---|---|
| Full scope allowed on (Keycloak's default) | the four roles + `query-clients` | 200 as expected | PASS |
| Full scope allowed off, no scope mappings | absent | 403 everywhere | FAIL (28 unexpected) |
| Full scope allowed off, the four roles in the dedicated scope | the four roles + `query-clients` | 200 as expected | PASS |

The dedicated scope cannot trigger the incident rule: `DefaultClientSessionContext.isClientScopePermittedForUser`
returns true at once when the scope is the client itself (`clientScope instanceof ClientModel`, line 290).
`verify-incident.sh` confirms that the reader keeps working while every token is broken. The lab models
this setup: `canarealm-reader` has `"fullScopeAllowed": false` and a `clientScopeMappings` entry for
`realm-management`.

## What the reader cannot see: admin roles of users, groups and service accounts

The least-privilege reader cannot read who holds a role:

- `/users`, `/users/{id}`, `/users/{id}/role-mappings` and `/roles/{name}/users` answer 403. They need
  `view-users` or `query-users`, which the reader must not have.
- `/groups` and everything below it answer 403 (surprise 3), so group role mappings are not visible
  either, unless the customer opts in to fine-grained permissions.
- `/clients/{id}/service-account-user` answers 200 for service-account clients, but it returns only the
  user (id, username, enabled), not its roles.
- Admins of the `master` realm are outside the watched realm and cannot be read at all.

So a snapshot cannot show "realm-admin was given to the service account of client X" or "user Y joined a
group that has manage-users".

What the snapshot does contain, and rules can use:

- Role composites (`roles.*.composites` and `clients.*.roles.*.composites`), for example a
  `realm-management` role inside `default-roles-<realm>`, which every user gets.
- Scope mappings of clients and client scopes, including `realm-management` roles. With *Full scope
  allowed* off, a service account can use an admin role only if the role is also in the client's
  dedicated scope (surprise 8), and that scope mapping is in the snapshot.
- `fullScopeAllowed` of every client. When it is on, the scope check above does not limit anything, so
  those service-account clients are blind spots. Keycloak 26.8 deprecates the switch, so a rule can flag
  every client that still has it on.
- Identity provider mappers and LDAP role mapper components that hand out roles.
- `adminEventsEnabled` and `adminEventsDetailsEnabled` in the realm settings.

Admin events could fill part of the gap. The reader has `view-events`, and when the realm has admin events
turned on, a grant shows up as an event, for example `CREATE REALM_ROLE_MAPPING
groups/<id>/role-mappings/realm` with the role in the representation (seen in the lab). Canarealm does not
use them for this: it reads admin events only after a snapshot changed, only to attach "who" to each
change, drops events about users and service accounts (their paths contain `users`), and stores no event
representations. A grant to a user, a group or a service account changes no snapshot, so no check analyses
it.

What the Pro rule `admin-role-granted` does with what the reader can see (see
[changes-and-rules.md](changes-and-rules.md#admin-role-granted)):

| Seen in the snapshot | Reported |
|---|---|
| An admin role of `realm-management` (`realm-admin`, `manage-*`, `create-client`, `impersonation`), or a role that contains one, added to `default-roles-<realm>` | DANGER: every user gets it |
| A read-only role of `realm-management` (`view-*`, `query-*`) added to `default-roles-<realm>` | WARNING: every user can read users, clients or settings |
| Another realm or client role that now contains an admin role | DANGER, naming the role whose holders Canarealm cannot list |
| An identity provider mapper that gives an admin role, on a provider that is on | DANGER |
| An admin role in the dedicated scope of a client with *Full scope allowed* off | WARNING: the second half of a grant Canarealm cannot see |
| An LDAP role mapper that hands out an admin role | in the snapshot, not judged |
| A role given to a user, a group or a service account | not seen |

No extra permission is needed for any of this, and the Pro rules read nothing the reader did not read
before.

## Probe matrix (final run, `docker/keycloak/scripts/check-reader.sh`)

```
canarealm-reader @ http://localhost:8180 realm 'shop'
  realm-management roles in token: query-clients, view-clients, view-events, view-identity-providers, view-realm
  scope: kc-admin-api   aud: http://localhost:8180/admin/realms/shop, realm-management

KIND  METHOD ENDPOINT (relative to /admin/realms/shop)                  WANT GOT  RESULT
----- ------ ---------------------------------------------------------- ---- ---- ------
need  GET    / (realm settings)                                         200  200  ok
need  GET    /clients                                                   200  200  ok
need  GET    /clients/{shop-api}                                        200  200  ok
need  GET    /clients/{shop-api}/roles                                  200  200  ok
need  GET    /clients/{shop-api}/protocol-mappers/models                200  200  ok
need  GET    /clients/{shop-api}/default-client-scopes                  200  200  ok
need  GET    /clients/{shop-api}/optional-client-scopes                 200  200  ok
need  GET    /clients/{shop-api}/scope-mappings                         200  200  ok
need  GET    /client-scopes                                             200  200  ok
need  GET    /client-scopes/{roles}                                     200  200  ok
need  GET    /client-scopes/{roles}/protocol-mappers/models             200  200  ok
need  GET    /client-scopes/{roles}/scope-mappings                      200  200  ok
need  GET    /client-scopes/{roles}/scope-mappings/realm                200  200  ok
need  GET    /client-scopes/{roles}/scope-mappings/clients/{shop-api}   200  200  ok
need  GET    /default-default-client-scopes                             200  200  ok
need  GET    /default-optional-client-scopes                            200  200  ok
need  GET    /roles                                                     200  200  ok
need  GET    /roles/customer                                            200  200  ok
need  GET    /roles/default-roles-shop/composites                       200  200  ok
need  GET    /admin-events                                              200  200  ok
need  GET    /events (login events - comes with view-events)            200  200  ok
need  GET    /authentication/flows                                      200  200  ok
need  GET    /authentication/required-actions                           200  200  ok
need  GET    /identity-provider/instances (view-identity-providers)     200  200  ok
need  GET    /components?type=...UserStorageProvider                    200  200  ok
limit GET    /groups (content needs view-users or FGAP v2)              403  403  ok
limit GET    /groups/{support-team}                                     403  403  ok
limit GET    /groups/{support-team}/role-mappings                       403  403  ok
limit POST   /partial-export?exportClients=true (needs manage-realm)    403  403  ok
limit POST   /partial-export?exportClients&exportGroupsAndRoles         403  403  ok
deny  GET    /users                                                     403  403  ok
deny  GET    /users/count                                               403  403  ok
deny  GET    /users/{alice}                                             403  403  ok
deny  GET    /roles/customer/users (role members)                       403  403  ok
deny  GET    /groups/{support-team}/members                             403  403  ok
deny  GET    /clients/{canarealm-canary}/client-secret                  403  403  ok
deny  POST   /roles (create role)                                       403  403  ok
deny  POST   /users (create user)                                       403  403  ok
deny  POST   /client-scopes/{roles}/scope-mappings/realm (= incident)   403  403  ok
deny  PUT    / (realm, unchanged displayName)                           403  403  ok
deny  PUT    /roles/customer (unchanged)                                403  403  ok
deny  PUT    /client-scopes/{roles} (unchanged)                         403  403  ok
deny  DELETE /roles/{missing role} (403 = no right, 404 = right)        403  403  ok
check -      GET realm returns the full representation                  -    -    ok (106 keys)
check -      client secrets in GET /clients are masked                  -    -    ok (all "**********")
check -      scope mapping of 'roles' is readable as JSON list          -    -    ok (0 realm role(s))

RESULT: PASS (43 probes and 3 content checks as expected)
```

The script was also tested the other way round. With extra `manage-realm`, `manage-users` or
`manage-clients` granted temporarily, it reported the extra rights as UNEXPECTED and exited 1. Its EXIT
trap deleted the role and user that the wrongly allowed POSTs had created, and removed the `customer`
scope mapping again.

## Setting it up in a customer's Keycloak (admin console, 26.x)

1. *Clients → Create client*. Client ID `canarealm-reader`, OpenID Connect. Turn **Client
   authentication** on and **Service accounts roles** on. Turn **Standard flow** and **Direct access
   grants** off.
2. *Credentials* tab: copy the client secret into Canarealm's configuration.
3. *Service accounts roles* tab, *Assign role*, filter by clients, `realm-management`: select
   `view-realm`, `view-clients`, `view-events`, `view-identity-providers`.
4. *Client scopes* tab, *Add client scope*: `kc-admin-api` as **Default** (Keycloak 26.8.2 or newer).
5. *Client scopes* tab, open `canarealm-reader-dedicated`, *Scope* tab: turn **Full scope allowed** off
   and assign the same four `realm-management` roles (*Assign role*, filter by clients). Without them
   every admin call returns 403 (surprise 8).
6. Optional, for groups: fine-grained admin permissions v2 with "Groups: view" for this service account,
   as described in surprise 3.
