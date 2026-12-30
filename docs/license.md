# License keys

The Pro features of the official Canarealm image (the token canary, Telegram, Slack, Microsoft Teams and
PagerDuty alerts, Keycloak sign-in, the nine Pro risk rules, Undo and watching all realms of a Keycloak server) need a Canarealm Pro
license key. This page explains how to
enter a key, what Canarealm checks, what happens before and after the end date, and what the optional
license refresh sends. A build from the community source has no Pro module and ignores all of this.

## What a key is

A license key is one line of text that starts with `CRL1.`, about 600 characters long. It is a signed
statement with these facts:

| Field | Meaning |
|---|---|
| License id | `lic_` and 26 letters and digits. It identifies the license, not the installation |
| Licensed to | The customer or company name |
| Plan | For example Pro or Business |
| Features | The Pro features the key unlocks, by their keys (`token-canary`, `chat-alerts`, `sso-and-roles`, `pro-rules`, `guided-undo`, `all-realms`). A Business key also names `audit-report`, a feature of a later release |
| Keycloak instances | How many Keycloak servers or clusters the license is for |
| Term | Monthly, yearly or a fixed term |
| Starts, valid until, grace until | The paid term and the end of the grace period |
| Signed at | When the license service signed this key |

The key is signed with Ed25519. Canarealm checks the signature offline, with the public keys that are
built into it. It never asks a server whether a key is valid. Every key has an end date: a monthly key
is valid for one month and a yearly key for one year, each followed by 14 days of grace.

A license counts Keycloak instances, not realms. With `all-realms`, one installation watches every realm of
its Keycloak server (see [realms.md](realms.md)); without it, and in the free edition, it watches one realm.
Pro and Business keys include `all-realms`. A key without it logs `Canarealm Pro features not in this
license: watching all realms (all-realms)` at startup; when more realms are configured, Canarealm then
watches the first realm only and says so. The feature comes with the next renewal of the key.

## Entering a key

Set the key as an environment variable, or put it into a file and point Canarealm at the file. Use one of
the two, not both.

| Property | Environment variable | Meaning |
|---|---|---|
| `canarealm.license.key` | `CANAREALM_LICENSE_KEY` | The key text |
| `canarealm.license.file` | `CANAREALM_LICENSE_FILE` | A file that holds the key, for example a mounted secret (at most 8 KiB) |

Spaces and line breaks in the key are ignored, so a key copied from an e-mail that wrapped it still works.

With Docker Compose, add the key to `canarealm.env`:

```
CANAREALM_LICENSE_KEY=CRL1.prod-2027a.eyJjdXN0b21lciI6...
```

and run `docker compose up -d --force-recreate canarealm`. With a file, mount it read-only and set
`CANAREALM_LICENSE_FILE=/run/secrets/license-key`. Canarealm looks at the file again about once a minute,
so a renewed key in the file is used within a minute and without a restart. A changed environment variable
needs a restart. For a monthly plan, a key file or the license refresh below saves you a restart every
month.

With the Helm chart, put the key into the Secret of the release under the name `license-key` (see
[kubernetes.md](kubernetes.md)).

## What Canarealm checks

At startup Canarealm checks the key offline:

1. The text has the `CRL1.` format and is not damaged.
2. It is signed with a key id this version of Canarealm trusts, and the signature matches. A key that was
   changed after signing, even by one character, is refused.
3. The signed content follows the rules: a valid license id, a customer name without control or invisible
   formatting characters, known time formats, an end date after the start, a grace period of at most 31
   days, and at most 400 days from the start, and from the signing time, to the end of the grace period.

A key that fails a check never stops Canarealm. It starts, the Pro features stay off, the monitoring runs as
usual, and the log and the settings page say why:

```
Canarealm Pro license key is not valid: it was changed after signing (the signature does not match)
Canarealm Pro features are off (license key not valid): token canary (token-canary), Telegram, Slack, Teams and PagerDuty alerts (chat-alerts), sign-in and roles (sso-and-roles), Pro risk rules (pro-rules), guided undo (guided-undo), watching all realms (all-realms)
```

A key signed with a key id that this version does not know says so: "it is signed with key prod-2031a,
which this version does not know; a newer Canarealm may accept it". Canarealm never prints the key itself.

A valid key logs one line at startup:

```
License keys trusted by this build: prod-2027a, prod-2027b
Canarealm Pro license lic_k7q3… for Example GmbH: Pro (monthly), 1 Keycloak instance, valid until 2027-01-24 10:15 UTC (grace until 2027-02-07), signed with key prod-2027a. Pro features on: token-canary, chat-alerts, sso-and-roles, pro-rules, guided-undo, all-realms
```

## Where you see the license

- The footer of every page says `Licensed to Example GmbH · Pro · valid until 2027-01-24 · for 1 Keycloak
  instance` while the license is active. On a phone the same line is in the menu.
- The License section of the settings page shows the status, who it is licensed to, the plan, the number
  of Keycloak instances, the valid-until and grace-until dates, the start of the term, when the key was
  signed, the first eight characters of the license id, the signing key id, where the key came from, the
  refresh setting with its last result, the time used for the license, when and why a withdrawn license was
  withdrawn, and each Pro feature with On or Off.
- A banner on every page appears before the end date, during grace, after the end and when a license
  was withdrawn.

Features in a key that this version does not know (for example a feature of a newer release) are kept and
listed on the settings page as "Not in this version of Canarealm". They never make a key invalid.

Canarealm does not count Keycloak instances. The number is shown so that you and your auditors can see it;
please keep to it.

## Before the end, grace and after the end

| Stage | When | Pro features | Banner |
|---|---|---|---|
| Active | until the warning starts | on | none |
| Ends soon | 7 days before the end of a monthly key, 14 days before the end of a yearly key (never more than half of the term) | on | An info note: "Your Canarealm Pro license key ends on 2027-01-24. If your subscription renews, the new key comes by e-mail; put it into canarealm.license.key or canarealm.license.file. Otherwise please renew." |
| Grace | from the end date for 14 days | on | A warning: "The paid period of your Canarealm Pro license ended on 2027-01-24. Pro features keep working until 2027-02-07. If your subscription renewed, the new key comes by e-mail; ...; otherwise please renew." |
| Ended | after the grace period | off | "Your Canarealm Pro license ended on 2027-01-24. Pro features are off since 2027-02-07; monitoring keeps running and no data was deleted. To use the free edition without this notice, remove the license key (canarealm.license.key or canarealm.license.file)." |
| Withdrawn | when a signed blocked statement covers the key | off | "This Canarealm Pro license was withdrawn on 2027-01-10 (refund). Pro features are off; monitoring keeps running and no data was deleted. To use the free edition without this notice, remove the license key ..." |

A subscription renews by itself at the end of each paid period, and the license service sends the new key
on that day. That is why the ends-soon note is only an info note for monthly and yearly keys, and why the
texts say what to do with the new key. With license refresh on, the texts say that Canarealm fetches the new
key by itself. The texts name the plan of the key, for example "Canarealm Business license".

The banner after the end and after a withdrawal is red for 30 days and then turns into a quiet info note. To
go back to the free edition without any note, remove the license key; nothing else changes.

Canarealm works out the stage when a Pro feature runs or a page is shown. It reuses the answer for at most
a minute, and works it out again at once when a boundary has passed since. So it switches Pro off at the end
of the grace period by itself, without a restart, and on again when a renewed key arrives. What happens to
each feature while it is off:

| Feature | While off |
|---|---|
| Token canary | No runs. The earlier runs stay in the database; the canary page explains why it is off |
| Telegram, Slack and Teams alerts | Not sent; such alerts are marked as failed with the reason, so no flood of old messages follows a renewal. E-mail alerts keep working |
| PagerDuty alerts | No new triggers (marked as failed with the reason). Resolves still go out, so the incidents of problems that close in the meantime do not stay open. After a restart without a license nothing is sent; when the license is back, the closed problems are resolved at the first run |
| Pro risk rules | They find nothing new. Their open problems stay open and unchanged; the problem page says that they are not checked. After a renewal they are checked again at the next change in the realm |
| Keycloak sign-in | The button is hidden, sign-in through Keycloak is refused, and Keycloak sessions end. The administrator password always works |
| Undo | No undo runs. The Undo history stays readable |

Snapshots, change items, the three free rules, problems, e-mail alerts and the web interface keep working
in every stage. Canarealm never deletes data because of the license.

To renew, put the new key into `CANAREALM_LICENSE_KEY` and restart, or replace the content of the key file.
With license refresh on, Canarealm fetches the renewed key by itself.

A feature that the startup key did not include stays off until Canarealm starts with a key that includes
it, also when a renewed key adds it. The banner and the canary page then say that a restart turns it on.

## The clock

The end date only means something if the time is right. Canarealm uses the latest trustworthy time it has
seen, from these sources:

- this computer's clock;
- the latest time Canarealm has seen before, stored in its database;
- the time the license key was signed;
- the issue time inside Keycloak's tokens: each new reader token (Canarealm reuses a token until it is
  nearly expired, so this is every few minutes), and the canary's token when the canary is on. Keycloak's
  time is taken with 5 minutes subtracted, so a Keycloak that runs a few minutes fast changes nothing.

The time used is the latest of these, and it never goes back. While Canarealm runs, the stored time also
moves forward at the real pace, measured with a clock that the system time does not affect. So setting the
computer's clock back, before or after the end date, does not extend a key: the time Canarealm uses keeps
running as if the clock had not been touched. Only the time while Canarealm is stopped is not counted, and a
difference of a second or two is ignored, so normal clock corrections change nothing.

A clock that is behind is never treated as tampering, and it never locks Pro early; the boundaries move by
no more than the difference. When this computer's clock is an hour or more behind, the banner says so, for
example: "This computer's clock is 3 days behind the latest time Canarealm has seen. The license uses the
later time." When Keycloak's clock and this computer's clock are far apart, the banner says they differ and
asks you to check both, because Canarealm cannot tell which one is wrong.

If the stored time is wrong (for example after the computer's clock was set years ahead by mistake and then
fixed), Canarealm keeps the wrong later time. A newly signed key fixes it: when a key signed after every key
Canarealm has seen before arrives, by e-mail or by license refresh, and the stored time is more than an hour
ahead of both this computer's clock and the key's signing time, Canarealm resets the stored time to the
later of the two and logs a warning.

## License refresh (optional, off by default)

Without refresh, Canarealm never connects to a license service. An installation that never connects keeps
Pro until the date in its key, and needs a new key by hand after a renewal.

With refresh on, Canarealm asks the license service once per interval for the newest key of its license,
or for the list of withdrawn licenses. A refunded or disputed license is withdrawn there, and Canarealm then
turns Pro off at its next refresh, so within the refresh interval. Only a statement signed with a trusted key
changes anything; errors, timeouts and unknown answers change nothing. A request that does not finish within
twice the timeout is given up and tried again later.

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `canarealm.license.refresh.enabled` | `CANAREALM_LICENSE_REFRESH_ENABLED` | `false` | Turns refresh on |
| `canarealm.license.refresh.url` | `CANAREALM_LICENSE_REFRESH_URL` | empty | Base URL of the license service. `https` only; `http` only for `localhost` |
| `canarealm.license.refresh.mode` | `CANAREALM_LICENSE_REFRESH_MODE` | `newest-key` | `newest-key` or `blocked-list` |
| `canarealm.license.refresh.interval` | `CANAREALM_LICENSE_REFRESH_INTERVAL` | `PT24H` | Time between requests, `PT1H` to `P7D`. A failed request is tried again after one hour |
| `canarealm.license.refresh.initial-delay` | `CANAREALM_LICENSE_REFRESH_INITIALDELAY` | `PT10M` | Time from startup to the first request, `PT10S` to `PT24H` |
| `canarealm.license.refresh.timeout` | `CANAREALM_LICENSE_REFRESH_TIMEOUT` | `PT10S` | Connect and answer timeout, `PT1S` to `PT60S` |

A wrong refresh setting leaves refresh off with one warning in the log; it never stops the start. Refresh
needs a valid key, and the periodic checks on (`canarealm.scheduler.enabled`).

Exactly what is sent:

- `newest-key` mode: one `GET <url>/license/refresh` per interval, with the header `Authorization: Bearer
  <license id>`, `Accept: text/plain` and `User-Agent: Canarealm`. No query, no body, no other header.
  The answer is either a newer key of the same license or a signed blocked statement.
- `blocked-list` mode: one `GET <url>/blocked-keys` per interval with no `Authorization` header, so the
  request carries nothing that identifies the installation. The answer is a signed list of hashed license
  ids; Canarealm looks for its own id locally and refuses a list older than the one it has.

Canarealm never sends Keycloak data, realm names, settings, counts, user names or its version. The
license service sees the time of the request and the IP address it comes from. Redirects are not
followed.

## Troubleshooting

| Log line or banner | Cause and fix |
|---|---|
| `it is not a Canarealm license key (it must start with CRL1.)` | The value is not a key, or something was cut off at the start. Copy the whole key again |
| `it was changed after signing (the signature does not match)` | A character of the key changed. Copy it again from the e-mail |
| `it is signed with key ..., which this version does not know` | The key is newer than this Canarealm. Update Canarealm |
| `set canarealm.license.key or canarealm.license.file, not both` | Remove one of the two settings |
| `canarealm.license.file ... cannot be read` | The file is missing or not readable by the Canarealm user |
| "This computer's clock is ... behind the latest time Canarealm has seen" | Fix the computer's clock (NTP). If it is right, the stored time came from a wrong clock; the next newly signed key resets it |
| "This computer's clock is ... behind the signing time of the license key" | Fix the computer's clock (NTP) |
| "This computer's clock and Keycloak's clock differ by about ..." | Check the clocks of this computer and of the Keycloak server (NTP); one of them is wrong |
| "Included in this license key; restart Canarealm to turn it on" | A key with more features arrived while Canarealm was running. Restart Canarealm |
| `License refresh stays off: ...` | A refresh setting is wrong; the line names it |
