# Configuration Guide

Every file lives in `plugins/SDonations/`. All of them reload with `/sd reload`, except the webhook **port**
and `storage.type`, which need a restart because they bind sockets and open the database.

The bundled files are commented; this page explains what the options *mean* and which values are safe.
Everything below is taken from the files shipped with 1.0.1 — nothing here is invented.

---

## config.yml

### General

```yaml
language: en          # only "en" ships in 1.0
debug: false          # verbose logging; turn on only while diagnosing
server-name: "My Minecraft Server"   # used by {server} in commands and embeds
```

`debug: true` also enables `/sd debug` output. Leave it off in production: it logs every payload decision.

### processing

```yaml
processing:
  queue-capacity: 1000            # incoming transactions waiting for a worker
  workers: 2                      # transaction workers
  reward-queue-capacity: 2000     # reward operations waiting
  reward-workers: 1               # reward workers
  max-attempts: 5                 # reward attempts before FAILED
  base-retry-seconds: 30          # first backoff step
  max-retry-seconds: 1800         # backoff ceiling
  recovery-interval-seconds: 300  # background recovery pass
  process-pending-on-startup: true
  command-timeout-seconds: 30     # a command that never returns is treated as ambiguous
```

- Queues are **bounded on purpose**. When full, new work is rejected and logged rather than silently
  accumulating until the server runs out of memory. `/sd status` and `/sd queue` show the current depth.
- `workers: 1` for rewards is deliberate: it serialises command execution so two purchases of the same
  product cannot race on a permissions plugin.
- Raising `reward-workers` above 1 is supported but means commands can execute concurrently. Do it only if
  your commands are independent.
- `command-timeout-seconds` protects against a plugin command that blocks the worker forever.

### webhooks

```yaml
webhooks:
  enabled: true
  bind-address: "0.0.0.0"          # 127.0.0.1 when behind a local reverse proxy
  port: 8089
  max-body-bytes: 262144           # 256 KiB; larger bodies are rejected
  signature-tolerance-seconds: 300 # replay window for timestamped signatures
  trusted-proxies: []              # addresses whose X-Forwarded-For is honoured
  require-tebex-source-ip: true
  tebex-sender-ips: [ "18.209.80.3", "54.87.231.232" ]
  require-craftingstore-source-ip: false
  craftingstore-sender-ips: []
```

| Option | Notes |
|---|---|
| `bind-address` | `127.0.0.1` is safer when a local reverse proxy terminates TLS |
| `port` | needs a restart to change |
| `max-body-bytes` | a real provider payload is a few KiB; the limit stops memory abuse |
| `signature-tolerance-seconds` | only used by providers that sign a timestamp (CentralCart) |
| `trusted-proxies` | **leave empty unless you run a proxy.** Empty means `X-Forwarded-For` is ignored |
| `require-tebex-source-ip` | Tebex publishes its sender IPs; keep `true` unless a proxy hides them |
| `require-craftingstore-source-ip` | CraftingStore does not publish IPs, so this stays `false` |

Security model, in short: the signature is the authentication. The IP check is an extra layer for providers
that publish their addresses. See [Security](../SECURITY.md) in the repository.

### skin

```yaml
skin:
  enabled: true
  provider: auto        # auto | mojang | textures
  cache-minutes: 240
  negative-cache-minutes: 10
  timeout-ms: 5000
  max-concurrent-lookups: 4
  bedrock-lookup: true
  fallback-rows:
    - "<dark_gray>████████</dark_gray>"
```

Full explanation, including how to diagnose a face that does not appear: [Skin Renderer](Skin-Renderer).

---

## connectors.yml

```yaml
providers:
  centralcart:
    enabled: false
    secret: ""
    path: "/sdonations/webhook/centralcart"
  tebex:
    enabled: false
    secret: ""
    path: "/sdonations/webhook/tebex"
  craftingstore:
    enabled: false
    secret: ""
    path: "/sdonations/webhook/craftingstore"
```

| Key | Purpose |
|---|---|
| `enabled` | an enabled provider must have a valid secret, or it reports `not ready` |
| `secret` | the signing secret **from the provider dashboard**, not from your store settings page |
| `path` | must match the URL registered at the provider; it is what routes the request |

Never paste this file into a support thread. If a secret leaks, rotate it at the provider and update the
file — see [Security](../SECURITY.md).

Provider-specific setup: [CentralCart](CentralCart-Setup) · [Tebex](Tebex-Setup) ·
[CraftingStore](CraftingStore-Setup).

---

## discord.yml

```yaml
enabled: false
webhook-url: ""                       # a Discord channel webhook URL — a SECRET
username: "SDonations"
avatar-url: ""
store-url: ""                         # YOUR store; empty hides the link
store-label: "Visit our store"
embed-color: "#2ecc71"
timeout-ms: 8000
max-attempts: 4
queue-capacity: 500
workers: 1
include-player-head: true
title: "New purchase!"
description: |
  **{player}** bought **{product}**
  for **{amount} {currency}**
footer: "{server} · {date} {time}"
mention-everyone: false
```

- `webhook-url` is a credential. Anyone with it can post to your channel. Never commit it, never screenshot
  it, and rotate it if it leaks (Discord lets you delete and recreate the webhook).
- Delivery is queued and retried with exponential backoff; a Discord outage never blocks rewards.
- `enabled: false` with a URL set still keeps transactions stored — Discord is optional.
- Embeds are **not** filtered by `announcements.yml` filters: muting chat does not mute Discord.

Details and troubleshooting: [Discord Setup](Discord-Setup).

---

## announcements.yml

```yaml
enabled: true
chat: |- …            # multi-line MiniMessage block
title: ""             # empty disables
subtitle: ""
action-bar: ""
title-times: { fade-in: 10, stay: 60, fade-out: 10 }   # ticks
sound:
  sound: "entity.player.levelup"
  volume: 0.7
  pitch: 1.2
particle: ""          # e.g. "happy_villager"; empty disables
head:
  position: left      # left | right
  gap: 2
spacing:
  blank-line-above: false
  blank-line-below: false
permission-visibility: ""     # restricts sound/title/action bar to a permission
log-to-console: true
filters: { … }
templates: { … }
```

The `chat` value is a **block**, not a line: the line containing `{head}` becomes the anchor of a two-column
layout. Full explanation with examples: [Minecraft Announcements](Minecraft-Announcements).

---

## rewards.yml

```yaml
players:
  allow-offline: true
  require-known-player: false

product-aliases:
  vip_gold: "VIP Ouro"

rules:
  global:
    enabled: true
    product-ids: []
    product-names: []
    providers: []
    min-amount: 0
    commands: { … }
    revocation: { … }
```

| Key | Purpose |
|---|---|
| `players.allow-offline` | deliver for players who are offline when the purchase arrives |
| `players.require-known-player` | reject purchases for names the server has never seen |
| `product-aliases` | nicer names for commands and embeds when the store sends only ids |
| `rules.<key>` | one rule; **every** matching rule contributes its commands |
| `min-amount` | rule only applies at or above this amount |

Command types and offline policies: [Reward Configuration](Reward-Configuration).

---

## storage.yml

```yaml
type: sqlite             # the only backend implemented in 1.0
sqlite:
  file: sdonations.db    # relative to plugins/SDonations/
  busy-timeout-ms: 5000
history:
  retention-days: 0      # 0 = keep forever
```

- The schema migrates automatically (current version **6**). An existing database is preserved.
- `retention-days` only purges **finished** transactions; open ones are never removed.
- Back up by copying `sdonations.db` while the server is stopped.
- MySQL/MariaDB is **not** implemented. Setting `type: mysql` logs a warning and falls back to SQLite.

---

## messages.yml

Every message the plugin sends — command feedback, errors, player notices — is here, in MiniMessage, with a
`{prefix}` placeholder for the plugin prefix. Keys are grouped:

```yaml
command:
  test-simulate:
    no-permission: "{prefix}<red>You must be an operator to use this command.</red>"
```

Missing keys fall back to the bundled English text, so deleting a line never breaks the plugin. To translate
the plugin, copy `messages.yml` and edit the values; `/sd reload` applies it immediately.

---

<sub>Developed by tybakk (salkile).</sub>
