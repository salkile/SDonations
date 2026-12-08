# Home

**SDonations — Developed by tybakk (salkile)**

SDonations connects a Minecraft store to a Paper server. It receives signed webhooks from CentralCart,
Tebex or CraftingStore, validates them, stores every transaction, delivers the rewards you configured and
announces the purchase in chat and on Discord.

It does **not** process payments. Your store keeps handling checkout; SDonations handles what must happen on
your server afterwards, exactly once.

---

## What you get

| | |
|---|---|
| **Three real connectors** | CentralCart, Tebex, CraftingStore — documented signature schemes, no guessing |
| **Durable pipeline** | SQLite persistence, explicit state machine, replay and restart safe |
| **Idempotent rewards** | Operations persisted before execution; a replayed webhook cannot double-deliver |
| **Refunds and chargebacks** | Provider-accurate semantics, configurable revocation per rule |
| **Purchase announcements** | MiniMessage chat, titles, action bar, sounds, particles, per-product templates |
| **8×8 skin renderer** | The buyer's real face in chat, no resource pack |
| **Discord delivery** | Embeds with skin, bounded queue, rate-limit handling, independent of chat filters |
| **Public API** | Connectors, reward types, events, transactions, skin renderer |

## Supported providers

| Provider | Signature header | Events used |
|---|---|---|
| [CentralCart](CentralCart-Setup) | `x-centralcart-signature` | ORDER_APPROVED, REFUNDED, CHARGEDBACK, REJECTED, ABANDONED |
| [Tebex](Tebex-Setup) | `X-Signature` | payment.completed / refunded / dispute, recurring-payment.* |
| [CraftingStore](CraftingStore-Setup) | `X-Signature` | the payment payload you define in the dashboard |

CraftingStore does not send refund or chargeback webhooks — see
[CraftingStore Setup](CraftingStore-Setup#known-limitations).

## Where to start

**Server owner**

1. [Getting Started](Getting-Started) — requirements and first run.
2. [Installation Guide](Installation-Guide) — step by step, including common mistakes.
3. Your store: [CentralCart](CentralCart-Setup) · [Tebex](Tebex-Setup) · [CraftingStore](CraftingStore-Setup).
4. [Reward Configuration](Reward-Configuration) — make the purchase actually do something.
5. [Minecraft Announcements](Minecraft-Announcements) — make it look good.
6. [Discord Setup](Discord-Setup) — mirror it to your community.

**Developer**

1. [Public API](Public-API) — access the plugin from your own code.
2. [Transaction Lifecycle](Transaction-Lifecycle) — how a purchase flows end to end.
3. [Development Guide](Development-Guide) — build, test, contribute.

**Troubleshooting**

Something not working? Start with [Troubleshooting](Troubleshooting), then [FAQ](FAQ). The fastest single
command is `/sd status`; for announcements specifically, `/sd test simulate`; for skins, `/sd test skin`.

---

## Important limitations (honest list)

- **SQLite only.** MySQL/MariaDB is not implemented in 1.0; the storage abstraction exists but the driver
  does not.
- **No live end-to-end verification was possible in the build environment.** Signature schemes, payload
  fields and event names follow each provider's official documentation, and the plugin is compiled and
  tested against the official Paper 26.3 API, but no live store transaction was used.
- **Bedrock skins** depend on Floodgate having converted the player; otherwise a placeholder is shown.
- **CraftingStore** has no refund webhooks.

---

<sub>SDonations is MIT licensed. Not affiliated with Mojang Studios, Microsoft, Tebex, CentralCart or
CraftingStore. Developed by tybakk (salkile).</sub>
