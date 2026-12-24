# Alerts

Canarealm sends one alert for every problem a risk rule or the token canary opens, and one "fixed" message
when that problem is resolved. There are three channels:

- **E-mail**, part of the open-source core.
- **Telegram** and **Slack**, Canarealm Pro features. They need a Canarealm Pro license; without one they
  stay off, even when they are configured, and the startup log says so (see
  [Telegram and Slack](#telegram-and-slack)).

Every channel that is on gets every alert. What the rules check and how problems open and close is in
[changes-and-rules.md](changes-and-rules.md), the token canary is in [canary.md](canary.md).
Every setting with its environment variable is also listed in [configuration.md](configuration.md#alerts).

## When an e-mail is sent

| Event | E-mail |
|---|---|
| A problem opens (DANGER or WARNING) | one alert, subject `[Canarealm] DANGER realm shop: ...` or `[Canarealm] WARNING realm shop: ...` |
| A problem is resolved as `fixed` | one "fixed" e-mail, subject `[Canarealm] FIXED realm shop: ...` |
| A problem is replaced by a newer one (the same subject changed again) | no "fixed" e-mail; the new problem's alert says which problem it replaces |
| A problem is accepted (in the web interface or with `canarealm.problems.accepted`) | none, now or later (an alert of its opening that is still in the outbox is still sent) |
| The token canary fails, or cannot run several times in a row | one alert (see [canary.md](canary.md#problems-and-alerts)) |
| The token canary passes again | one "fixed" e-mail |
| An open problem follows a rename | none |
| A check finds nothing new, or a change that no rule cares about | none |

Mail alerts are off by default. With mail off, problems are still stored and nothing is queued. Problems
that opened while mail was off never get an alert later; if such a problem is fixed after mail was turned
on, only its "fixed" e-mail is sent.

## Configuration

Mail alerts need four things: `canarealm.alerts.mail.enabled=true`, a sender address, at least one
recipient, and an SMTP server through Spring Boot's standard `spring.mail.*` settings. With environment
variables:

```bash
export CANAREALM_ALERTS_MAIL_ENABLED=true
export CANAREALM_ALERTS_MAIL_FROM=canarealm@example.com
export CANAREALM_ALERTS_MAIL_TO=secops@example.com,oncall@example.com
export SPRING_MAIL_HOST=smtp.example.com
export SPRING_MAIL_PORT=587
export SPRING_MAIL_USERNAME=canarealm
export SPRING_MAIL_PASSWORD=...
export SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE=true
```

The same in a mounted YAML file (`SPRING_CONFIG_ADDITIONAL_LOCATION=file:/config/`):

```yaml
canarealm:
  alerts:
    mail:
      enabled: true
      from: canarealm@example.com
      to:
        - secops@example.com
        - oncall@example.com

spring:
  mail:
    host: smtp.example.com
    port: 587
    username: canarealm
    password: ${SMTP_PASSWORD}
    properties:
      "[mail.smtp.starttls.enable]": true
```

### Alert settings

| Property | Default | Meaning |
|---|---|---|
| `canarealm.alerts.mail.enabled` | `false` | `true` queues an e-mail per opened and per fixed problem |
| `canarealm.alerts.mail.from` | none, required when enabled | Sender address |
| `canarealm.alerts.mail.to` | none, required when enabled | Recipients: a YAML list, or comma-separated in `CANAREALM_ALERTS_MAIL_TO` |
| `canarealm.alerts.mail.subject-prefix` | `[Canarealm]` | Put in front of every subject; empty for none |
| `canarealm.alerts.sender.interval` | `PT30S` | How often the outbox is sent. At least 1 second |
| `canarealm.alerts.sender.initial-delay` | `PT15S` | Time from startup to the first outbox run |
| `canarealm.alerts.sender.batch-size` | `20` | Most e-mails per run |
| `canarealm.alerts.sender.max-attempts` | `10` | Attempts before an e-mail is marked `failed` |
| `canarealm.alerts.sender.first-retry` | `PT30S` | Wait after the first failed attempt; it doubles after each further one |
| `canarealm.alerts.sender.max-retry` | `PT30M` | Longest wait between two attempts |

### SMTP settings

These are Spring Boot's own `spring.mail.*` properties; the environment variables are `SPRING_MAIL_*`.

| Property | Meaning |
|---|---|
| `spring.mail.host` | SMTP server. Required when mail alerts are enabled |
| `spring.mail.port` | SMTP port. Without it the SMTP default 25 is used |
| `spring.mail.username`, `spring.mail.password` | SMTP login, if the server needs one. The password is removed from every stored or logged error |
| `spring.mail.properties.mail.smtp.starttls.enable` | `true` for STARTTLS, usually on port 587 |
| `spring.mail.ssl.enabled` | `true` for implicit TLS, usually on port 465 |

`alerts.yml`, inside the jar, also sets:

- UTF-8 for every message (`spring.mail.default-encoding`).
- SMTP timeouts, because Jakarta Mail has none by default: 5 seconds to connect and 10 seconds to read and
  to write (`mail.smtp.connectiontimeout`, `mail.smtp.timeout`, `mail.smtp.writetimeout`, in
  milliseconds, under `spring.mail.properties`).
- `mail.smtp.sendpartial: true`: when the mail server rejects one recipient, the e-mail still goes to the
  others (see [Delivery and retries](#delivery-and-retries)).
- `management.health.mail.enabled: false`: an SMTP outage does not make Canarealm unhealthy, because the
  outbox keeps the e-mails and retries them.

### Checks at startup

- The sender address and every recipient are checked when the application starts. An invalid address stops
  it with a report that names the property, for example `canarealm.alerts.mail.to contains an invalid
  e-mail address`. Missing `from` or `to` stops it too.
- Mail alerts without `spring.mail.host` stop the application with:

```
Description:
Invalid alert configuration (canarealm.alerts): canarealm.alerts.mail.enabled is true, but no mail server is configured (spring.mail.host is not set)
```

- Startup never connects to the mail server. A wrong host or password shows up as failed attempts in the
  log, not as a failed start.
- When mail alerts are on and the scheduler runs (`canarealm.scheduler.enabled`), startup logs
  `Mail alerts are on: the outbox is sent every PT30S to 2 recipient(s)`. The addresses are never logged.

## What an alert contains

E-mails are plain text in UTF-8, with one header of Canarealm's own, `X-Canarealm-Notification: <id>` (the
id of the row in the outbox). The subject is the prefix, the severity (or `FIXED`), the realm and the
problem's title:

```
[Canarealm] DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'
[Canarealm] FIXED realm shop: Role SALES_MANAGER was added to client scope 'roles'
```

The "fixed" subject repeats the title of the problem it closes; the body says why it was closed.

### The alert for an opened problem

The alert for the lab incident (`break-tokens.sh`), shortened where it says `...`. Times are in UTC:

```
DANGER: Role SALES_MANAGER was added to client scope 'roles'

Realm: shop at http://localhost:8180
Detected: <time> UTC, snapshot 2 (previous snapshot 1), change 1
Rule: scope-mapping

What changed
- Role SALES_MANAGER was added to the realm scope mapping of client scope 'roles'
  Who: added at <time> UTC by an administrator of another realm (usually the master realm), through client id <client id> (realm id <realm id>)
    Admin event: CREATE REALM_SCOPE_MAPPING on client scope 'roles' > realm scope mapping

Why it matters
Client scope 'roles' had no role scope mappings, so Keycloak applied it to every user and service account. Now it applies the scope only to those who hold role SALES_MANAGER (directly, through a group or through a composite role). Everyone else silently loses the whole scope in new and refreshed tokens: ...

How to fix
Remove role SALES_MANAGER from the scope mapping of client scope 'roles' (admin console: Client scopes > roles > Scope > select the role > Unassign). ...

Other changes in the same snapshot
- Realm role SALES_MANAGER was created
  Who: added at <time> UTC by an administrator of another realm (usually the master realm), through client id <client id> (realm id <realm id>)
    Admin event: CREATE REALM_ROLE on role SALES_MANAGER

-- 
Canarealm 0.1.0-SNAPSHOT, problem 1, rule scope-mapping, subject clientScope:roles|realmRole:SALES_MANAGER
```

The parts:

- **Header:** severity and title, the realm and its Keycloak URL, when the change was detected, the
  snapshot, previous snapshot and change ids, and the rule. An alert that replaces an open problem adds a
  line `Replaces: problem <id>, opened <time> (change <id>): <title>`.
- **What changed:** the change items that caused the finding, each with its "Who" lines (see
  [Who made the change](changes-and-rules.md#who-made-the-change)). When admin events are off or cannot be
  read, the line says so, for example `Who: unknown, admin events are off in this realm`.
- **Why it matters:** the rule's explanation of the risk. The free rules name the affected claims and
  clients; the Pro rules start with the key fact (for example that a wildcard lets an attacker receive
  login codes). Values come from the masked snapshot, so client and identity provider secrets never
  appear.
- **How to fix:** the suggested fix, with the admin console path.
- **Other changes in the same snapshot:** the remaining items of the change, so the alert shows the whole
  picture.
- **Footer:** the Canarealm version, the problem id (needed to accept the problem), the rule and the
  subject key.

Each section lists at most 10 items and ends with "and N more changes" when there are more.

### The "fixed" e-mail

```
FIXED: Role SALES_MANAGER was added to client scope 'roles'

Realm: shop at http://localhost:8180
Fixed: <time> UTC, snapshot 3 (previous snapshot 2), change 2
Opened: <time> UTC, snapshot 2, change 1
Rule: scope-mapping, severity was DANGER

Snapshot 3 no longer has the configuration that opened this problem. Closed because role SALES_MANAGER is no longer in the scope mapping of client scope 'roles', so the scope applies to every user and service account again.

What changed
- Role SALES_MANAGER was removed from the realm scope mapping of client scope 'roles'
  Who: removed at <time> UTC by ...
    Admin event: DELETE REALM_SCOPE_MAPPING on client scope 'roles' > realm scope mapping

Other changes in the same snapshot
- Realm role SALES_MANAGER was deleted
  ...

-- 
Canarealm 0.1.0-SNAPSHOT, problem 1, rule scope-mapping, subject clientScope:roles|realmRole:SALES_MANAGER
```

It names the problem, when and where it was opened and fixed, why it was closed ("Closed because ..."), and
the changes that fixed it, with "Who" lines.

### What is never in an e-mail

- Secrets: the configuration is masked as in the snapshot, and values of `claim.value`, `attribute.value`
  and secret-like keys are never repeated.
- User data: no admin user id, no IP address, no event representation, no events about users.
- Admins of another realm are shown only by client id and realm id.

## Telegram and Slack

Telegram and Slack alerts are Canarealm Pro features and need a Canarealm Pro license. They are part of
the official image only; a build from the community source does not contain them. They use the same
outbox as e-mail: each channel gets its own copy of every alert, its own sender and its own retries, and a
Telegram or Slack outage never delays a check, the canary or the e-mails. Both channels get the alerts of
the change rules and of the token canary, opened and fixed, in a short chat form.

### Setting up Telegram

1. **Create a bot.** In Telegram, open a chat with `@BotFather`, send `/newbot`, and choose a display
   name and a username that ends in `bot`. BotFather answers with the bot token: digits, a colon and a
   secret part (`123456789:AAH...`). Treat it like a password, because anyone who has it can post as the
   bot; `/revoke` in BotFather replaces it.
2. **Let the bot post.** Add the bot to the group that should get the alerts. For a channel, add it as an
   administrator that may post messages. For a private chat, the person must send the bot `/start` first,
   because a bot cannot start a chat.
3. **Find the chat id.** Right after adding the bot (Telegram tells the bot about it), or after a message
   in the chat, ask the Bot API for the bot's updates. `read -rs` keeps the token out of the shell
   history:

   ```bash
   read -rs TELEGRAM_BOT_TOKEN
   curl -s "https://api.telegram.org/bot$TELEGRAM_BOT_TOKEN/getUpdates" \
     | jq '.result[] | (.message // .channel_post // .my_chat_member) | {id: .chat.id, type: .chat.type, title: .chat.title, topic: .message_thread_id}'
   ```

   Group ids are negative, and supergroup and channel ids start with `-100`. A public channel can also be
   given as `@channelname`. In a forum group, `topic` is the id of the topic a message was written in; set
   it as `message-thread-id` to post into that topic. Telegram keeps updates for about a day, and
   `getUpdates` does not work while the bot has a webhook.
4. **Configure Canarealm** with the token and the chat id (see [Settings](#settings)).

When a group is upgraded to a supergroup, its chat id changes. Telegram then refuses messages to the old
id; Canarealm marks them `failed` and logs the new id to configure.

### Setting up Slack

1. **Create an app.** At https://api.slack.com/apps choose *Create New App > From scratch*, give it a name
   (for example `Canarealm`) and pick the workspace.
2. **Turn on incoming webhooks.** In the app's settings open *Incoming Webhooks* and switch *Activate
   Incoming Webhooks* on.
3. **Add a webhook.** Choose *Add New Webhook* (*Add New Webhook to Workspace* on older pages), pick the
   channel for the alerts and allow it.
4. **Copy the webhook URL** (`https://hooks.slack.com/services/T.../B.../...`) into
   `CANAREALM_ALERTS_SLACK_WEBHOOKURL` (see [Settings](#settings)).

A webhook posts to exactly one channel; add another webhook for another channel. The URL is the only
credential, so anyone who has it can post to that channel. Removing the webhook in the app's settings
revokes it; Slack then refuses the messages, and Canarealm marks them `failed`. Keep the app's
*Interactivity* off (see [Buttons and the public URL](#buttons-and-the-public-url)).

### Settings

Secrets belong in environment variables or a mounted secret file, never in a YAML file in the image:

```bash
export CANAREALM_ALERTS_TELEGRAM_ENABLED=true
export CANAREALM_ALERTS_TELEGRAM_BOTTOKEN=...            # from @BotFather
export CANAREALM_ALERTS_TELEGRAM_CHATID=-1001234567890    # a chat id, or @channelname

export CANAREALM_ALERTS_SLACK_ENABLED=true
export CANAREALM_ALERTS_SLACK_WEBHOOKURL=https://hooks.slack.com/services/...
```

| Property | Default | Meaning |
|---|---|---|
| `canarealm.alerts.telegram.enabled` | `false` | `true` sends every alert to a Telegram chat through the Bot API |
| `canarealm.alerts.telegram.api-url` | `https://api.telegram.org` | Base URL of the Bot API, for example a local Bot API server |
| `canarealm.alerts.telegram.bot-token` | none, required when enabled | The bot token. It is part of the request path, so it is never logged |
| `canarealm.alerts.telegram.chat-id` | none, required when enabled | Numeric chat id (groups and channels are negative) or `@channelname` |
| `canarealm.alerts.telegram.message-thread-id` | none | Topic id in a forum group |
| `canarealm.alerts.slack.enabled` | `false` | `true` sends every alert to a Slack channel through an incoming webhook |
| `canarealm.alerts.slack.webhook-url` | none, required when enabled | The incoming webhook URL. It contains a secret and is never logged |
| `canarealm.public-url` | empty | Where users reach Canarealm's web interface; adds an "Open problem" button to each message (see [Buttons and the public URL](#buttons-and-the-public-url)) |

The environment variables are in [configuration.md](configuration.md#alerts). The sender settings
`canarealm.alerts.sender.*` (interval, batch size, retries) apply to every channel.

At startup the bot token, the chat id and both URLs are checked: the token must look like a bot token,
the chat id must be a number that fits a 64-bit integer or an `@channelname` of 5 to 32 characters, and
the URLs must be absolute `http` or `https` URLs without credentials, query or fragment. A value that is
missing or malformed stops the application with a report that names the property but never prints its
value:

```
Description:
Invalid Canarealm Pro configuration (canarealm.alerts.telegram): canarealm.alerts.telegram.bot-token does not look like a Telegram bot token (digits, a colon and the secret part)
```

With a license, startup logs `Telegram alerts are on: the outbox is sent every PT30S` and `Slack alerts
are on: ...` next to the mail line. Without a license it logs `canarealm.alerts.telegram.enabled is true,
but Telegram and Slack alerts need a Canarealm Pro license; they stay off`, and nothing is queued for
these channels. Startup never connects to Telegram or Slack.

### Buttons and the public URL

- Without `canarealm.public-url` (the default) messages have no buttons.
- When it is set, every message gets one "Open problem <id>" button that links to
  `<public-url>/problems/<id>`: an inline keyboard in Telegram, an `actions` block with a URL button in
  Slack. E-mails have no button.
- The value must be an absolute `http` or `https` URL without credentials, query or fragment; trailing
  slashes are removed.
- That address is the problem's page in Canarealm's web interface (see
  [web-ui.md](web-ui.md#a-problem-problemsid)). A user who is not signed in signs in first and then lands
  on the problem. Set the value to the address users type in their browser, usually the `https` address
  of a reverse proxy, for example `https://canarealm.example.com`.
- Telegram refuses some button URLs, `localhost` for example. The message is then sent once more without
  the button.
- When a Slack app has *Interactivity* turned on, a click on a URL button also sends a request to the app;
  keep it off for the webhook's app.

### What a message contains

Chat messages are short. They have the label and the title, up to five "what changed" (or "what failed")
lines (when there are more, the fifth line says how many were left out), the likely cause for canary
alerts, the "Who" line, why it matters, how to fix it, and a footer with the problem id. A "fixed" message
says why the problem was closed, and names the change that fixed it (for the canary: the likely fix). The
full text with every item stays in the e-mail.

A Telegram message (HTML parse mode, link previews off), as Telegram shows it:

```
DANGER realm shop
Token canary failed for client 'canarealm-canary': realm_access is missing from the token (and 3 more)

What failed
- realm_access is missing from the token
- realm role canarealm-canary-role is missing from the token
- client role orders:read of client 'shop-api' is missing from the token
- audience 'shop-api' is missing from the token

Likely cause: Role SALES_MANAGER was added to client scope 'roles' (change 1 at <time> UTC, problem 1)
Who: added at <time> UTC by an administrator of another realm (usually the master realm), through client id <client id> (realm id <realm id>)
Why it matters: Keycloak gave the canary client 'canarealm-canary' a token with a valid signature, ...
How to fix: Undo the likely cause. Remove role SALES_MANAGER from the scope mapping of client scope 'roles' ...

Canarealm 0.1.0-SNAPSHOT, problem 2, rule token-canary, <time> UTC
```

The "fixed" message of the same problem:

```
FIXED realm shop
Token canary failed for client 'canarealm-canary': realm_access is missing from the token (and 3 more)

Likely fix: Role SALES_MANAGER was removed from the realm scope mapping of client scope 'roles' and 1 more change (change 2 at <time> UTC)
Who: removed at <time> UTC by an administrator of another realm (usually the master realm), through client id <client id> (realm id <realm id>)
Closed: Closed because the token of client 'canarealm-canary' meets every expectation again.

Canarealm 0.1.0-SNAPSHOT, problem 2, rule token-canary, <time> UTC
```

A Slack message is a Block Kit message with the same content: a `header` block with label, realm and
title, one `section` per part, a `context` block with the footer, an `actions` block with the "Open
problem" button when `canarealm.public-url` is set, and the headline as the top-level `text` that Slack
shows in notifications.

- All dynamic text is escaped: `&`, `<`, `>` and `"` for Telegram HTML, `&`, `<` and `>` for Slack mrkdwn,
  so a client or role name can never inject links or mentions. Slack has no way to escape `*`, so in Slack
  sections a `*` of a name or a wildcard redirect URI is shown as `∗` (the asterisk operator) and cannot
  turn on bold; the header keeps the real `*`. `_`, `~` and `` ` `` in a name can still change the
  formatting of that line.
- Limits are kept: a Telegram message stays below 4096 characters (optional parts such as "Why it
  matters" are dropped first), a Slack header below 150 characters (a longer title is repeated in a
  section), each section below 3000 and the button text below 75.
- If Telegram cannot parse the formatted text, the message is sent once more as plain text.

### Delivery, retries and rate limits

- Each channel has its own sender, which runs at `canarealm.alerts.sender.interval` like the mail sender,
  and right away when the token canary has queued an alert. Within one run, chat messages are sent about
  1.1 seconds apart: Telegram allows about one message per second in a chat (and about 20 a minute in a
  group), Slack about one per second per webhook.
- HTTP 429 (too many requests) holds the whole channel at least as long as Telegram's `retry_after` or
  Slack's `Retry-After` header asks (30 seconds when the answer names no wait): the run of that channel
  ends, and nothing more is sent on it, also not when the token canary wakes the sender, until the wait is
  over. The log says `The telegram channel is rate limited: nothing more is sent on it before <time>`.
  The other channels go on as usual.
- Network errors, HTTP 5xx and 429 are retried with the same backoff as e-mail (see
  [Delivery and retries](#delivery-and-retries)): `first-retry`, doubling up to `max-retry`, at most
  `max-attempts`; after a 429 the next attempt waits at least as long as asked.
- An answer that will not change on a retry is given up at once and marked `failed`: HTTP 4xx (bad token,
  chat not found, bot blocked, invalid payload, revoked webhook), a redirect (Canarealm does not follow
  redirects; check `api-url` or `webhook-url`) and a group that became a supergroup (the log names the new
  chat id to configure).
- The alert of a problem is always sent before its "fixed" message on the same channel.
- The bot token and the webhook URL never appear in a log line or in `notification.last_error`: error
  messages are built without the request URL, and both values are removed from every stored error.
- Like e-mail, delivery is at least once. A channel that is turned on later gets no message for problems
  that opened before.

### What is sent to Telegram and Slack

Chat messages leave your network and are kept by Telegram or by your Slack workspace under their own
retention rules. A message contains:

- the realm name, the severity (or `FIXED`) and the problem title;
- up to five change or failure sentences: the configuration that changed, masked as in the snapshot
  (names and settings of clients, client scopes, roles, protocol mappers, login flows and identity
  providers, realm settings such as lifetimes and the password policy), or for the canary the
  expected roles, audiences and claim names, never a value from the token;
- for canary alerts the likely cause or fix;
- the "Who" line: the time, and the caller as a client of the watched realm or, for an administrator of
  another realm, Keycloak's internal client id and realm id;
- why it matters and how to fix it; for canary errors also the last error, which can name the Keycloak
  base URL;
- the footer: Canarealm version, problem id, rule id and time.

Never sent: secrets, tokens and token ids, claim values, an admin's user id, IP addresses, e-mail
addresses, admin event representations and events about users. A chat message holds nothing that the
e-mail of the same alert does not.

### Trying it without a real bot

`api-url` and `webhook-url` can point at any HTTP server, so a small local server that answers like the
real services is enough to see the messages. This one prints every request body. From the repository
root (`build/` is ignored by git):

```bash
mkdir -p build
cat > build/chat-recorder.py <<'PY'
import json, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

port, answer = int(sys.argv[1]), sys.argv[2].encode()

class Recorder(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", "0")))
        print(json.dumps(json.loads(body), indent=2, ensure_ascii=False), flush=True)
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(answer)))
        self.end_headers()
        self.wfile.write(answer)

    def log_message(self, *args):
        pass

ThreadingHTTPServer(("127.0.0.1", port), Recorder).serve_forever()
PY
python3 -I build/chat-recorder.py 8191 '{"ok":true,"result":{"message_id":1}}'   # Telegram
python3 -I build/chat-recorder.py 8192 ok                                        # Slack, in a second terminal
```

Then start Canarealm with a Pro license and these settings (the token only has to look like one):

```bash
export CANAREALM_ALERTS_TELEGRAM_ENABLED=true
export CANAREALM_ALERTS_TELEGRAM_APIURL=http://127.0.0.1:8191
export CANAREALM_ALERTS_TELEGRAM_BOTTOKEN=123456789:test-token-for-the-local-recorder
export CANAREALM_ALERTS_TELEGRAM_CHATID=-1001234567890
export CANAREALM_ALERTS_SLACK_ENABLED=true
export CANAREALM_ALERTS_SLACK_WEBHOOKURL=http://127.0.0.1:8192/services/T000/B000/test
```

With the lab and the `local` profile, `break-tokens.sh` then gives two messages per recorder (the
`scope-mapping` alert and the token canary alert) and `fix-tokens.sh --delete-role` two "fixed" ones; the
walk-through is in [docker/keycloak/README.md](../docker/keycloak/README.md#the-token-canary-in-the-lab).
Stop the recorders with Ctrl+C.

## Delivery and retries

E-mails are not sent during the check. The analysis renders each e-mail when the problem opens or is fixed
and writes it, with subject and body, into an outbox (the `notification` table) in the same transaction as
the problem. A separate scheduled sender delivers the outbox:

- It runs every `canarealm.alerts.sender.interval` (30 s), at most `batch-size` (20) e-mails per run. It is a
  fixed-rate task of its own and never overlaps itself, so a slow check never delays an e-mail and a slow
  mail server never delays a check.
- The alert of a problem is always sent before its "fixed" e-mail.
- A failed attempt is retried after `first-retry` (30 s), doubling each time up to `max-retry` (30 min):
  30 s, 1 min, 2 min, 4 min, 8 min, 16 min, then every 30 min. After `max-attempts` (10, about two hours) the
  e-mail is marked `failed` and a `WARN` line is logged.
- The error of the last attempt is stored in `notification.last_error`: the exception type and the first
  line of its message, with configured secrets and the SMTP password removed and e-mail addresses replaced
  by `<address>`.
- One rejected recipient does not stop the e-mail for the others. It counts as sent, and a `WARN` line gives
  the number of rejected recipients, without their addresses. An e-mail that reached nobody is retried.
- Delivery is at least once. If Canarealm stops between sending and recording, the e-mail is sent again
  after the restart; the `X-Canarealm-Notification` header lets a mail filter spot the duplicate. If only
  the recording fails (the database refuses writes), the e-mail is not sent again while Canarealm runs, and
  recording is retried at every run.
- The sender runs only when the scheduler runs (`canarealm.scheduler.enabled`).

Log lines name only notification and problem ids:

```
Notification 1 (opened of problem 1) was sent by mail
Notification 3 (opened of problem 2) could not be sent by mail (attempt 1), next attempt in PT30S: <error>
Notification 3 (opened of problem 2) could not be sent by mail and was given up after 10 attempts: <error>
```

Bodies can have very long lines, so they are sent quoted-printable. Mail clients show the decoded text; a
script that searches raw messages must decode them first.

## What is stored

| Table | Columns |
|---|---|
| `notification` | `problem_id`, `kind` (`opened`, `resolved`), `channel` (`mail`, `telegram`, `slack`), `status` (`pending`, `sent`, `failed`), `attempts`, `next_attempt_at`, `last_attempt_at`, `last_error`, `subject` (without the prefix), `body`, `chat_json` (the short form for chat messages), `created_at`, `sent_at` |

There is at most one notification per problem, kind and channel. The table is created by
`db/migration/V2__changes_problems_alerts.sql`; `V3__token_canary.sql` adds `chat_json`. To see the outbox
in the H2 file (stop Canarealm first, see [configuration.md](configuration.md#looking-into-the-h2-file)):

```bash
h2 "SELECT id, problem_id, kind, status, attempts, next_attempt_at, last_error, subject FROM notification ORDER BY id"
```

## Testing with the lab Mailpit

The Keycloak lab includes Mailpit, a mail catcher: SMTP on `localhost:1025`, web UI and API on
http://localhost:8025 (see [docker/keycloak/README.md](../docker/keycloak/README.md)). The `local` profile
turns mail alerts on and sends them there, from `canarealm@lab.local` to `secops@lab.local`. Do not run the
integration tests while the lab is up.

Start a fresh lab, empty Mailpit, and run the jar with short intervals. Run everything from the repository
root:

```bash
./gradlew :canarealm-app:bootJar
docker compose -f docker/keycloak/docker-compose.yml down -v
docker compose -f docker/keycloak/docker-compose.yml up -d
docker/keycloak/scripts/wait-for-keycloak.sh
curl -s -X DELETE http://localhost:8025/api/v1/messages
rm -rf build/lab-data
SPRING_PROFILES_ACTIVE=local SPRING_CONFIG_ADDITIONAL_LOCATION=file:docker/keycloak/canarealm/ \
  CANAREALM_KEYCLOAK_CHECKINTERVAL=PT15S CANAREALM_ALERTS_SENDER_INTERVAL=PT10S \
  CANAREALM_DATA_DIR=build/lab-data java -jar canarealm-app/build/libs/canarealm-app-0.1.0-SNAPSHOT.jar
```

The log shows `Mail alerts are on: the outbox is sent every PT10S to 1 recipient(s)`, then the first
snapshot (`2f32a6bb0a16`) and an unchanged check. Mailpit is still empty. From a second terminal:

```bash
curl -s http://localhost:8025/api/v1/messages | jq .total                     # 0
docker/keycloak/scripts/break-tokens.sh
```

The next check logs `... 2 change items, admin events read, problems opened 1, resolved 0`, and the next
sender run `Notification 1 (opened of problem 1) was sent by mail`:

```bash
curl -s http://localhost:8025/api/v1/messages | jq -r '.messages[].Subject'
# [Canarealm] DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'
curl -s http://localhost:8025/api/v1/message/latest | jq -r .Text            # the decoded body
```

Let a few checks pass: they say `unchanged`, and Mailpit stays at one message. Then fix the tokens:

```bash
docker/keycloak/scripts/fix-tokens.sh --delete-role
curl -s http://localhost:8025/api/v1/messages | jq -r '.messages[].Subject'   # newest first
# [Canarealm] FIXED realm shop: Role SALES_MANAGER was added to client scope 'roles'
# [Canarealm] DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'
```

The check logs `problems opened 0, resolved 1`. Later unchanged checks send nothing more.

To see the retries, stop Mailpit and cause the incident again:

```bash
docker stop canarealm-mailpit
docker/keycloak/scripts/break-tokens.sh
```

The check still opens the problem in its usual time, and the sender logs `could not be sent by mail
(attempt 1), next attempt in PT30S`, then `(attempt 2), next attempt in PT1M`. Start Mailpit again with
`docker start canarealm-mailpit`; the next attempt sends the alert. Mailpit keeps its messages in memory,
so it starts empty. Fix the tokens again with `fix-tokens.sh --delete-role`.

When you are done, stop Canarealm with Ctrl+C, look at the outbox if you like (the `h2` helper from
[configuration.md](configuration.md#looking-into-the-h2-file), with the data folder `build/lab-data`), and
stop the lab with `docker compose -f docker/keycloak/docker-compose.yml down -v`.

## Known limits

- Telegram and Slack messages cannot be edited or threaded yet: the "fixed" message is a new message.
- Delivery is at least once, not exactly once (see [Delivery and retries](#delivery-and-retries)).
- A bulk change that opens many problems sends one message per problem and channel; there is no digest
  yet. In a Telegram group more than about 20 messages a minute run into the rate limit, which delays the
  rest.
- One incident usually gives two messages per channel, the change alert and the token canary alert, and
  later two "fixed" messages. They are not merged yet.
- One Telegram chat and one Slack webhook per installation.
