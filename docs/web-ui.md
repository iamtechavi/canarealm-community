# Web interface

Canarealm has a small web interface on its own port (8190 by default). It shows what Canarealm saw in
the watched realm: the last check, the open problems, every change with a before-and-after view of the
two snapshots, the token canary and the effective settings. An administrator can accept a problem there.

The pages are rendered on the server. There is no single-page app and no JavaScript build. Everything
the pages load (Canarealm's own style sheet and two small scripts, htmx, the Geist fonts and the
PrimeIcons icon font) is inside the jar, so the interface also works without an internet connection.
htmx only refreshes the dashboard cards every 30 seconds; every other page is plain links and forms, and
works without JavaScript.

## Signing in

Every page needs a sign-in. Only these addresses are open without one:

| Address | Why |
|---|---|
| `/login` | the sign-in page |
| `/login/refused` | the page for a Keycloak account without the required role |
| `/oauth2/authorization/keycloak`, `/login/oauth2/code/keycloak` | Keycloak sign-in, when it is on |
| `/assets/**` | the style sheets, scripts, fonts, icons and third-party license files of the pages |
| `/error` | the error pages (never a stack trace) |
| `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` | container health checks |

Everything else, also `/actuator/info`, sends a browser to `/login` first. After signing in, the browser
returns to the page it asked for, so the "Open problem" button of a Telegram or Slack alert lands on that
problem.

There are two ways to sign in:

- **The administrator password.** Always available, also without a license.
- **Keycloak sign-in (OIDC).** A Canarealm Pro feature (`sso-and-roles`). It needs a Canarealm Pro
  license. The administrator password keeps working next to it.

The sign-in page shows **Sign in with Keycloak** first when it is on, then the password form, and a
switch for the theme. On a wide screen a dark panel about Canarealm sits on its left. A wrong password,
a lockout, an ended session or a sign-out shows as a message above the form.

### The administrator password

There is one administrator account. Its user name is `canarealm.ui.admin.username` (default `admin`).
The password is set with `canarealm.ui.admin.password` and must start with the name of its encoding:

| Value | Use |
|---|---|
| `{bcrypt}$2y$12$...` | Recommended. Only the bcrypt hash is in the configuration |
| `{noop}a-plain-password` | Labs and tests only. The password is in the configuration as plain text; Canarealm logs a warning at startup |

Make a bcrypt value with `htpasswd` (from the Apache tools; `$2y$`, `$2a$` and `$2b$` hashes all work). It
asks for the password twice, so the password is not on the command line:

```bash
htpasswd -nBC 12 admin | cut -d: -f2
# $2y$12$...
export CANAREALM_UI_ADMIN_PASSWORD='{bcrypt}$2y$12$...'
```

Without the Apache tools on the machine, the official `httpd` image has `htpasswd` too. This asks for the
password once, without showing it:

```bash
printf 'Password: '; read -rs password; echo
printf '%s' "$password" | docker run --rm -i httpd:2.4.72-alpine@sha256:5f1037c652aeef1cba075073b478cccb3427c3926acf939f838f3eba33425b34 htpasswd -niBC 12 admin | cut -d: -f2; unset password
```

Put the value in single quotes in a shell, because `$` would start a variable. In a Docker Compose file,
write every `$` as `$$`. In a YAML file, put it in double quotes (`password: "{bcrypt}$2y$12$..."`),
because a value that starts with `{` is read as a map.

Canarealm refuses to start when the value has no `{bcrypt}` or `{noop}` prefix, when a `{bcrypt}` value is
not a bcrypt hash, or when a `{noop}` password is shorter than 8 characters. The message names the
setting, never its value:

```
Invalid web interface configuration (canarealm.ui): canarealm.ui.admin.password must start with {bcrypt} (recommended) or {noop}; the value itself is not shown
```

**Without a password**, Canarealm makes a random 24-character password at every start and writes it once
to the log, like Spring Boot does for its default user:

```
(WARN) (2026-12-22 06:30:02.118) (main) (WebSecurityConfiguration:...)

Using generated administrator password: 7dQm...

Canarealm made this password for the user 'admin' because canarealm.ui.admin.password is not set. It is shown only now, is not stored, and changes at every start. Set CANAREALM_UI_ADMIN_PASSWORD to a {bcrypt} value to choose your own.
```

Only its bcrypt hash is kept in memory, and it is never stored on disk by Canarealm. When the log also
goes to a file (`LOGGING_FILE_NAME`), the line is in that file too. The sign-in page says that the
password was written to the log. Set your own password for any real installation.

### Too many wrong passwords

Wrong passwords slow an attacker down:

- 5 wrong passwords for one user name from one address lock the password sign-in for that user name and
  address for 1 minute. Each further lockout doubles the time, up to 15 minutes. After 30 quiet minutes
  the count starts again.
- 20 wrong passwords from one address, for any user names, lock that address in the same way.
- A correct password while locked is refused too. The page says "Too many failed sign-ins. Wait 1 minute,
  then try again." It never says whether a user name exists.
- Sign-ins sent at the same time count too. Each one takes its place before the password is checked, so
  50 parallel guesses from one address still get only 5 password checks; the others are turned away.
- Wrong passwords for one user name from many addresses slow that user name down, but never lock it.
  20 checks can run quickly; after that the password of that user name is checked at most once every
  12 seconds (`lockout` divided by `max-failures`), and a sign-in waits for its turn for up to
  24 seconds. Canarealm writes a WARN line when this starts. A correct password still gets in, only later.
- Canarealm checks at most 4 passwords at the same time. A sign-in that cannot start within 10 seconds,
  or that would wait longer than its turn allows, gets "Canarealm is checking too many sign-ins right now.
  Wait a moment, then try again."
- Lockouts are logged at WARN with the address, never with the user name that was typed. The counters
  keep user names in lower case; a user name or address longer than 64 characters is kept only as a
  short hash, and entries that have been quiet for 30 minutes are dropped, so the memory used stays small.

The lock is per address on purpose: a lock per user name alone would let anyone lock the administrator
out from anywhere. Lockouts are kept in memory, so a restart clears them. This only works when
Canarealm sees the real address of each browser. Behind a reverse proxy it sees the proxy's address
unless it reads the forwarded headers, and then everyone shares one lock (see
[Behind a reverse proxy](#behind-a-reverse-proxy)).

### Keycloak sign-in (Pro)

With a Canarealm Pro license, administrators can sign in with their Keycloak account through OpenID
Connect (authorization code flow with PKCE). Only accounts with a required role get in. Keycloak sign-in is
part of the official image only; a build from the community source offers the administrator password.

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.ui.oidc.enabled` | `CANAREALM_UI_OIDC_ENABLED` | `false` | Turns Keycloak sign-in on |
| `canarealm.ui.oidc.issuer-uri` | `CANAREALM_UI_OIDC_ISSUERURI` | empty | The issuer of the realm the administrators sign in with, for example `https://sso.example.com/realms/staff`. It can be another realm than the watched one |
| `canarealm.ui.oidc.client-id` | `CANAREALM_UI_OIDC_CLIENTID` | `canarealm-ui` | The client in that realm |
| `canarealm.ui.oidc.client-secret` | `CANAREALM_UI_OIDC_CLIENTSECRET` | empty | Its client secret |
| `canarealm.ui.oidc.required-role` | `CANAREALM_UI_OIDC_REQUIREDROLE` | `canarealm-admin` | The role an account needs |
| `canarealm.ui.oidc.required-role-client` | `CANAREALM_UI_OIDC_REQUIREDROLECLIENT` | empty | Empty: the role is a realm role. A client id: the role is a role of that client |

Set up the client in Keycloak:

1. In the realm the administrators sign in with, create an OpenID Connect client `canarealm-ui`:
   *Client authentication* on (a confidential client), *Standard flow* on, *Direct access grants* off.
2. *Valid redirect URIs*: `https://canarealm.example.com/login/oauth2/code/*`, with the address users
   reach Canarealm at. Under *Advanced*, set *Proof Key for Code Exchange Code Challenge Method* to `S256`.
3. Copy the client secret from *Credentials* into `canarealm.ui.oidc.client-secret`.
4. Create the realm role `canarealm-admin` and give it to the people who may use Canarealm (directly or
   through a group).

Then turn it on in Canarealm, next to the license settings:

```bash
export CANAREALM_UI_OIDC_ENABLED=true
export CANAREALM_UI_OIDC_ISSUERURI=https://sso.example.com/realms/staff
export CANAREALM_UI_OIDC_CLIENTSECRET=...
export CANAREALM_PUBLIC_URL=https://canarealm.example.com
```

`canarealm.public-url` makes the redirect address `https://canarealm.example.com/login/oauth2/code/keycloak`;
without it Canarealm uses the address of the request, which is wrong behind a reverse proxy that does not
forward it. To require a client role instead, for example the role `admin` of a client `canarealm`, set
`CANAREALM_UI_OIDC_REQUIREDROLE=admin` and `CANAREALM_UI_OIDC_REQUIREDROLECLIENT=canarealm`.

Startup does not contact Keycloak. Canarealm builds Keycloak's endpoint addresses from the issuer
(`<issuer>/protocol/openid-connect/auth`, `/token`, `/certs`, `/userinfo`) and talks to Keycloak only when
somebody signs in. The issuer must be the same address for the browser and for Canarealm, because
Keycloak writes it into every token. When Keycloak sign-in is on, startup logs:

```
Sign-in through Keycloak is on: issuer https://sso.example.com/realms/staff, client 'canarealm-ui', required role canarealm-admin (realm role); the administrator password keeps working
```

Without a license the setting has no effect, and startup says so:

```
canarealm.ui.oidc.enabled is true, but sign-in and roles (sso-and-roles) needs a Canarealm Pro license; sign-in through Keycloak stays off and only the administrator password works
```

**Where the role is read.** Keycloak's built-in `roles` client scope puts realm roles into
`realm_access.roles` and client roles into `resource_access.<client>.roles` of the access token, not of
the ID token. Canarealm checks the ID token, the user info and the access token (after verifying its
signature), in this order. Role names may contain `:`, which is why the client of a client role is a
setting of its own.

**An account without the role** is refused with a page that says who signed in and which role is
missing ("You do not have access to Canarealm"). The log says `Sign-in through Keycloak as 'ops-viewer'
was refused: the account does not have the role canarealm-admin (realm role)`.

**Why the administrator password stays.** The incident Canarealm watches for (a role scope mapping on the
`roles` client scope, see [incident.md](incident.md)) removes `realm_access` from every token of the
realm. If the administrators sign in through that realm, Keycloak sign-in then refuses all of them. The
refusal page says so ("The token Keycloak sent for this sign-in carries no roles at all") and points to
the administrator password, which works without Keycloak. Keep it set, and keep it somewhere safe.

**Signing out** ends the Canarealm session only. The Keycloak session stays, so "Sign in with Keycloak"
signs in again without a password until it ends in Keycloak.

### Sessions and cookies

- The session cookie is `CANAREALM_SESSION`, `HttpOnly` and `SameSite=Lax`. It is `Secure` when the
  request came over HTTPS.
- A session ends after 30 minutes without a request (`server.servlet.session.timeout`) and at the latest
  12 hours after it started (`canarealm.ui.session.max-lifetime`), even while a dashboard keeps
  refreshing.
  After that every page asks for a sign-in again ("Your session ended. Sign in again.").
- Sessions are kept in memory. A restart signs everybody out.
- Signing out is a form with a CSRF token. It deletes the cookie.

### Behind a reverse proxy

Run Canarealm behind a reverse proxy that terminates TLS for any real use. Let Canarealm read the
proxy's forwarded headers, so that it builds `https` addresses, marks the cookie `Secure` and sees the
browser's address for the lockout:

```bash
export SERVER_FORWARDHEADERSSTRATEGY=native
```

The proxy must send `X-Forwarded-For` and `X-Forwarded-Proto`. Set `canarealm.public-url` to the address
users type, for the buttons in chat alerts and for the Keycloak redirect (see
[alerts.md](alerts.md#buttons-and-the-public-url)).

Two things decide whether the lockout works behind a proxy:

- **Trust only your proxy.** By default the embedded Tomcat trusts forwarded headers from every private
  and loopback address (10.x, 172.16-31.x, 192.168.x, 127.x and their IPv6 forms). Then anyone on the
  company network who can reach port 8190 directly can send their own `X-Forwarded-For`, choose a new
  address for every guess and never be locked. Name the exact address of your proxy instead, as a
  regular expression, and let only the proxy reach Canarealm:

  ```bash
  export SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES='10\.0\.4\.17'
  export SERVER_ADDRESS=10.0.4.20
  ```

  `SERVER_ADDRESS` makes Canarealm listen on one interface only; a firewall rule that allows port 8190
  only from the proxy does the same. In a container, leave `SERVER_ADDRESS` unset and limit the
  published port instead (`CANAREALM_BIND` in the Compose files).
- **Without forwarded headers, everyone shares one address.** If the proxy does not send
  `X-Forwarded-For`, or `SERVER_FORWARDHEADERSSTRATEGY` is not set, Canarealm sees every browser as the
  proxy. Five wrong passwords for `admin` from anyone then lock the administrator password for everyone
  behind that proxy, which is exactly what you do not want during an incident.

The slowdown per user name above does not depend on addresses, so it still limits guessing if the
addresses cannot be trusted.

## The pages

Every page has the same frame:

- a dark navigation on the left with the pages in three groups (Overview, Monitoring and
  Administration) and the number of open problems next to **Problems**;
- a top bar with the menu button, the watched realm, who is signed in, a switch between the light and
  the dark theme, and the **Sign out** icon button;
- a page title with its group above it (on a change or a problem page, the path back to the list) and
  one line about the page below it.

On a screen at least 992 pixels wide, the menu button hides and shows the navigation. On a narrower
screen, such as a phone, the navigation is hidden and the menu button opens it over the page, with the
realm and the signed-in user at its bottom; Escape, a click next to it or the menu button closes it again.

The theme follows the system setting until you choose one with the switch. The browser keeps that
choice, and whether the navigation is hidden, in its local storage (`canarealm.theme` and
`canarealm.sidebar`); Canarealm keeps nothing else there. Without JavaScript the navigation is always
shown, the theme follows the system setting, and everything else works the same.

### Several realms (Pro)

When Canarealm watches more than one realm (see [realms.md](realms.md)), the frame changes a little:

- The watched realm in the top bar becomes a realm switcher. It names the realm you are in and opens a list
  of **All realms** and every watched realm, each with its open problems or its state (`Cannot read`,
  `Not found`, `Check failed`, `Waiting`); screen readers hear the counts too. It is a plain disclosure with
  links: Enter or Space opens it, Tab moves through it, Escape or a click outside closes it. Without
  JavaScript it still opens and closes; only Escape and closing on an outside click need JavaScript. A link
  opens the same kind of page in the other realm, and on Problems it keeps the state filter.
- The navigation gets an **All realms** item with the open problems of all watched realms, and the
  Monitoring group is named after the realm you are in. **Dashboard** moves into that group, because it
  shows one realm. **Problems** counts that realm's problems.
- The realm is in the URL of every list page: `/?realm=partners`, `/changes?realm=partners`,
  `/problems?realm=partners&state=open`, `/canary?realm=partners` and `/undo?realm=partners`. A list page
  without `realm` answers with a redirect (302) to the first realm and keeps its other parameters, so old
  links and bookmarks still work. A realm Canarealm does not know answers 404 and names the watched realms.
- A problem, a change and an undo keep their global id (`/problems/7`, `/changes/41`, `/undo/3`) and take
  their realm from the stored item. Links from alerts therefore open the right realm, also for a realm that
  is not watched any more; such a page says so in a grey line at the top.
- **All realms** (`/realms`) lists every watched realm with its state, open problems, last check, last
  change and token canary. The order is "Most urgent first" (DANGER, then realms Canarealm cannot check,
  then WARNING) or "By name", both plain links. A line below the table names the realms that are not watched
  and why. The page does not update by itself; it shows when it was made, and a reload brings the latest
  state. With one realm, `/realms` redirects to the dashboard.
- The dashboard of a realm names the realm in its banner ("Action needed: 2 DANGER problems are open in realm
  partners.") and adds a line when another realm needs a look, with a link to each of them. The line is red
  when one of them has a DANGER problem. The dashboard of a realm that is not watched any more shows its
  stored history, says that it is not checked now and does not update by itself.

With one realm, none of this appears: the pages, the links and the titles stay as described below. In the
community build, and without a Pro license, Canarealm watches one realm; when more are configured, the
dashboard and the settings page say so plainly.

A state is always written as a word (`DANGER`, `WARNING`, `OPEN`, `FIXED`, `Passed`, `Not delivered`),
and its colour only repeats it. With reduced motion turned on in the system, nothing on the pages moves.
A printed page is light and has no navigation. A yellow line above the page title warns when the `local`
lab profile is active. Times are always UTC, in the same format as the alerts
(`2026-12-21 06:32:50 UTC`).

### Dashboard `/`

The top answers "is anything wrong?":

- a banner: "Action needed: 2 DANGER problems are open.", "Canarealm cannot check the realm right now.",
  "1 WARNING problem is open.", "Waiting for the first check.", "All clear. The first snapshot is saved."
  or "All clear: no open problems.";
- five cards: **Last check** (outcome, snapshot and hash, when the next check is due), **Open problems**
  (DANGER and WARNING counts), **Changes today** (since 00:00 UTC), **Token canary** (passed, failed or
  error, or "Pro feature", or "Not in this build" in a build without the Pro module) and **Alert
  channels** (which are on, and how many alerts were sent, are waiting or were not delivered in the last
  24 hours; the chat channels that are off share one line, for example "Telegram, Slack, Microsoft Teams,
  PagerDuty: Pro feature"). The icon and the line at the bottom of a card
  show its state in colour: red for DANGER or a failure, amber for WARNING, green when all is well, blue
  for information such as today's changes, and grey when something is off, has not run yet or needs a
  license.

Below are the 10 most urgent open problems (DANGER first), the 5 latest changes and a short glossary
(**How Canarealm works**, folded).

The banner and the cards refresh every 30 seconds. When nothing changed, only the line "Updated 06:33:10
UTC" is replaced, so the cards stay as they are and screen readers are not interrupted; if that time
stops moving, the page has lost its connection. When something changed, the banner and the cards are
replaced, the browser tab title follows ("(2 DANGER) Dashboard"), and so does the open-problem count next
to **Problems** in the navigation. A screen reader hears the new banner line only when it differs from
the last one. The next check is shown as a time ("Next check due at about 06:38 UTC"), so it stays right
between refreshes. The link "Stop automatic updates" (`/?auto=off`) shows the page without refreshing.

### Changes `/changes`

All changes, newest first, 25 per page: when the change was found, its first sentence ("... and 2 more
changes"), who made it and which problems it opened or fixed. A change that could not be analysed yet
says so. The first snapshot is the baseline and has no change.

### A change `/changes/{id}`

- Every change item as a sentence, with the **Who** line and the **Admin event** line from the realm's
  admin events, as in the alerts, and the problems the item opened.
- The problems this change opened or fixed, and the token canary runs that name it as the likely cause.
- **Before and after**: the two snapshots side by side. Only the parts that changed are shown, with 3
  unchanged lines around each. Each part starts with its place in the snapshot, for example
  `clientScopes › roles › scopeMappings › realm`, so the incident shows as `"realm": []` on the left and
  `"realm": [ "SALES_MANAGER" ]` on the right. Removed lines are red and marked `−`, added lines are
  green and marked `+`, and screen readers hear "Removed:" and "Added:".
- **Unified** shows the same in one column (narrow screens get it automatically; on a phone long lines
  scroll sideways, so the indentation stays), and **Download as a diff file**
  (`/changes/{id}/diff.txt`) gives the whole diff in the usual unified format.

The snapshots are pretty-printed with one array element per line. A long diff shows its first 400 changed
lines and says how many there are. Secrets are masked in every snapshot (`**********`), so the comparison
cannot show them. When the snapshot format changed between the two snapshots, no line comparison is
shown.

### Problems `/problems`

The filter shows **Open**, **Fixed or replaced**, **Accepted** or **All**, with their counts. Open
problems are sorted DANGER first, then newest. Each row links to the problem and to the change or token
canary run that opened it.

### A problem `/problems/{id}`

This is the page the "Open problem" button of a chat alert opens. Top to bottom:

- severity and state (`DANGER` `OPEN`, `FIXED`, `REPLACED`, `ACCEPTED`) and the title;
- how it closed, if it did: fixed by change 2 or by canary run 8, replaced by a newer problem, or
  accepted (by whom, with the reason);
- for an open problem of a Pro rule that does not run (no license), a note that Canarealm no longer checks
  whether it is fixed, so it can be accepted after a look at the realm;
- **Details**: when and by what it opened, and the rule; while the problem is open, **Is this change
  intended?** with the **Accept…** button sits next to it;
- **What changed** (the change items with Who and Admin event) or, for a token canary problem, **What
  failed** and **Likely cause**;
- **Why it matters** and **How to fix**, the same texts as in the alert;
- the changes linked to the problem, and for a token canary problem its canary runs;
- **History**: opened, replaced, fixed or accepted, and earlier problems of the same subject;
- **Alerts**: each notification per channel (e-mail, Telegram, Slack, Microsoft Teams, PagerDuty): sent,
  waiting (with the next attempt) or not delivered, the last error, and the e-mail text. A closing row of a
  problem that was not fixed (a PagerDuty resolve for a replaced or accepted problem) reads "Closed"
  instead of "Fixed".

### Accepting a problem

Accept a problem when its change is intended. **Accept…** opens a dialog (without JavaScript, a page at
`/problems/{id}/accept`) that asks for a reason of 3 to 500 characters, for example "Intended, shop-web no
longer needs the email scope (ticket OPS-123)". A DANGER problem gets an extra warning.

After **Accept problem 3** the problem is closed as `accepted` right away. No "fixed" alert is sent for it,
now or later. An alert that was still waiting to be sent when it opened is still sent. The page then shows
who accepted it (for example `admin (administrator password)` or `ops-admin (Keycloak sign-in)`), when and
why. The log names the user and the problem, not the reason:

```
Problem 3 was accepted in the web interface by admin (administrator password)
```

The current setting becomes the accepted state: a later change of the same setting opens a new problem.
A token canary problem is checked again at the next canary run, and a new problem opens if the token still
breaks an expectation; if the new token content is intended, change `canarealm.canary.expect` instead.
Accepting with `canarealm.problems.accepted` (see [configuration.md](configuration.md#accepting-a-problem))
keeps working and shows as "accepted through the setting".

### Token canary `/canary` (Pro)

The result of the last run and when it ran, what the canary expects (the configured expectations, never
token values), the schedule, the last token lifetime and the last 50 runs with their failed expectations
or errors and the problems they opened. Without a license the page explains the Pro feature instead, and
in a build from the community source it says that the canary is not part of the build.

### Undo (Pro)

With a Canarealm Pro license that includes Undo, the page of a change has a card **Undo this change**, and
the decision card of an open problem has **Undo…** next to **Accept…** (for a token canary problem it undoes
the likely cause). The menu has **Undo history** under Administration.

- `/changes/{id}/undo` is the preview: the steps in plain sentences with what each undoes and the problems
  it fixes, what Keycloak has now (as the change left it, already as before, or a conflict), what cannot be
  undone here and how to do it by hand, the writer account and the rights it needs. A conflict shows a red
  banner and no confirmation. Without a writer account the page explains what to set up, and with a
  plain-http Keycloak URL to another host it says why Undo is off.
- **Undo change N…** opens a confirmation dialog; without JavaScript it is the page
  `/changes/{id}/undo/confirm`. Deleting an object the change created, changing a client between public and
  confidential, and an undo that makes the realm less safe again (shown as a red banner on the preview) need
  a name typed exactly; Enter in the field confirms. A wrong name shows the page again with the reason (HTTP
  400), and nothing is written.
- The confirmation is a `POST` with the CSRF token and a single-use token (10 minutes, bound to the change,
  its options and the plan). It goes to `/undo/{id}`, the result: each step's outcome, the check that
  followed with its snapshot hash, the problems of the change and the canary run that followed. A step whose
  answer did not come back is shown as unknown, never as "nothing changed", and written steps whose check
  did not run are "Written, not checked yet". Sending the same form again shows the running undo or its
  result. A refusal at the last moment (a conflict, an expired form, another undo still running) goes back
  with its reason as a warning, and nothing is written.
- `/undo` lists every undo, 25 per page. The change and problem pages show the undos that belong to them.

Without the license, and in a build from the community source, there is no card, no button, no menu entry,
and every undo URL answers 404. How Undo works and how to set up the writer is in [undo.md](undo.md).

### Settings `/settings`

The effective configuration, read-only: Keycloak, checks, storage, alerts, metrics, token canary, risk
rules, accepted problems, sign-in, Undo (only with a Canarealm Pro license that includes it), license and version.
When more than one realm is configured, or the database still holds another realm, a **Realms** section
follows the Keycloak section: the realm settings, a table of every realm (watched or not and why, reader
access, last check), the roles to add for a realm the reader cannot read, and links to the kept history of
realms that are not watched now.
The Undo section shows whether Undo is on (or why it is off), the writer client, its realm, its secret as
"Set (hidden)" and where Undo writes ("Nothing: Undo is off" without a writer), with a link to the
**Undo history**. The risk rules section lists the three free rules; with a
Canarealm Pro license also the nine Pro rules and their lifetime limits with property names, without one a
"Pro feature" row that names what they check ("Not in this build" in a build from the community source,
where the license section says so too). Secrets are never shown: a secret is "Set (hidden)" or "Not set"
(the canary secret, which only the Pro token canary needs, "Not set (only needed for the Pro token
canary)"), an e-mail address keeps its first letter and its domain (`s•••@example.com`), a chat id its last three
characters, a webhook its host (also the Teams workflow URL), a PagerDuty routing key "Set (hidden)", and a
database its host, port and name only. The metrics section shows whether the Prometheus endpoint is on,
its address and the token as "Set (hidden)". Each row names its property and environment variable.

With a Pro license key, the license section shows the status (for example "Active until 2027-01-24 (Pro,
monthly)" or "Ends on 2027-01-24; a renewal brings a new key"), who the license is for, the plan, the number of Keycloak
instances, the valid-until and grace-until dates, the start of the term, when the key was signed, the first
eight characters of the license id, the signing key, where the key came from, the refresh setting with its
last result, the time used for the license and, for a withdrawn license, when and why (see [license.md](license.md#where-you-see-the-license)). While the license is active, the footer of
every page says who it is licensed to, for example `Licensed to Example GmbH · Pro · valid until 2027-01-24 ·
for 1 Keycloak instance`. Before the end date, during grace, after the end and after a withdrawal a banner
on every page says what is going on. The version section names Keycloak's clock when it is more than a
minute ahead of or behind this computer.

### Third-party licenses `/licenses`

The third-party files of the pages with their licenses: htmx 2.0.11 (Zero-Clause BSD), the Geist and
Geist Mono 1.10.0 fonts (SIL Open Font License 1.1) and PrimeIcons 7.0.0 (MIT).

## What the pages never show

- No secret: the snapshots and alert texts are already masked, and the settings page masks the rest.
- No admin user id and no IP address from the admin events, the same promise as the alerts. The Who line
  names only the kind of caller and its client.
- No token, `jti` or claim value; Canarealm does not store them.

Every value from Keycloak or from a setting is escaped, so a mapper named `<script>` shows as text.

## Security headers

Every answer carries a strict Content Security Policy that only allows Canarealm's own files:

```
default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; font-src 'self'; connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'
```

The pages have no inline scripts and no inline styles; htmx is set up not to add any
(`includeIndicatorStyles` off, no `eval`, no history copies in local storage, requests only to Canarealm
itself). The theme is set by a small script file of Canarealm's own in the head of each page, before the
page is drawn, so a dark page never flashes white. `img-src` also allows `data:` images; the current
pages use none. The other headers are `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`,
`Referrer-Policy: same-origin`, `Cross-Origin-Opener-Policy: same-origin`, a `Permissions-Policy` that
turns off camera, microphone, geolocation, payment and USB, and
`Cache-Control: no-cache, no-store, max-age=0, must-revalidate` on the pages and on Canarealm's own CSS and
JavaScript, so the back button shows nothing after signing out. Only the third-party files under
`/assets/vendor/<name>-<version>/` may be cached by the browser for a year
(`Cache-Control: max-age=31536000, public, immutable`): their folder name changes with every new version.

Every form (sign-in, sign-out, accept, and the confirmation of an undo) carries a CSRF token, and htmx sends it as a header. A form that
was open too long answers "This form has expired. Go back, reload the page and try again." If the session
behind the form has already ended (for example after 30 minutes without a request), the form leads to the
sign-in page instead: "Your session ended. Sign in again.", or "You are signed out." for **Sign out**. When
a session ends while the dashboard refreshes, the refresh answers `401` with an `HX-Redirect` header and the
browser goes to the sign-in page.

## Settings

The defaults are in `ui.yml`. The same table, with the startup checks, is in
[configuration.md](configuration.md#web-interface).

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.ui.admin.username` | `CANAREALM_UI_ADMIN_USERNAME` | `admin` | User name of the administrator account; 1 to 64 letters, digits or `. _ @ -` |
| `canarealm.ui.admin.password` | `CANAREALM_UI_ADMIN_PASSWORD` | empty | `{bcrypt}<hash>` or, for a lab, `{noop}<password>` with at least 8 characters. Empty: a random password is made at every start and logged once |
| `canarealm.ui.login.max-failures` | `CANAREALM_UI_LOGIN_MAXFAILURES` | `5` | Wrong passwords for one user name from one address before a lockout (four times as many for one address) |
| `canarealm.ui.login.lockout` | `CANAREALM_UI_LOGIN_LOCKOUT` | `PT1M` | First lockout; it doubles with every further lockout |
| `canarealm.ui.login.max-lockout` | `CANAREALM_UI_LOGIN_MAXLOCKOUT` | `PT15M` | Longest lockout |
| `canarealm.ui.session.max-lifetime` | `CANAREALM_UI_SESSION_MAXLIFETIME` | `PT12H` | Longest session, however active |
| `canarealm.ui.oidc.*` | `CANAREALM_UI_OIDC_*` | off | Keycloak sign-in, see [Keycloak sign-in (Pro)](#keycloak-sign-in-pro) |
| `server.servlet.session.timeout` | `SERVER_SERVLET_SESSION_TIMEOUT` | `30m` | A session ends after this long without a request |
| `server.forward-headers-strategy` | `SERVER_FORWARDHEADERSSTRATEGY` | none | `native` behind a reverse proxy |
| `server.tomcat.remoteip.internal-proxies` | `SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES` | all private and loopback addresses | A regular expression for the address of your proxy, see [Behind a reverse proxy](#behind-a-reverse-proxy) |
| `server.address` | `SERVER_ADDRESS` | all interfaces | The one address Canarealm listens on |

## Trying it with the lab

The lab file of the `local` profile (`docker/keycloak/canarealm/application-local.yml`) sets a lab
administrator password (`{noop}canarealm-admin-lab-password`, lab only)
and Keycloak sign-in through the lab's second realm `staff`, whose users `ops-admin` (has the role
`canarealm-admin`) and `ops-viewer` (has not) are described in
[docker/keycloak/README.md](../docker/keycloak/README.md#realm-staff-signing-in-to-canarealm). Start the
lab and Canarealm as in the [README](../README.md#7-the-web-interface), open http://localhost:8190 and sign
in as `admin`.

## Not there yet

- Undoing renames, re-creating deleted objects and restoring a whole earlier snapshot; the Undo preview
  lists these with how to do them by hand (see [undo.md](undo.md#what-undo-does-not-put-back)).
- Read-only users and separate roles for viewing, accepting and undoing. There is one administrator
  account, and with Keycloak sign-in one role for everything.
- Signing out of Keycloak together with Canarealm: signing out ends the Canarealm session only.
- Changing settings in the interface: the settings page is read-only.

## Known limits

- The role of a Keycloak user is checked once, at sign-in. If the role is taken away or the account is
  disabled in Keycloak, a Canarealm session that is already open keeps working until it ends: after
  30 minutes without a request, or 12 hours after sign-in. The dashboard refreshes every 30 seconds, so an
  open dashboard keeps the session alive for the whole 12 hours. Lower
  `canarealm.ui.session.max-lifetime` if that is too long for you.
- Sessions and lockouts are in memory, so several Canarealm instances behind one address would need
  sticky sessions.
- The interface is in English only, and all times are UTC.
- Relative times on the dashboard ("2 minutes ago") are updated only when the data changes; the
  "Updated" time and the time of the next check are always right.
