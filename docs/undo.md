# Undo (Pro)

Undo puts back what a stored change did in Keycloak. It works from a change or from the problem the change
opened: Canarealm shows the plan first (a dry run), checks it against Keycloak, and writes nothing until a
signed-in administrator confirms it. Then it writes small, targeted fixes through the admin REST API, one
step after the other, checks the realm right away and, with the token canary on, runs the canary. A
problem that the undo fixes closes as fixed, with the note "it was undone in Canarealm by <user>".

Undo is a Canarealm Pro feature (`guided-undo`). It is part of the official image and needs a Canarealm Pro
license there; a build from the community source has no Undo. It also needs a second Keycloak client, the
writer, because Canarealm's reader can only read and is never used to write. Without the writer, the Undo
pages show what an undo would do and explain what to set up; nothing else changes.

## What Undo does

1. **Plan.** From the two snapshots of the change, Canarealm builds the list of admin API operations that
   turn the state after the change back into the state before it. Each step has one plain sentence, for
   example "Remove role SALES_MANAGER from the realm scope mapping of client scope 'roles'". The steps run in
   this order: remove what the change added to links (scope mappings, composite roles, default and
   optional client scopes, protocol mappers), re-create deleted protocol mappers, set settings back, add
   links again that the change removed, and last delete objects the change created.
2. **Check.** Canarealm reads the realm again with the reader and compares every step with Keycloak now:
   - a step whose object still looks as the change left it is ready;
   - a step whose object is already as before the change is skipped ("already as before, nothing to
     write");
   - a step whose object changed since (by someone else, or by a later change) is a **conflict**. Any
     conflict refuses the whole undo, says which step and why, and names the later change when Canarealm
     stored one. Nothing is written;
   - an object that was renamed after the change (Canarealm follows Keycloak's ids for that) is a conflict
     too, and so is a created object that Keycloak now has under the same name but with another id (it was
     deleted and created again). It is never reported as "already as before".
3. **Preview.** The page lists the steps, what each one undoes, the problems it fixes, the rights it needs,
   what cannot be undone here (with how to do it by hand), and the writer account that will write.
4. **Confirm.** A confirmation dialog (or, without JavaScript, a confirmation page) lists the steps again.
   Some steps need the object's name typed exactly (see [Typed confirmation](#typed-confirmation)).
5. **Write.** Right before the first write Canarealm reads the realm with the reader once more and builds
   the plan again. When it is not the plan you confirmed, it stops before writing anything. Otherwise the
   writer signs in and writes the steps in order. Before each later step Canarealm reads the realm again and
   checks that step once more, so an edit made in Keycloak while the undo runs stops it instead of being
   overwritten. Keycloak's admin API has no conditional writes, so an edit made in the moment between that
   read and the write is not seen; the check after the undo then shows the step as different. Each of these
   reads covers the whole realm, so on a large realm an undo of many steps takes a few seconds longer.
   Canarealm stops at the first step that fails. A scheduled check that is due while an undo
   runs is skipped (the log says so), and the next one runs as usual.
6. **Check after the undo.** Canarealm checks the realm at once and stores the result like every other
   change. A problem whose change was undone closes as `FIXED` with its normal "fixed" alert, and the reason
   starts with "it was undone in Canarealm by admin (administrator password), undo 1". No other alert is
   sent. The token canary then runs (with a Pro license that includes it), so a canary problem closes as
   well when the token is right again.
7. **Record.** Every undo is stored: who started it, when, the change and problem, the plan, and the result
   of each step. The result page shows it, and **Undo history** lists all of them.

## What Undo can put back

The undo of each change item, and the right the writer needs for it (roles of the client `<realm>-realm`
in the master realm, or of `realm-management` in the watched realm; measured on Keycloak 26.8.3):

| Change item | What the undo writes | Rights |
|---|---|---|
| A realm role added to or removed from the scope mapping of a client scope or a client's dedicated scope | `DELETE` or `POST .../scope-mappings/realm` with that role | manage-clients, manage-realm |
| A client role added to or removed from such a scope mapping | `DELETE` or `POST .../scope-mappings/clients/{client}` | manage-clients |
| A protocol mapper of a client or client scope deleted | the mapper again, with its settings from before (`POST .../protocol-mappers/models`) | manage-clients, manage-realm |
| A protocol mapper changed | its settings from before, config replaced as a whole (`PUT .../protocol-mappers/models/{id}`) | manage-clients, manage-realm |
| A protocol mapper added | `DELETE .../protocol-mappers/models/{id}` | manage-clients, manage-realm |
| A client scope added to or removed from the realm default or optional client scopes | `DELETE` or `PUT /default-default-client-scopes/{id}` (or `default-optional-`) | manage-realm |
| A client scope added to or removed from a client's default or optional client scopes | `DELETE` or `PUT /clients/{id}/default-client-scopes/{id}` (or `optional-`) | manage-clients |
| Client settings: redirect URIs, web origins, the standard and implicit flow, direct access grants, bearer-only, consent, full scope allowed, front-channel logout, root, base and admin URL, name, description, enabled, and attributes such as token lifetimes | one partial `PUT /clients/{id}` with only those fields; an attribute that the change added is removed again | manage-clients |
| A client made public, or made confidential | `PUT /clients/{id}` with `publicClient` only, after the client id is typed (see below) | manage-clients |
| Realm settings: Require SSL, brute-force detection and its settings, token, session and action lifetimes, the password policy, OTP policy, login settings, the flows bound to the realm | one `PUT` of the realm with those fields, plus the realm's current attributes and device-flow settings (and the whole OTP policy when an OTP setting is set back), read with the reader just before; a partial `PUT` without them would reset CIBA, PAR and device-flow settings to Keycloak's defaults. A password policy that the change added is removed again | manage-realm |
| A role added to or removed from a composite role (for example a role in the default roles) | `DELETE` or `POST .../roles/{role}/composites` | manage-realm (manage-clients for client roles); a `realm-management` role only when the writer holds it, see below |
| The requirement of a step in an authentication flow (for example OTP turned off) | the step from Keycloak with only the requirement set back (`PUT /authentication/flows/{flow}/executions`) | manage-realm |
| A required action switched on or off, or made a default action | the required action from Keycloak with only that switch set back | manage-realm |
| A setting of an identity provider changed, when no secret is involved | the provider from Keycloak with that setting set back (`PUT /identity-provider/instances/{alias}`) | manage-identity-providers |
| A mapper added to an identity provider | `DELETE .../mappers/{id}` | manage-identity-providers |
| A realm role, client role, client, client scope or identity provider created by the change | `DELETE` of that object (roles by their id, `DELETE /roles-by-id/{id}`), after its name is typed, and only when Keycloak still has the object with the id recorded in the change's snapshot | manage-realm (realm roles), manage-clients, manage-identity-providers |

Canarealm looks up every Keycloak id fresh, with the reader, right before each write: clients by client
id, client scopes and roles by name, mappers by name, flow steps by their position, checked against their
display name, provider and level. A name that Keycloak has more than once is refused, and so is an answer
that is not the kind of object asked for (for example a client where a client role was expected).

Removing a `realm-management` role such as `manage-users` from a composite role needs a writer that holds
that role itself; Keycloak answers 403 otherwise. Such a step is planned only when the role is listed in
`canarealm.undo.writer.admin-roles` (after you gave the writer that role); otherwise it is listed as "Not
undoable here", and the other steps of the undo still run. `realm-admin` is never removed by Canarealm:
only a realm administrator may, and the writer must never be one.

## What Undo does not put back

These items are listed on the preview as "Not undoable here", each with how to do it by hand (the How to
fix text of its problem, when it has one):

- renames (the new name may already be used elsewhere);
- deleted clients, client scopes, roles, identity providers and flows: their ids, secrets and links to
  users are not in the snapshot, so a new object would not be the old one;
- the structure of authentication flows (steps added, removed or moved);
- components (user federation, key providers), groups and their role mappings;
- any value that is a secret or masked (`**********`), and identity providers with secret settings, because
  Keycloak needs the whole provider to change it;
- settings that were not set before the change and that Keycloak cannot unset;
- Canarealm's own reader, canary and writer clients and the client scopes they use, and Keycloak's built-in
  clients, roles and client scopes (such as `kc-admin-api`, `roles` or `basic`);
- links to an object that the same change deleted (for example a client scope that was in the default
  scopes): the object is not re-created, so the link cannot come back;
- names that cannot be typed safely (control, invisible or right-to-left characters);
- more than 5 deletions in one undo (the others by hand), and plans with more than 50 steps;
- format changes after a Canarealm upgrade, and lost reader permissions (they are not changes of the realm).

An undo restores the state before one change. Later changes to other settings, and settings changed in
Keycloak since the last check, stay as they are, and the preview says so. Undoing a change that fixed
problems brings those problems back, and so does an undo that the risk rules would flag (Canarealm runs the
rules on the undo before it offers it); the preview names those problems in a banner, and the realm name
must be typed. A change that an undo made is not undone from Canarealm.

## Full restore of an earlier snapshot: not offered

Canarealm does not restore a whole earlier snapshot, for example with Keycloak's partial import. It was
tested against Keycloak 26.8.3 and is not safe:

- Snapshots have no ids and no secrets. A partial import with "overwrite" deletes and re-creates clients and
  roles with new ids: users and groups lose their role mappings (Canarealm cannot see them), service
  accounts lose their roles (the reader would lose its own read access), and client secrets become the
  literal text `**********`.
- A partial import covers only users, groups, clients, roles and identity providers. Realm settings, client
  scopes, default scopes, flows, required actions and components are not restored, and objects that a
  change added are never removed.
- A partial import needs `manage-realm`, and with it a caller can create a user who holds `realm-admin`.

Undo therefore works step by step on what one change did, and everything else is done by hand.

## The writer account

The writer is a confidential client with a service account and only the roles the undo steps need. Create
it in the **master** realm. A writer inside the watched realm works too, but it is part of that realm's
snapshots, and any administrator of that realm with `manage-clients` can read or reset its secret.

The roles are those of the master client `<realm>-realm` (for realm `shop`: `shop-realm`):

| Role | For |
|---|---|
| `manage-clients` | scope mappings, protocol mappers, client default and optional scopes, client settings, deleting created clients, client roles and client scopes |
| `manage-realm` | realm settings, realm default and optional scopes, composite roles, flow steps, required actions, deleting created realm roles; also needed for realm-role scope mappings and protocol mappers |
| `manage-identity-providers` | identity providers and their mappers |

With several watched realms (Pro, see [realms.md](realms.md#undo-in-several-realms)), a writer in the master
realm can undo changes in every realm whose `<realm>-realm` roles it holds; give it the three roles of each
realm you want to undo in. A writer inside one realm can only undo changes of that realm, and the preview
refuses changes of the other realms. Undo always writes to the realm of the stored change, and the plan you
confirm is bound to that realm.

Never give the writer the master role `admin` or `create-realm`, or `realm-admin`, `manage-users`,
`impersonation`, `manage-authorization` or `manage-events`. With *Full scope allowed* off, the same roles
must also be in the client's dedicated scope. On Keycloak 26.8.2 and later the client needs the client
scope `kc-admin-api`. Canarealm never reads with the writer: every read, including the check of each step
right before it is written, is done by the reader.

### In the admin console

1. Realm **master** › **Clients** › **Create client**: client type OpenID Connect, client id
   `canarealm-writer`. **Client authentication** on, **Service accounts roles** on, **Standard flow**,
   **Direct access grants** and **Implicit flow** off. Save.
2. **Credentials**: copy the client secret.
3. **Client scopes**: add `kc-admin-api` as a default scope (Keycloak 26.8.2 and later).
4. **Service accounts roles** › **Assign role** › filter by clients: `shop-realm` `manage-clients`,
   `manage-realm` and `manage-identity-providers`. Remove `default-roles-master`.
5. **Advanced** (or **Client scopes** › the dedicated scope): turn **Full scope allowed** off and add the same
   three roles to the dedicated scope.

### With curl

```bash
KC=https://sso.example.com
REALM=shop
TOKEN=$(curl -s -d grant_type=password -d client_id=admin-cli -d username=admin --data-urlencode password="$KC_ADMIN_PASSWORD" \
  "$KC/realms/master/protocol/openid-connect/token" | jq -r .access_token)
API="$KC/admin/realms/master"
SECRET=$(openssl rand -hex 24)

curl -s -X POST "$API/clients" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d "{
  \"clientId\": \"canarealm-writer\", \"publicClient\": false, \"secret\": \"$SECRET\",
  \"serviceAccountsEnabled\": true, \"standardFlowEnabled\": false, \"implicitFlowEnabled\": false,
  \"directAccessGrantsEnabled\": false, \"fullScopeAllowed\": false,
  \"defaultClientScopes\": [\"kc-admin-api\"], \"optionalClientScopes\": []}"
WC=$(curl -s "$API/clients?clientId=canarealm-writer" -H "Authorization: Bearer $TOKEN" | jq -r '.[0].id')
WU=$(curl -s "$API/clients/$WC/service-account-user" -H "Authorization: Bearer $TOKEN" | jq -r .id)
RC=$(curl -s "$API/clients?clientId=$REALM-realm" -H "Authorization: Bearer $TOKEN" | jq -r '.[0].id')
ROLES=$(for r in manage-clients manage-realm manage-identity-providers; do
  curl -s "$API/clients/$RC/roles/$r" -H "Authorization: Bearer $TOKEN"; done | jq -sc 'map({id, name})')
curl -s -X POST "$API/users/$WU/role-mappings/clients/$RC" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d "$ROLES"
curl -s -X POST "$API/clients/$WC/scope-mappings/clients/$RC" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d "$ROLES"
echo "$SECRET"
```

Remove `default-roles-master` from the service account in the admin console, or with
`DELETE $API/users/$WU/role-mappings/realm` and the role as body.

### With kcadm.sh

```bash
kcadm.sh config credentials --server https://sso.example.com --realm master --user admin
kcadm.sh create clients -r master -s clientId=canarealm-writer -s publicClient=false \
  -s serviceAccountsEnabled=true -s standardFlowEnabled=false -s implicitFlowEnabled=false \
  -s directAccessGrantsEnabled=false -s fullScopeAllowed=false -s 'defaultClientScopes=["kc-admin-api"]'
kcadm.sh add-roles -r master --uusername service-account-canarealm-writer --cclientid shop-realm \
  --rolename manage-clients --rolename manage-realm --rolename manage-identity-providers
kcadm.sh remove-roles -r master --uusername service-account-canarealm-writer --rolename default-roles-master
WC=$(kcadm.sh get clients -r master -q clientId=canarealm-writer --fields id --format csv --noquotes)
RC=$(kcadm.sh get clients -r master -q clientId=shop-realm --fields id --format csv --noquotes)
kcadm.sh get clients/$RC/roles -r master --fields id,name | \
  jq '[.[] | select(.name == "manage-clients" or .name == "manage-realm" or .name == "manage-identity-providers")]' | \
  kcadm.sh create clients/$WC/scope-mappings/clients/$RC -r master -f -
kcadm.sh get clients/$WC/client-secret -r master
```

### Configure Canarealm

```bash
export CANAREALM_UNDO_WRITER_REALM=master
export CANAREALM_UNDO_WRITER_CLIENTID=canarealm-writer
export CANAREALM_UNDO_WRITER_CLIENTSECRET=...
```

All settings are in [configuration.md](configuration.md#undo). The writer signs in at
`<url>/realms/<writer realm>/protocol/openid-connect/token` and writes to `<url>/admin/realms/<realm>`, the
same Keycloak URL as the reader: Keycloak accepts the token only for the URL it was issued through. Startup
never connects to Keycloak; the writer signs in only when an undo is confirmed, with a new token for that
undo, which is dropped afterwards.

## Typed confirmation

Most undos need only the confirmation button. These steps need a name typed, exactly and with the same
upper and lower case (spaces around it are ignored):

- deleting an object that the change created: the role, client, client scope or identity provider name;
- making a client confidential or public again: the client id. When a client becomes confidential again,
  Keycloak gives it a new secret. The applications that use it need that secret from the client's
  **Credentials** tab; Canarealm never shows or stores it;
- an undo that makes the realm less safe again (it brings back a problem the change fixed, or the risk rules
  would open one): the realm name.

A step that is already as before needs no name, because nothing is written for it. A wrong name shows the
confirmation again with the reason, and nothing is written.

## In the web interface

- **Undo…** appears on the page of a change (card "Undo this change") and of an open problem (next to
  **Accept…**). For a token canary problem it undoes the likely cause.
- `/changes/{id}/undo` is the preview, `/changes/{id}/undo/confirm` the confirmation without JavaScript,
  `/undo/{id}` the result and `/undo` the **Undo history** (in the menu under Administration).
- A link alone only opens a preview. The confirmation is a `POST` with the CSRF token and a single-use
  token that expires after 10 minutes and is bound to the change, the options and the plan's fingerprint.
  A second submit of the same form shows the result of the first one, or its progress while it still runs.
- One undo runs at a time per realm (the database refuses a second one). A change that was undone cannot
  be undone again; if the same change is made again, it is a new change.
- **Leave out the deletions** undoes everything except the deletions of created objects.
- The result page shows each step (done, already as before, failed, unknown, not run), the check that
  followed with its snapshot hash and whether it equals the snapshot before the change (and why not), the
  problems of the change and the canary run that followed. When a step's answer did not come back, the
  page says that Canarealm does not know whether it was written; when the check after the undo failed, it
  says the steps are written but not checked yet.

## Audit and logs

Each undo is stored in the tables `undo_run` and `undo_step`: who started it (user name and sign-in
method), when, the change and problem, the writer client and realm, the plan (sentences and kinds only),
its fingerprint, every step's outcome with the HTTP status and a cleaned error, and the snapshot, change and
check that followed. No secret, token, request body or Keycloak answer is stored. The pages never change
or delete these records. An undo that was still running when Canarealm stopped is marked as interrupted at
the next start.

The log has one line when an undo starts, one per step and one when it ends. A step's line is its sentence,
which names settings and their values from before the change; secrets and hidden values never appear
("its value before"):

```
Undo 1 of change 1 started by admin (administrator password): 2 steps as client 'canarealm-writer' of realm master
Undo 1 step 1 of 2 done: Remove role SALES_MANAGER from the realm scope mapping of client scope 'roles'
Undo 1 step 2 of 2 done: Delete realm role SALES_MANAGER, which change 1 created
Undo 1 ended: done, 2 of 2 steps written; the check found snapshot 3 (2f32a6bb0a16), the same as before change 1
```

Keycloak's own admin events record the writes too, as calls of the writer's client from the master realm;
the next change's "Who" lines show them.

## Security notes

- **The writer can change the realm.** With `manage-clients` it can read every client secret of the realm;
  with `manage-realm` it can change flows, user federation and realm settings, and its rights come close to a
  realm administrator's. Treat its secret like an administrator password.
- **Keep it optional.** Without the writer settings Canarealm stays read-only. `canarealm.undo.enabled=false`
  hides Undo also with a license. You can keep the writer client disabled in Keycloak and turn it on only
  when you need it.
- **Rotate the secret** in the client's **Credentials** tab and in `CANAREALM_UNDO_WRITER_CLIENTSECRET`, and
  restart Canarealm.
- **Who may undo.** Every signed-in administrator of Canarealm may start an undo. If administrators sign in
  through Keycloak, whoever can grant the required role in that realm can use the writer: use a separate
  staff realm for signing in to Canarealm.
- **Audit.** Turn on admin events in Keycloak (without representations) to have Keycloak's own record of
  each write, and keep Canarealm's undo history.
- **Only over https.** When `canarealm.keycloak.url` is plain `http` and not this host, Undo stays off and
  says why; `canarealm.undo.allow-http=true` allows it for a network you trust.
- Restrict `/admin` and the master realm's token endpoint at the proxy to the networks that need them.

More is in [security.md](security.md#undo-and-the-writer-account).

## In the lab

`docker/keycloak/scripts/setup-writer.sh` creates the writer in the lab's master realm, and the lab
configuration already names it. The one-click demo, from `break-tokens.sh` to the pristine hash
`2f32a6bb0a16`, is in [docker/keycloak/README.md](../docker/keycloak/README.md#undo-in-the-lab).
