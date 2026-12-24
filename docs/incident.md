# The incident: one unused role took the roles out of every token

## What happened

An administrator created a new realm role, `SALES_MANAGER`, which nobody held yet. They then added it to
the **realm scope mapping of the client scope named `roles`** (admin console: *Client scopes → roles →
Scope → Assign role*). It probably looked like a harmless way to make sure the new role "shows up in the
token".

From that moment on, every newly issued access token was missing its `realm_access` claim and its
`resource_access` claim. Any application that authorises by role started to reject everyone: every user
appeared to have no roles at all. Tokens issued before the change kept their claims until they expired,
but every new login and every token refresh produced a token without roles, so the damage grew as
sessions refreshed. Nothing in Keycloak reported an error, because by Keycloak's rules this configuration
is valid.

## Why it happens

Keycloak only puts roles into a token through protocol mappers. The built-in client scope `roles` holds
the two mappers that do this: *realm roles*, which writes `realm_access.roles`, and *client roles*, which
writes `resource_access.<client>.roles`. It also holds the *audience resolve* mapper, which puts the
clients whose roles are in the token into `aud`. `roles` is a realm default client scope, so every client
gets it as a default scope unless someone removed it. As long as that scope is applied, the roles appear
in the token.

A client scope can also have **role scope mappings**. Keycloak then treats those roles as a
**permission to use the scope**:

> When a client scope does not have any role scope mappings defined, each user is permitted to use this
> client scope. However, when a client scope has role scope mappings defined, the user must be a member
> of at least one of the roles. There must be an intersection between the user roles and the roles of the
> client scope. Composite roles are factored into evaluating this intersection.
>
> If a user is not permitted to use the client scope, no protocol mappers or role scope mappings will be
> used when generating tokens. The client scope will not appear in the *scope* value in the token.
>
> - Keycloak Server Administration Guide, section "Client scopes permissions"

The `roles` scope normally has **no** role scope mappings, so every user may use it. Adding
`SALES_MANAGER` changed that: only users holding `SALES_MANAGER` could use the scope. Nobody held it, so
Keycloak silently skipped the `roles` scope for **every** user and every service account. Its mappers
never ran, and `realm_access` and `resource_access` disappeared from all tokens, together with the
audiences that the audience resolve mapper adds.

In plain words: putting a role into a client scope's *Scope* tab does not add that role to the token.
It makes the whole scope conditional on the user having that role.

## Where Keycloak decides (verified in the source of 26.8.3)

All references below are to tag `26.8.3`. The class is
[`services/src/main/java/org/keycloak/services/util/DefaultClientSessionContext.java`](https://github.com/keycloak/keycloak/blob/26.8.3/services/src/main/java/org/keycloak/services/util/DefaultClientSessionContext.java):

- `getClientScopesStream()` (lines 138-143) keeps only the requested scopes that pass
  `isAllowed(clientScope)`.
- `isAllowed(...)` (lines 267-283) rejects a scope when `isClientScopePermittedForUser(clientScope)` is
  false, and logs `User '%s' not permitted to have client scope '%s'` at TRACE level.
- `isClientScopePermittedForUser(...)` (lines 285-315) contains the rule itself:
  - if `clientScope.getScopeMappingsStream()` is empty, the scope is permitted for everyone;
  - otherwise the scope roles are expanded (`RoleUtils.expandCompositeRoles`) and intersected with the
    user's expanded role mappings (`RoleUtils.getDeepUserRoleMappings`, loaded in `loadUserRoles()`).
    An empty intersection means "not permitted".
- `loadProtocolMappers()` (lines 325-341) takes protocol mappers **only** from the scopes returned by
  `getClientScopesStream()`. A scope that is not permitted therefore contributes no mappers, so there is
  no `realm_access` and no `resource_access`.

`TokenManager.getRequestedClientScopes(...)` in
[`services/src/main/java/org/keycloak/protocol/oidc/TokenManager.java`](https://github.com/keycloak/keycloak/blob/26.8.3/services/src/main/java/org/keycloak/protocol/oidc/TokenManager.java)
(lines 636-637) only collects the client itself, the client's default scopes and the requested optional
scopes. The permission filter is applied afterwards, in `DefaultClientSessionContext`.

## Sources

- Keycloak Server Administration Guide, "Client scopes permissions":
  https://www.keycloak.org/docs/latest/server_admin/index.html#client-scopes-permissions
  (anchor and wording checked on the published 26.x guide on 2026-12-20). The version-pinned source of
  this text is
  [`docs/documentation/server_admin/topics/clients/con-client-scopes.adoc`](https://github.com/keycloak/keycloak/blob/26.8.3/docs/documentation/server_admin/topics/clients/con-client-scopes.adoc),
  lines 122-129.
- Source code: `DefaultClientSessionContext.isClientScopePermittedForUser` at tag 26.8.3, as above.

## Reproduced in the lab

The lab in [`docker/keycloak/`](../docker/keycloak/README.md) reproduces the incident exactly.
[`break-tokens.sh`](../docker/keycloak/scripts/break-tokens.sh) creates `SALES_MANAGER` (held by
nobody) and adds it to the realm scope mapping of `roles`.
[`fix-tokens.sh`](../docker/keycloak/scripts/fix-tokens.sh) removes it again, and
[`verify-incident.sh`](../docker/keycloak/scripts/verify-incident.sh) checks the whole cycle. Observed on
Keycloak 26.8.3:

| Login | before | after break-tokens.sh | after fix-tokens.sh |
|---|---|---|---|
| alice (password grant, `shop-web`) | `realm_access` + `resource_access`, `aud` = `shop-api`, `account` | none of them | all back |
| bob | same as alice | none of them | all back |
| carol | same as alice | none of them | all back |
| canarealm-canary (client_credentials) | `realm_access` + `resource_access`, `aud` = `shop-api` | none of them | all back |

Other facts the lab showed:

- **It hits service accounts too.** The canary's client_credentials token lost `realm_access` in the
  same way. That is what makes a token canary a reliable detector.
- **No error anywhere.** Token requests still succeed with HTTP 200. Only the claims are gone.
- **The audience goes too.** Because the audience resolve mapper lives in `roles`, the tokens lost their
  whole `aud` claim (`shop-api`, `account`). A resource server that validates `aud` rejects such a token
  even if it does not look at roles at all.
- **The admin API keeps working during the incident.** Admin-API authorisation is decided from the
  server-side role model, not from the token's role claims (`AdminAuth.hasRealmRole` / `hasAppRole`:
  `user.hasRole(role) && client.hasScope(role)`, see
  [`AdminAuth.java`](https://github.com/keycloak/keycloak/blob/26.8.3/services/src/main/java/org/keycloak/services/resources/admin/AdminAuth.java)
  lines 76-105). The `canarealm-reader` account could still read the bad scope mapping while every token
  was broken, so Canarealm can still diagnose the incident and undo it.
- **Refreshing does not help.** A refresh-token grant during the incident returned HTTP 200 with a
  token that had no `realm_access` and no `resource_access`. Client scopes are evaluated again on every
  refresh.
- **Removing the mapping fixes it immediately** for new tokens. Tokens issued during the incident stay
  broken until they expire or are refreshed.

## What Canarealm should take from this

- Any change to the role scope mappings of a client scope that is a realm default, or a default scope of
  important clients, is a high-risk change. That is especially true for `roles`, `profile`, `email`,
  `basic`, `acr`, `web-origins` and `kc-admin-api`.
- The critical case is a scope that goes from "no role scope mappings" to "has role scope mappings".
  Canarealm cannot ask which users still hold the mapped roles: listing role members needs `view-users`,
  which the least-privilege reader must never have (`check-reader.sh` checks that `/roles/{name}/users`,
  `/users` and `/groups/{id}/members` answer 403). With `view-realm` it can read the mapped roles, their
  composites, and whether they are reachable from `default-roles-<realm>`. A mapped role that is not part
  of `default-roles-<realm>` restricts the scope to a subset of users, so treat that change as critical
  immediately. The token canary then confirms the impact.
- The same rule applies to `kc-admin-api`. A role scope mapping added there would silently lock
  Canarealm's own reader (and every custom admin client) out of the admin API with `401`.
- Canarealm's free rule `scope-mapping` reports exactly this change as DANGER and closes the problem when
  the role is no longer in the scope mapping, whichever way it was removed (see
  [changes-and-rules.md](changes-and-rules.md#scope-mapping)).
- The token canary only has to log in and check that `realm_access.roles` contains
  `canarealm-canary-role`. That catches this incident whatever its cause. Checking that `aud` still
  contains `shop-api` (the canary's resource server) is a cheap second signal. Canarealm's token canary (a
  Pro feature) does exactly this: with the lab expectations the incident breaks four of them
  (`realm_access`, the realm role, the `shop-api` client role and the audience), and the alert names the
  scope mapping change as the likely cause (see [canary.md](canary.md)).
- The incident also breaks every sign-in that needs a role from such a token. If administrators sign in
  to a tool through the broken realm, the tool refuses all of them exactly when they need it. Canarealm's
  web interface therefore keeps an administrator password next to Keycloak sign-in, and its refusal page
  says when the token carries no roles at all (see [web-ui.md](web-ui.md#keycloak-sign-in-pro)).
