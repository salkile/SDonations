# Discord Setup

Mirror every purchase into a Discord channel. Delivery is queued, retried and completely independent of the
in-game announcement filters.

## 1. Create the webhook

1. Open your Discord server → **Channel settings** (⚙ next to the channel) → **Integrations** →
   **Webhooks** → **New Webhook**.
2. Pick the channel. A dedicated `#purchases` channel keeps the noise out of general chat.
3. Rename it (for example `SDonations`).
4. **Copy Webhook URL.**

That URL contains the webhook token: **anyone with it can post to that channel.** Treat it like a password.

> Never paste the URL in an issue, a screenshot, a paste site or a public repository. If it leaks, delete the
> webhook in Discord and create a new one.

## 2. Select the channel

Choose the channel by what your community wants: a busy store can produce a lot of messages. Consider a
channel only visible to staff if you prefer a quiet log.

## 3. Configure discord.yml

```yaml
enabled: true
webhook-url: "https://discord.com/api/webhooks/…/…"   # never commit this file
username: "SDonations"
avatar-url: ""
store-url: "https://store.yourdomain.com"    # YOUR store; empty hides the link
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

Then `/sd reload` and `/sd status` — the Discord line should read `enabled (0 delivered, 0 failed)`.

## 4. Store URL

`store-url` is what makes the embed clickable and drives traffic back to your store. It ships **empty** on
purpose: a plugin must not point at somebody else's store. Set it to yours, or leave it empty to hide the
link.

## 5. Customise the embed

Available placeholders in `title`, `description` and `footer`:

```
{player} {uuid} {product} {product_id} {quantity}
{amount} {currency} {provider} {provider_name}
{transaction_id} {server} {date} {time}
```

The `description` uses Markdown, so `**bold**`, `_italic_`, blank lines and links all work. `embed-color` is a
hex colour. Keep `mention-everyone: false` unless you really want a ping on every purchase — a busy store will
get the webhook rate limited by Discord.

## 6. Player avatar and skin

With `include-player-head: true` (default) the embed carries the player's head as the thumbnail, resolved
through the same skin renderer used in chat. If a skin cannot be resolved the embed is still delivered, just
without the image — Discord never blocks a purchase.

## 7. Rate limits and retries

- A Discord webhook is limited to roughly **30 requests per minute** per webhook. SDonations has a bounded
  queue (`queue-capacity`) and a single worker, so bursts are smoothed instead of dropped.
- `429` responses are honoured with the `retry_after` Discord sends.
- `5xx` and network failures are retried with exponential backoff up to `max-attempts`.
- A permanently failing delivery is recorded and counted in `/sd status`; the purchase and its rewards are
  never rolled back because Discord was down.
- Delivery state is persisted, so a restart resumes pending work.

## 8. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| Nothing appears | `enabled: false` | set `true` and `/sd reload` |
| `401/403` from Discord | webhook deleted or recreated | copy the current URL |
| `404` | wrong webhook id/token | re-copy |
| Embeds without image | skin unavailable | `/sd test skin <player>` |
| Only some purchases appear | filters? no — Discord ignores chat filters. Check `/sd queue` and the failed counter in `/sd status` | |
| `429` repeatedly | too many purchases per minute | raise `workers` is **not** the fix; reduce traffic or use a second webhook |

Verify quickly: `/sd test discord` sends a test embed using a synthetic transaction (it does not touch the
store, rewards or history).

---

<sub>Developed by tybakk (salkile).</sub>
