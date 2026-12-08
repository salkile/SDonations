<div align="center">

<img src="assets/logo.svg" alt="SDonations" width="120" />

# SDonations

**Purchases, rewards and announcements for Minecraft Paper servers**

[![build](https://github.com/salkile/SDonations/actions/workflows/build.yml/badge.svg)](https://github.com/salkile/SDonations/actions/workflows/build.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-22c55e?style=flat-square)](LICENSE)
[![Paper 26.3](https://img.shields.io/badge/Paper-26.3-22c55e?style=flat-square)](https://papermc.io)
[![Java 25](https://img.shields.io/badge/Java-25-f5a623?style=flat-square)](https://adoptium.net)
[![Release](https://img.shields.io/github/v/release/salkile/SDonations?style=flat-square&color=3b82f6)](https://github.com/salkile/SDonations/releases)

[Wiki](https://github.com/salkile/SDonations/wiki) · [Installation](docs/installation.md) ·
[Connectors](#supported-providers) · [API](docs/api.md) · [Changelog](CHANGELOG.md) ·
[Releases](https://github.com/salkile/SDonations/releases)

**Developed by tybakk (salkile)**

</div>

---

SDonations is the bridge between your store and your Minecraft server. It receives signed webhooks from
**CentralCart**, **Tebex** or **CraftingStore**, validates and normalizes them, stores every transaction,
delivers the rewards you configured, and announces the purchase in chat — with the buyer's actual face
rendered in the message — then mirrors it to Discord.

It is **not** a payment processor and does not replace your store. Payments happen at the store; SDonations
handles everything that has to happen on your server afterwards, reliably and exactly once.

> Badges above are live: the build status is the real GitHub Actions run of `mvn clean verify`, the release
> badge is the latest published tag, and Paper/Java state exactly what this build compiles against and
> requires.

## What it does

```
 Store (CentralCart / Tebex / CraftingStore)
   │  signed webhook
   ▼
 Signature check ─► normalize ─► idempotency ─► SQLite ─► rewards ─► Minecraft chat ─► Discord
```

Every hop is durable: a restart, a replayed webhook or a Discord outage cannot deliver a reward twice.

## Features

**Stores**

- Three real connectors — CentralCart, Tebex and CraftingStore — each using the provider's own documented
  signature scheme, not a guess.
- Replay windows, request-size limits, constant-time signature comparison and optional sender-IP checks.
- Duplicate protection on `provider + transaction id`, plus webhook event deduplication.

**Money and states**

- Normalized transaction model with an explicit state machine: `RECEIVED` → `VALIDATED` → `PROCESSING` →
  `COMPLETED` / `PARTIAL` / `FAILED`, and the reverses `REFUNDED`, `CHARGEDBACK`, `REVOKED`.
- Refunds, chargebacks and subscription events handled with the provider's real semantics. A cancellation
  request does not remove a paid period.
- SQLite persistence with automatic schema migration, transaction history, reversal history and
  reward-operation history.

**Rewards**

- Multiple rules and multiple commands per product, with placeholders, delays and offline policies.
- Operations are persisted before they run, so retries and restarts are safe.
- Revocation on refund, chargeback or subscription end — configured per rule.
- Interrupted operations are recorded as ambiguous instead of being silently re-run.

**In game**

- MiniMessage announcements: chat, titles, subtitles, action bars, sounds and particles, per-product and
  per-provider templates, case-insensitive filters.
- **8×8 skin renderer**: the player's real face drawn in chat with coloured block characters. No resource
  pack, no client mod.
- Every message, including the command feedback, is configurable and reloadable.

**Discord**

- Webhook embeds with the player's avatar and skin, configurable store link, bounded queue, rate-limit
  handling and exponential backoff.
- Delivery is independent of the in-game filters: muting chat does not mute Discord.

**For developers**

- Public API JAR with connectors, reward types, transaction access, events and the skin renderer.
- A compiled, working extension example in [`examples/extension-example`](examples/extension-example).

## Visual preview

<div align="center">
<img src="docs/announcement-preview.png" alt="SDonations purchase announcement as rendered in chat" width="560" />
</div>

Rendered from the bundled `announcements.yml` and a real Mojang skin texture, through the plugin's own
layout code; the pixel-level check is in
[`docs/face-diagnostic.txt`](docs/face-diagnostic.txt). This is a faithful offline render, not a screenshot
of a live server — you can reproduce it in game with `/sd test simulate`.

## Supported providers

| Provider | Webhook path | Signature | Events used |
|---|---|---|---|
| CentralCart | `/sdonations/webhook/centralcart` | `x-centralcart-signature` = HMAC-SHA256(secret, `timestamp.body`) | `ORDER_APPROVED`, `ORDER_REFUNDED`, `ORDER_CHARGEDBACK`, `ORDER_REJECTED`, `ORDER_ABANDONED` |
| Tebex | `/sdonations/webhook/tebex` | `X-Signature` = HMAC-SHA256(secret, SHA256(rawBody)) | `payment.completed`, `payment.refunded`, `payment.dispute.lost`, `recurring-payment.*`, `validation.webhook` |
| CraftingStore | `/sdonations/webhook/craftingstore` | `X-Signature` = HMAC-SHA256(secret, rawBody) | the payment payload defined in your dashboard (`transaction_id`, `in_game_name`, `uuid`, `price`, …) |

Setup guides: [CentralCart](docs/connectors/centralcart.md) · [Tebex](docs/connectors/tebex.md) ·
[CraftingStore](docs/connectors/craftingstore.md)

## Installation

1. Install **Paper 26.3** running on **Java 25** (Paper 26.x requires Java 25).
2. Drop `SDonations-1.0.1.jar` into `plugins/`.
3. Start the server once. The plugin creates `plugins/SDonations/` with every configuration file.
4. Make the webhook port reachable by your provider (default `8089`, path `/sdonations/webhook/<provider>`)
   or put a reverse proxy in front of it.
5. Put the provider secret in `connectors.yml`, set `enabled: true`, and register the webhook URL in the
   store dashboard.
6. `/sd reload`, then `/sd providers` to confirm the connector reports **ready**.
7. Run `/sd test simulate` in game to see exactly how a purchase will look, then
   `/sd simulate tebex <player> vip_gold 49.90 BRL` to exercise the full reward flow with a fake transaction.

Step-by-step with screenshots of the folder layout and the first-start log:
[docs/installation.md](docs/installation.md). Full documentation:
[the Wiki](https://github.com/salkile/SDonations/wiki).

## Configuration

| File | Purpose |
|---|---|
| `config.yml` | Server name, webhook listener, queues, retries, skin renderer |
| `connectors.yml` | Per-provider enable flag, secret and path |
| `discord.yml` | Webhook URL, embed templates, store link, retry policy |
| `announcements.yml` | Chat/title/action-bar templates, sounds, particles, filters |
| `rewards.yml` | Reward rules, commands, delays, offline policy, revocation |
| `storage.yml` | SQLite file and history retention |
| `messages.yml` | Every command and player message (MiniMessage) |

Everything reloads with `/sd reload`. Asynchronous work captures an immutable configuration snapshot, so a
reload can never leave a half-updated policy behind.

## The skin renderer

`{head}` in a template becomes an 8×8 render of the buyer's real skin:

```
       ✦ NOVA COMPRA ✦
████████  Salkile adquiriu VIP Supremo
████████          por 49.90 BRL!
████████          Solte GG para comemorar!
```

- Source order: the server's own player profile (instant for online players) → GeyserMC for Floodgate
  Bedrock UUIDs → Mojang (name → UUID → signed profile → texture).
- Only `textures.minecraft.net` textures are accepted, so a tampered profile cannot make the server
  download arbitrary content.
- Only characters that exist in Minecraft's own font are emitted (`█`, `▀`, `▄`); a missing glyph would
  render as a square with a cross.
- Positive and negative results are cached, lookups are concurrency-bounded, and a failed lookup is
  retried in the background so the placeholder never sticks.
- Need to debug it? `/sd test skin <player>` prints the UUID used, whether the result is a real skin, the
  texture size and the face in its real colours.

## Rewards

```yaml
rules:
  vip_gold:
    product-ids: ["vip_gold"]
    commands:
      rank:   { command: "lp user {player} parent add vip_gold", offline: RUN }
      money:  { command: "eco give {player} 100000" }
      thanks: { type: MESSAGE, command: "<gold>Your VIP is active!</gold>" }
    revocation:
      enabled: true
      revoke:
        rank: { command: "lp user {player} parent remove vip_gold", offline: RUN }
```

Commands come only from this file — never from a webhook — and placeholders are substituted as values, never
executed. See [docs/rewards.md](docs/rewards.md).

## Commands and permissions

| Command | Permission |
|---|---|
| `/sd help` | `sdonations.admin` |
| `/sd status` | `sdonations.admin` |
| `/sd version` | `sdonations.admin` |
| `/sd providers` | `sdonations.providers` |
| `/sd queue` | `sdonations.queue` |
| `/sd history [page]` | `sdonations.history` |
| `/sd transaction <id\|provider:id>` | `sdonations.history` |
| `/sd retry <id\|provider:id>` | `sdonations.retry` |
| `/sd rewards` | `sdonations.rewards` |
| `/sd simulate <provider> <player> <product> [amount] [currency]` | `sdonations.simulate` |
| `/sd test <provider\|discord\|skin> [player]` | `sdonations.test` |
| `/sd test simulate [amount] [product_id]` | server operator (`isOp`) — previews the announcement |
| `/sd debug` | `sdonations.debug` |
| `/sd reload` | `sdonations.reload` |

`sdonations.admin` grants all of them. Players with `sdonations.announce.hidden` do not see purchase
announcements in chat.

`/sd test simulate` renders the announcement with the operator's own skin and **nothing else**: no
transaction is stored, no reward is delivered, no event is fired and Discord is never contacted.

## Public API

The API JAR contains only `com.salkile.sdonations.api.**`:

```java
SDonationsApi api = Bukkit.getServicesManager().load(SDonationsApi.class);
api.extensions().registerConnector(new MyStoreConnector());
api.transactions().recent(10).thenAccept(list -> list.forEach(System.out::println));
```

Complete connector example, event listener and extension lifecycle: [docs/api.md](docs/api.md) and the
compiling sample in [`examples/extension-example`](examples/extension-example).

## Compatibility

| | |
|---|---|
| Server | Paper 26.3 (`api-version: '26.3'`) |
| Java | 25 (required by Paper 26.x) |
| Database | SQLite, bundled (WAL, schema v6) |
| Resource pack | not required |

Verified by build and automated tests against `io.papermc.paper:paper-api:26.3.build.273-stable`.
Running the plugin against a live store with real credentials is the operator's step — see
[Known limitations](#known-limitations).

## Build from source

```bash
# JDK 25 is required (Paper 26.x class files)
mvn clean verify
```

Artifacts:

- `target/SDonations-1.0.1.jar` — the plugin
- `target/SDonations-1.0.1-api.jar` — the public API for extensions

Target another Paper drop with `-Dpaper.version=26.2.build.134-stable`.

## Known limitations

- **Live delivery is unverified in the build environment.** The plugin is compiled and tested against the
  official Paper 26.3 API; no live store, Discord guild or Paper server was used during development.
  Signature schemes, payload fields and event names come from each provider's official documentation.
- **CraftingStore** only sends webhooks for completed real payments. Refunds must be handled from your
  dashboard; its sender IPs are not published, so no IP check is enabled by default.
- **Bedrock skins** exist only for players who have joined through Floodgate at least once; the conversion
  may lag and loses custom geometry. A placeholder face is used otherwise.
- **MySQL/MariaDB is not implemented** in 1.0 — the storage abstraction exists, the driver does not.
- **Tebex recurring renewals** are keyed by subscription reference plus charge timestamp, so each renewal
  grants rewards while a replayed webhook does not.

## Support and contributing

- Bugs and feature requests: [Issues](https://github.com/salkile/SDonations/issues)
- Questions and setups: [Discussions](https://github.com/salkile/SDonations/discussions)
- Security issues: **never** in a public issue — see [SECURITY.md](SECURITY.md)
- Contributing: [CONTRIBUTING.md](CONTRIBUTING.md) · Code of conduct: [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)

## License

MIT — see [LICENSE](LICENSE). The MIT license permits commercial use, modification and redistribution,
subject to its terms (copyright notice and permission notice must be retained).

Third-party components keep their own licenses; see [NOTICE.md](NOTICE.md).

---

<div align="center">

**Developed by tybakk (salkile)**

<sub>SDonations is not affiliated with Mojang Studios, Microsoft, Tebex, CentralCart or CraftingStore.</sub>

</div>
