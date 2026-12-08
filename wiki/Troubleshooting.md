# Troubleshooting

Work from the top: most reports are one of the first four.

## First three commands

```
/sd status          → is everything running?
/sd providers       → is my store connected?
/sd history         → did the purchase arrive at all?
```

If `/sd status` does not exist, the plugin is not enabled — go to the next section.

---

## Plugin fails to load

Read the **first** `[SDonations]` line after `Enabling`; the reason is there.

| Console line | Cause | Fix |
|---|---|---|
| `Unsupported class file major version` / `UnsupportedClassVersionError` | server is not on Java 25 | upgrade Java; Paper 26.x requires it |
| `could not open its database` | `plugins/SDonations/` not writable, or the `.db` file is corrupt | check permissions/ownership, restore a backup |
| `Configuration: …` warnings then disabled | malformed YAML | the warning names the file and key |
| `Unknown/missing dependency` | you installed the **API** jar instead of the plugin jar | install `SDonations-<version>.jar` |
| nothing at all in the log | the jar is not in `plugins/`, or the server never restarted | `ls plugins/` and restart |

Two copies of the plugin (`SDonations-1.0.0.jar` and `SDonations-1.0.1.jar`) produce undefined behaviour.
Delete the old one.

## Invalid webhook signature

| Provider | Signature |
|---|---|
| CentralCart | `x-centralcart-signature` = HMAC-SHA256(secret, `timestamp.body`) |
| Tebex | `X-Signature` = HMAC-SHA256(secret, hex(SHA256(rawBody))) |
| CraftingStore | `X-Signature` = HMAC-SHA256(secret, rawBody) |

Causes, in order of frequency:

1. **Wrong secret.** The webhook secret is not your store API key. Copy it from the webhook/endpoint screen.
2. **A proxy rewrote the body.** Any added whitespace, JSON re-encoding or gzip re-compression invalidates the
   HMAC. Disable body rewriting for that path.
3. **Clock skew** (CentralCart and any timestamped signature): sync NTP, or raise
   `webhooks.signature-tolerance-seconds`.
4. **Two plugins listening** on the same path — check for a leftover old jar or another webhook plugin.

Test the listener without a signature:

```bash
curl -i -X POST https://your-domain/sdonations/webhook/tebex -d '{}'
```

`401`/`400` means the listener is alive and rejecting — correct. `404` means the path is wrong.

## Provider sends an unsupported payload

The console logs the event/kind and what was ignored. Common ones:

- `ORDER_CREATED` / `ORDER_UPDATED` (CentralCart) — acknowledged and ignored on purpose, because acting on them
  as well as `ORDER_APPROVED` would reward twice.
- `payment.declined`, `payment.dispute.opened/won` (Tebex) — logged, no reward change.
- A CraftingStore payload missing both `in_game_name` and `uuid` — rejected with `400`.

If a payload is rejected as malformed, open an issue with the **redacted** body (remove names, emails and
ids).

## Duplicate transaction

Symptom: console says the transaction already exists, but you expected a new reward.

This is the protection working. Investigate whether the store resent the same webhook (normal) or generated
a new transaction id for the same money (a store-side retry that is indistinguishable from a new charge).

```
/sd transaction <provider>:<id>
```

shows one row per money movement. If you genuinely need to reward again, create a real new purchase — do not
edit the database.

## Player not found

- The store sent a name that does not match any player (`Salkile` vs `salkile` is fine; `Salkile_` is not).
- Offline-mode server and the player has never joined: with `players.require-known-player: false` the purchase
  is stored and the reward is deferred until the first join.
- The store sent a UUID for a **different** account (test purchases often use a placeholder name).

## Skin unavailable

```
/sd test skin <player>
```

prints the UUID, whether the result is real or the placeholder, and a rendered face. If the console shows
`No skin could be resolved for …`:

1. Can the server reach `https://api.mojang.com` and `https://textures.minecraft.net`?
2. Is `skin.enabled: true`?
3. Bedrock player? They need Floodgate and a joined session.

Full detail: [Skin Renderer](Skin-Renderer#diagnosing-a-missing-face).

## Discord webhook failure

| Log | Cause |
|---|---|
| `401`/`403` | webhook deleted or recreated — re-copy the URL |
| `404` | wrong id/token |
| `429` | rate limited — the queue and backoff handle it; check `queue-capacity` |
| timeouts | DNS/firewall; the delivery is retried, purchase is unaffected |

```
/sd test discord      → sends a test embed
/sd status            → delivered/failed counters
```

## Reward not delivered

```
/sd rewards                       → did any rule match?
/sd transaction <provider>:<id>   → per-operation state and error
/sd retry <provider>:<id>         → re-run the failures
```

Typical causes: product id mismatch, rule disabled, `min-amount` too high, the command plugin is not
installed, or the command needs a permission the console does not have.

## Database issue

- **Locked / busy:** raise `sqlite.busy-timeout-ms`. Do not run a second process on the same file (no network
  shares, no sync clients like Dropbox on the folder).
- **Corrupt:** stop the server and restore `sdonations.db` from backup. The schema migrates forward
  automatically, but not backward — do not point an older plugin at a newer database.
- **Disk full:** SQLite needs free space for the WAL journal; transactions are rejected when writes fail.

## Queue saturation

```
/sd queue
/sd status
```

`rejected` climbing means the queue is full, usually because rewards are slow or a command hangs. Check
`processing.command-timeout-seconds`, look for a plugin whose command blocks, and consider raising
`reward-queue-capacity` only after the root cause is fixed. Queue growth with no `processed` movement almost
always means one stuck command.

## Incorrect configuration

Every startup logs `Configuration: …` warnings naming the file and the key. `/sd reload` applies fixes
without a restart. Keys that need a restart: `webhooks.port`, `webhooks.bind-address`, `storage.*`.

`sdonations.db` and the whole folder can be safely copied while the server is stopped — do that before
changing `retention-days`.

---

<sub>Developed by tybakk (salkile).</sub>
