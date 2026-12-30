# Watching several realms (Pro)

Canarealm Free watches one realm. Canarealm Pro watches every realm of one Keycloak server: the realms you
name, or all realms the reader can see. One installation always talks to one Keycloak server; a server or
cluster counts once, however many realms it has.

If you watch a single realm, nothing on this page is needed. The 10-minute path in
[install.md](install.md) stays the same, and so do the URLs, the pages and the log lines.

## Quick start

1. Create one read-only reader client in the **master** realm and give it the view roles of each realm
   (see [The reader account](#the-reader-account)).
2. Tell Canarealm which realms to watch and where the reader lives:

   ```bash
   CANAREALM_KEYCLOAK_URL=https://sso.example.com
   CANAREALM_KEYCLOAK_REALM=shop
   CANAREALM_KEYCLOAK_REALMS=partners,hr
   CANAREALM_KEYCLOAK_READER_REALM=master
   CANAREALM_KEYCLOAK_READER_CLIENTSECRET=...
   ```

3. Restart Canarealm with a Pro license key that includes `all-realms`. Pro and Business keys include it;
   an older key gets it when it is renewed.

The startup log says what Canarealm watches:

```
Canarealm 0.1.0 configured for 3 realms at https://sso.example.com: 'shop', 'partners', 'hr' (reader client 'canarealm-reader' of realm master, check interval PT5M, at most 50 realms)
Checks of 3 realms ('shop', 'partners', 'hr') run every PT5M, the first round PT10S after startup, one realm after another
```

The web interface gets a realm switcher in the top bar and an **All realms** page (see
[Web interface](#web-interface)).

## Choosing the realms

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.keycloak.realm` | `CANAREALM_KEYCLOAK_REALM` | required unless `realms` names one | The first realm. Without Pro, the only watched realm. Same meaning as in a single-realm setup |
| `canarealm.keycloak.realms` | `CANAREALM_KEYCLOAK_REALMS` | empty | More realms to watch, comma-separated (`partners,hr`) |
| `canarealm.keycloak.all-realms` | `CANAREALM_KEYCLOAK_ALLREALMS` | `false` | Also watch every realm the reader can list. Needs a reader in the master realm |
| `canarealm.keycloak.exclude-realms` | `CANAREALM_KEYCLOAK_EXCLUDEREALMS` | `master` | Realms that `all-realms` skips. Exact, case-sensitive names; `*` matches any characters (`master,test-*`). Setting it replaces the default, so keep `master` in it if you want it skipped. An empty value skips nothing |
| `canarealm.keycloak.max-realms` | `CANAREALM_KEYCLOAK_MAXREALMS` | `50` | The most realms watched at once, 1 to 500. Realms past the limit are not checked and are listed as such |
| `canarealm.keycloak.reader.realm` | `CANAREALM_KEYCLOAK_READER_REALM` | empty | Realm of the reader client. `master` for one reader that reads every realm, also when the first realm is `master`. Empty means the reader client lives in each watched realm |
| `canarealm.scheduler.parallel-checks` | `CANAREALM_SCHEDULER_PARALLELCHECKS` | `1` | How many realms are checked at the same time, 1 to 4 |

The order is: `realm` first, then `realms` in the order given, then the realms found by `all-realms`: first
those the reader can read, then those it can only name, each group in name order. So when `max-realms` cuts
the list, it cuts realms the reader cannot read first. A realm named twice is watched once, and the log says
so. A realm named in `realm` or `realms` is always watched, even when `exclude-realms` would match it.

When `realm` is empty, the first name in `realms` is the first realm. The first realm is the one Canarealm
falls back to without Pro, so keep it stable.

`all-realms` is a switch on purpose. In YAML a bare `*` starts an alias, and in many shells an unquoted `*`
expands to file names, so `realms: *` would break in confusing ways.

Lists from environment variables are comma lists, like the other lists of Canarealm. A realm name with a
comma in it needs the indexed form: `CANAREALM_KEYCLOAK_REALMS_0=a,b`. A list from an environment variable
replaces the list in a configuration file; lists are never merged.

Wrong values stop the start with a clear message, for example:

```
Invalid Keycloak configuration (canarealm.keycloak): canarealm.keycloak.realms[1] must not be blank
Invalid Keycloak configuration (canarealm.keycloak): canarealm.keycloak.max-realms must be from 1 to 500, but was 0
```

## The reader account

Canarealm reads every realm with one account and never writes with it. There are two ways to give that
account access to several realms. I recommend the first one.

### Recommended: one reader in the master realm

A client in the master realm can read another realm when it holds roles of that realm's client in master.
Keycloak creates one such client per realm, named `<realm>-realm` (for example `partners-realm`). For each
watched realm the reader needs exactly these four roles of `<realm>-realm`:

| Role | Why |
|---|---|
| `view-realm` | The realm settings and roles |
| `view-clients` | Clients, client scopes and their mappings (includes `query-clients`) |
| `view-events` | Admin events, for the "Who" lines |
| `view-identity-providers` | Identity providers and their mappers |

These are the same four roles a reader inside one realm needs (see [reader-permissions.md](reader-permissions.md)),
only taken from the realm's client in master instead of `realm-management`.

Measured on Keycloak 26.8.3:

- The roles must be on the client's service account **and**, with Full scope allowed off, in its dedicated
  scope. With the roles on the service account only, every call answers 403.
- The reader needs the client scope `kc-admin-api` as a default scope, like a reader inside a realm.
  Without it every admin call answers 401.
- The token is a master token (60 seconds by default). Every realm's admin API accepts it.
- A new grant works at once, even with a token fetched before it.
- A master reader with these roles sees exactly what a reader inside the realm sees, call for call.
- It still cannot read users, the user count or client secrets, and it cannot write anything: creating
  roles or users, changing the realm, deleting a role and creating a realm all answer 403. In the master
  realm itself it cannot read users, clients or admin events.

The easiest way to keep this tidy is one master realm role, `canarealm-reader-realms`, that holds the roles
of every watched realm. You give that one role to the reader once, and adding a realm later is one step:
add its four roles to the role. When a realm is deleted, Keycloak removes its roles from the role by itself.

Do not give the reader `create-realm`. Keycloak gives anyone who creates a realm full rights on it.

#### In the admin console

In the **master** realm:

1. **Clients > Create client**: client ID `canarealm-reader`, client authentication on, service account
   roles on, every other flow off.
2. On the client, **Credentials**: copy the secret for `CANAREALM_KEYCLOAK_READER_CLIENTSECRET`.
3. **Client scopes** tab: add `kc-admin-api` as a **Default** scope. Open the dedicated scope
   (`canarealm-reader-dedicated`) and turn **Full scope allowed** off.
4. **Realm roles > Create role**: `canarealm-reader-realms`. On its **Associated roles** tab, choose
   **Filter by clients** and add `view-realm`, `view-clients`, `view-events` and `view-identity-providers`
   of `shop-realm`, then the same four of `partners-realm`, and so on for each realm.
5. Back on the client, **Service account roles**: assign `canarealm-reader-realms`, and unassign
   `default-roles-master`.
6. Dedicated scope, **Scope** tab: assign `canarealm-reader-realms` there too.

#### With curl

These are the calls I measured. `$KC` is the Keycloak base URL and `$TOKEN` an admin token of the master
realm.

```bash
api="$KC/admin/realms/master"
curl -sf -X POST "$api/clients" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"clientId":"canarealm-reader","publicClient":false,"serviceAccountsEnabled":true,
       "standardFlowEnabled":false,"directAccessGrantsEnabled":false,"fullScopeAllowed":false,
       "defaultClientScopes":["kc-admin-api"]}'
client=$(curl -sf "$api/clients?clientId=canarealm-reader" -H "Authorization: Bearer $TOKEN" | jq -r '.[0].id')
user=$(curl -sf "$api/clients/$client/service-account-user" -H "Authorization: Bearer $TOKEN" | jq -r .id)
curl -sf -X POST "$api/roles" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"canarealm-reader-realms"}'
role=$(curl -sf "$api/roles/canarealm-reader-realms" -H "Authorization: Bearer $TOKEN" | jq -c '[{id, name}]')
for realm in shop partners; do
  owner=$(curl -sf "$api/clients?clientId=$realm-realm" -H "Authorization: Bearer $TOKEN" | jq -r '.[0].id')
  roles="[]"
  for name in view-realm view-clients view-events view-identity-providers; do
    one=$(curl -sf "$api/clients/$owner/roles/$name" -H "Authorization: Bearer $TOKEN" | jq -c '{id, name}')
    roles=$(jq -c --argjson r "$one" '. + [$r]' <<<"$roles")
  done
  curl -sf -X POST "$api/roles/canarealm-reader-realms/composites" -H "Authorization: Bearer $TOKEN" \
    -H 'Content-Type: application/json' -d "$roles"
done
curl -sf -X POST "$api/users/$user/role-mappings/realm" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d "$role"
curl -sf -X POST "$api/clients/$client/scope-mappings/realm" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d "$role"
```

Then take the secret from `GET $api/clients/$client/client-secret`, and remove `default-roles-master` from
the service account (`DELETE $api/users/$user/role-mappings/realm` with that role in the body).

#### With kcadm.sh

The same steps with the admin CLI. I measured the curl calls above; these lines do the same thing with
`kcadm.sh` and were not run in the lab.

```bash
kcadm.sh config credentials --server https://sso.example.com --realm master --user admin
kcadm.sh create clients -r master -s clientId=canarealm-reader -s publicClient=false \
  -s serviceAccountsEnabled=true -s standardFlowEnabled=false -s directAccessGrantsEnabled=false \
  -s fullScopeAllowed=false -s 'defaultClientScopes=["kc-admin-api"]'
kcadm.sh create roles -r master -s name=canarealm-reader-realms
kcadm.sh add-roles -r master --rname canarealm-reader-realms --cclientid partners-realm \
  --rolename view-realm --rolename view-clients --rolename view-events --rolename view-identity-providers
kcadm.sh add-roles -r master --uusername service-account-canarealm-reader --rolename canarealm-reader-realms
kcadm.sh remove-roles -r master --uusername service-account-canarealm-reader --rolename default-roles-master
```

The dedicated scope mapping (step 6 of the console steps) has no short kcadm command; add it in the admin
console or with the last curl call above.

#### Checking it

In the lab, `docker/keycloak/scripts/check-master-reader.sh` logs in as the master reader and probes every
realm it should watch: the reads Canarealm needs must answer 200, user reads and writes must answer 403. It
exits 0 when everything is as expected and 2 when some realms cannot be read yet. You can run it against your
own Keycloak with `KC_URL`, `KC_ADMIN_USERNAME`, `KC_ADMIN_PASSWORD` and `MASTER_READER_CLIENT_SECRET` set.

### Alternative: a reader in each realm

Leave `canarealm.keycloak.reader.realm` empty and create the client `canarealm-reader` in every watched
realm, exactly as in [reader-permissions.md](reader-permissions.md), with the **same secret** in each realm.
Canarealm then logs in to each realm with its own token. This works for a few named realms. It does not
work with `all-realms`: a client of one realm can list and read only that realm. Each realm's admins can
also disable or change the reader, and the reader's logins show up as events in every realm.

## When a new realm is created

A master reader has no rights on a realm nobody granted it. Measured on Keycloak 26.8.3:

- `GET /admin/realms` lists only the realms the reader holds some role of. A realm without any grant is not
  in the list, so `all-realms` cannot see it.
- For a realm that exists but has no grant, `GET /admin/realms/<name>` answers with four to six fields
  instead of the full settings. For a realm that does not exist it answers 404.

What Canarealm does with this:

- A realm you **name** in `realms` is checked every round. If it does not exist yet, the check fails with
  "realm 'later' was not found" and Settings shows **Not found**. Once it exists, the check fails with
  "the reader client needs the role view-realm of client 'later-realm' in realm master" and the log says
  once:

  ```
  WARN Realm 'later' at https://sso.example.com cannot be read: add the roles view-realm, view-clients, view-events and view-identity-providers of client 'later-realm' to the master realm role 'canarealm-reader-realms' (or, without that role, give them to client 'canarealm-reader' of realm master on its service account and in its dedicated scope; see docs/realms.md); the other realms are checked as usual
  ```

  After you add the roles, the next round reads the realm. No restart is needed.
- With `all-realms`, a realm appears as soon as the reader holds **any** role of it. If it holds only some
  of the four, the realm is watched and reported as **Cannot read** with the role that is missing, as above.
- If you also give the reader `view-clients` of `master-realm`, Canarealm finds realms it has no role of at
  all: it looks for the `<name>-realm` clients in master, confirms each realm, and reports it as
  **Cannot read**. The price is read access to the settings of master's clients (their secrets stay
  masked). Without that role, an ungranted realm stays invisible, and the log and Settings say so once.
- A realm that `all-realms` found earlier and that drops out of the list (the reader lost all of its roles,
  or the realm was deleted) is not silently dropped. The log warns once with `Realm 'X' at … is no longer
  visible to the reader`, and All realms and Settings show it as not watched with that reason. Its history
  stays readable. When the reader gets its roles back, the realm is watched again.

To leave a new realm alone instead, add it to `canarealm.keycloak.exclude-realms`.

A realm that is renamed in Keycloak shows up as a new realm with a new first snapshot, because Canarealm
keeps realms by server URL and name. The history of the old name stays readable.

## What happens per realm

- **Checks.** One round of checks runs every `check-interval`. By default the realms are checked one after
  another, which is gentle on Keycloak; `parallel-checks` (up to 4) checks a few at the same time. A realm
  that fails or is slow never stops the others: each realm's check has its own log line, its own error and
  its own record. When a round is still running at the next start, that start is skipped:
  `Round of checks skipped: the previous round is still running`. When a round takes longer than the
  interval, the log says so and suggests a longer interval or more parallel checks.
- **Snapshots, changes, rules and problems** belong to their realm. A change in `partners` can only open a
  problem in `partners`. The rules and their limits are the same for every realm.
- **Ids are global.** Problems, changes and undo runs keep one id across all realms, so the Open problem
  buttons in Telegram, Slack and Teams and the PagerDuty links (`/problems/<id>`) and the problem ids named in e-mails keep working, whatever
  realm is selected.
- **`canarealm.problems.accepted`** keeps global problem ids. Each id is closed in its own realm at the
  start of that realm's next check.
- **Alerts** always name the realm, in the subject and in the first lines of the body:
  `[Canarealm] DANGER realm partners: Role SALES_MANAGER was added to client scope 'roles'`.
- **Log lines** about one realm name it, for example `Check 12 of realm 'partners': changed, ...` and
  `Problem 7 of realm 'partners' was accepted in the web interface by admin`.

## Token canary in several realms

The token canary of the first realm stays as it is: `canarealm.keycloak.canary.*` and
`canarealm.canary.expect.*` (see [canary.md](canary.md)). Another realm gets a canary only when you add an
entry for it, with a canary client of its own in that realm:

| Property | Environment variable | Meaning |
|---|---|---|
| `canarealm.canary.realms[n].realm` | `CANAREALM_CANARY_REALMS_0_REALM` | The realm |
| `canarealm.canary.realms[n].client-id` | `CANAREALM_CANARY_REALMS_0_CLIENTID` | Its canary client, `canarealm-canary` when empty |
| `canarealm.canary.realms[n].client-secret` | `CANAREALM_CANARY_REALMS_0_CLIENTSECRET` | Its secret (required) |
| `canarealm.canary.realms[n].expect.*` | `CANAREALM_CANARY_REALMS_0_EXPECT_REALMROLES`, `..._EXPECT_CLIENTROLES_0_CLIENT`, … | What that realm's tokens must contain |

Which expectations carry over from `canarealm.canary.expect`:

- `realm-access` and `max-lifetime` carry over unless the realm's entry sets them.
- `realm-roles`, `client-roles`, `audience` and `claims` never carry over, so the role names of one realm
  never fail another realm's canary.
- The issuer is the realm's own URL. If you set `canarealm.canary.expect.issuer`, its base (everything before
  `/realms/`) is kept and the realm name is put after it. An entry can set its own `expect.issuer`.

`interval`, `initial-delay`, `errors-before-warning`, `keys-cache` and `algorithms` are shared. The canary of
a realm that is not watched at the moment pauses and keeps its earlier runs. A realm without an entry has no
canary; its token canary page says so and shows what to add.

Each entry is checked at startup. An entry without a realm or without a secret, a realm named twice, or an
entry for the first realm stops the start with a clear message; the first realm's canary is set in
`canarealm.keycloak.canary` and `canarealm.canary.expect` as before.

## Undo in several realms

Undo has one writer account (see [undo.md](undo.md)). It writes only to the realm of the change you undo,
which Canarealm takes from the stored change, never from the page.

- A **writer in the master realm** can write every realm it holds the roles of: `manage-clients`,
  `manage-realm` and `manage-identity-providers` of `<realm>-realm`, on the service account and in the
  dedicated scope. Keycloak refuses writes to a realm it has no roles of (403) and the undo stops there; the
  preview lists the roles each step needs, as roles of `<realm>-realm` in realm master.
- A **writer inside one realm** writes only that realm. For a change of another realm the preview refuses:
  "Undo cannot write realm partners. The writer client canarealm-writer belongs to realm shop, …".
- A change of a realm that is not watched at the moment cannot be undone; the preview says why.
- The plan you confirm is bound to its realm, so a confirmation cannot be used for another realm.
- The Undo section in Settings says where Undo writes: for a writer in master "the realm of the change you
  undo, in any realm whose <realm>-realm roles the writer holds", for a writer inside one realm "realm shop
  only, …; changes of other realms cannot be undone". The startup log says the same.
- Log lines of an undo name the realm: `Undo 1 of realm 'partners' step 1 of 1 done: …`.

## Web interface

With more than one watched realm:

- The top bar shows the realm you are in and opens a list of all realms, each with its open problems or its
  state (`Cannot read`, `Not found`, `Check failed`, `Waiting`). The list is a plain disclosure with links,
  so it works with the keyboard and without JavaScript.
- **All realms** (`/realms`) lists every realm with its state, open problems, last check, last change and
  token canary, most urgent first or by name, and names the realms that are not watched and why.
- The realm of a page is in its URL: `/?realm=partners`, `/changes?realm=partners`,
  `/problems?realm=partners&state=open`, `/canary?realm=partners`, `/undo?realm=partners`. A list page without
  `realm` redirects (302) to the first realm, so old bookmarks keep working. An unknown realm answers 404.
- Item pages keep their global ids (`/problems/7`, `/changes/41`, `/undo/3`) and take the realm from the
  item, so links from alerts open the right realm.
- The sidebar count is the selected realm's; **All realms** shows the count over all watched realms.
- **Settings** has a **Realms** section with the realm settings and a table of every realm: watched or not
  and why, reader access, and last check. For a realm the reader cannot read it shows the roles to add.

With one realm, none of this appears and the URLs stay as they are.

## Health

`/actuator/health` gets a `realms` component. It is always UP: a realm that cannot be read never makes
Canarealm DOWN, the same as a Keycloak outage today. Health details are off by default, so anonymous
callers see only `{"status":"UP"}`. If you turn details on
(`MANAGEMENT_ENDPOINT_HEALTH_SHOWDETAILS=when-authorized`), the component shows how many realms are watched
and how many Canarealm cannot check, and lists each realm with its access state, last check, outcome and
failed checks in a row. It holds no URLs, secrets or error texts.

## Without Pro, or when the license ends

Without a Pro license that includes `all-realms`, and in the community build, Canarealm watches only the
first realm, whatever else is configured. It never fails to start because of this, and it says so:

```
WARN More realms are configured (canarealm.keycloak.realms: partners, hr), but watching more than one realm needs a Canarealm Pro license; Canarealm watches only realm 'shop'. The history of the other realms is kept
```

A build from the community source says "but this build has no Pro module, so it watches one realm" in the
same place. The startup line then names only the first realm and lists the others as not watched:

```
Canarealm 0.1.0 configured for realm 'shop' at https://sso.example.com (reader client 'canarealm-reader' of realm master, check interval PT5M; also configured: 'partners', 'hr', not watched: watching more than one realm needs a Canarealm Pro license)
```

The dashboard says it in plain words: "Canarealm watches one realm: shop. 2 more realms are configured
(partners, hr), but watching more than one realm needs Canarealm Pro. Canarealm does not check them; what
it stored earlier stays readable." Settings lists those realms with "No: needs Canarealm Pro". There is no
realm switcher and no redirect. Stored history of other realms is never deleted: Settings links to it, its
dashboard shows what was stored without a next check, and its problems and changes still open from their
own pages.

When a license ends while Canarealm runs, the other realms pause from the next round and their history is
kept. When the license is renewed, they are checked again. A key that gains `all-realms` while Canarealm
runs takes effect after a restart, like the other Pro features.

## Troubleshooting

| You see | What it means |
|---|---|
| `Realm 'X' at … cannot be read: …` | The reader is missing roles of `X-realm`. Add them to `canarealm-reader-realms`; the next round reads the realm |
| `Realm 'X' at … is no longer visible to the reader` | With `all-realms`, the reader lost every role of `X-realm`, or the realm was deleted. Grant the roles again to watch it |
| `Realm 'X' was not found at … (HTTP 404): it may have been deleted or renamed` | The realm does not exist (yet), or was deleted or renamed. Its history stays readable; create it, or remove it from `realms` |
| `… was rejected with HTTP 401 even with a new token` on every realm | The master reader lacks `kc-admin-api`, or a role scope mapping on master's `kc-admin-api` scope excludes it. Check that scope in the master realm |
| `The realms at … could not be listed: …` | The listing failed; Canarealm keeps checking the realms it already knows |
| `… more than canarealm.keycloak.max-realms …` | Raise `max-realms`, or exclude realms you do not need |
| `Checks of N realms took …, longer than the check interval` | Raise `check-interval` or `parallel-checks` |
| A realm you expect is missing with `all-realms` | The reader holds no role of it, or `exclude-realms` matches it |
| `Realm 'X' at … cannot be checked: …` | Canarealm could not set up the objects for that realm. The realm switcher shows **Check failed**, and Settings shows the reason; the other realms are checked as usual |
| `The realm list at … has a name that Canarealm cannot use: …` | Keycloak returned a realm name that is blank, has spaces around it or control characters in it, or is longer than 255 characters. That realm is skipped |

## Lab

The lab has a second realm, `partners`, next to `shop`, and scripts to set up a master reader and to create a
third realm while Canarealm runs. See [docker/keycloak/README.md](../docker/keycloak/README.md#several-realms-pro).
