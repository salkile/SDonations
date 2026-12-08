# Getting Started

This page takes you from nothing to a verified running SDonations installation in about ten minutes. Store
setup comes after that.

## Requirements

| Requirement | Version | Why |
|---|---|---|
| Paper server | **26.3** | The plugin declares `api-version: '26.3'` |
| Java | **25** | Required by Paper 26.x itself, not a choice made by this plugin |
| Outbound HTTPS | to `api.mojang.com`, `textures.minecraft.net` | Only for the skin renderer — everything else works without it |
| Inbound port | one port, default `8089` | The providers must be able to POST webhooks to it |

You do **not** need: a resource pack, a database server, a client mod, ProtocolLib or any other plugin.
Optional soft dependency: **Floodgate** (only for Bedrock player skins).

Not sure about your Java version? `java -version` must print `25`. If it prints 21 or 17, Paper 26.x will
not start, and neither will this plugin.

## Download

Take the JAR from the [releases page](https://github.com/salkile/SDonations/releases):

- `SDonations-<version>.jar` — **this is the one you install**
- `SDonations-<version>-api.jar` — only for developers writing extensions (see [Public API](Public-API))
- `SDonations-<version>.sha256` — checksums, if you want to verify the download

Verify a download (optional but good practice):

```bash
sha256sum -c SDonations-1.0.1.sha256
```

## Install

1. Stop the server.
2. Copy `SDonations-1.0.1.jar` into `plugins/`.
3. Start the server.
4. Look for these lines in the console:

```
[SDonations] Enabling SDonations v1.0.1
[SDonations] SDonations 1.0.1 enabled (schema v6, N reward rule(s)).
[SDonations] Webhook listener started on 0.0.0.0:8089
```

If the plugin disabled itself, the reason is printed right above — see
[Troubleshooting](Troubleshooting#plugin-fails-to-load).

5. Confirm in game:

```
/sd status
/sd version
```

`/sd status` reports the storage, queue and provider state. A fresh install has **no enabled providers**,
which is expected until you configure a store.

## The configuration folder

First start creates `plugins/SDonations/`:

```
plugins/SDonations/
├── config.yml          server name, webhook port, queues, retries, skin renderer
├── storage.yml         SQLite file and history retention
├── connectors.yml      one block per provider: enabled, secret, path
├── discord.yml         Discord webhook URL and embed layout
├── announcements.yml   chat/title/action-bar templates, sounds, filters
├── rewards.yml         which purchase runs which command
├── messages.yml        every command message, in MiniMessage
└── sdonations.db       created on first write; SQLite database
```

Every file is heavily commented. [Configuration Guide](Configuration-Guide) walks through each option.

## First successful test

Before touching a real store, prove the pipeline works locally:

**1. Announcements render correctly**

```
/sd test simulate
```

You should see the purchase announcement with your own skin. This creates no transaction, runs no reward
and sends nothing to Discord — it is a pure render test. If the face is missing, see
[Skin Renderer](Skin-Renderer#diagnosing-a-missing-face).

**2. A reward pipeline works end to end**

```
/sd simulate <provider> <player> <product_id> [amount] [currency]
```

Example:

```
/sd simulate tebex Salkile vip_gold 49.90 BRL
```

This injects a fake transaction through the real pipeline: it is stored, the matching rule in `rewards.yml`
runs, the announcement is broadcast and Discord delivery is queued if enabled. Then inspect it:

```
/sd history
/sd transaction tebex:<id>
```

**3. Your provider is reachable**

After configuring a connector (see the store guides):

```
/sd reload
/sd providers
```

Each listed provider should report **ready**. `disabled` means `enabled: false`; `misconfigured` means a
missing or too-short secret.

## Where to go next

- [Installation Guide](Installation-Guide) for the beginner walkthrough with common mistakes.
- [Configuration Guide](Configuration-Guide) for every option.
- [CentralCart Setup](CentralCart-Setup) · [Tebex Setup](Tebex-Setup) · [CraftingStore Setup](CraftingStore-Setup).

---

<sub>Developed by tybakk (salkile).</sub>
