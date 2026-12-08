# Discord setup

```yaml
# discord.yml
enabled: true
webhook-url: "https://discord.com/api/webhooks/…"
username: "SDonations"
store-url: "https://your-store.example"
store-label: "Visit our store"
embed-color: "#2ecc71"
timeout-ms: 8000
max-attempts: 4
queue-capacity: 500
include-player-head: true
title: "New purchase! 🎉"
description: |
  **{player}** just purchased **{product}**!
  Amount: **{amount} {currency}**
  Provider: `{provider_name}`
footer: "{server} · {date} {time}"
mention-everyone: false
```

## Create the webhook

Discord → channel → **Edit Channel → Integrations → Webhooks → New Webhook** → copy the URL.

**Never commit that URL.** It is a credential: anyone holding it can post to the channel. If it leaks,
delete the webhook in Discord and create a new one.

## What the embed contains

- Title and description from your templates (`{head}` is stripped: the 8×8 face is chat-only).
- Fields: product, amount, provider, product id, player, transaction id.
- Player thumbnail resolved from the Minecraft UUID (no API key needed).
- Footer with server name and local purchase time.
- Optional store link line from `store-url` / `store-label`.

## Reliability

| Behaviour | Detail |
|---|---|
| Independent of Minecraft | the announcement filters never suppress Discord |
| Cannot affect rewards | delivery state is stored in its own table; a failure never changes the transaction |
| Rate limits | HTTP 429 → wait `retry_after` from the response |
| Backoff | 1s, 2s, 4s … capped at 60s, plus jitter |
| Hard failures | 401/403/404 disable delivery with a single warning (bad URL) |
| Bounds | `queue-capacity` limits memory; excess announcements are dropped, the purchase is untouched |
| Timeouts | `timeout-ms` per request |
| Privacy | the webhook URL is never written to logs |

Check delivery state with `/sd status` (delivered / failed counters) and `/sd transaction <id>`
(per-transaction delivery row).
