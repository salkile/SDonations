# Architecture

## Layered view

```
                ┌──────────────────────────────┐
 store webhooks │  WebhookServer (JDK HttpServer)│  401/404/413 guards, proxy handling
                └──────────────┬───────────────┘
                               │ StoreConnector#handle (provider-specific verification)
                ┌──────────────▼───────────────┐
                │  ConnectorManager            │  built-in + extension connectors
                └──────────────┬───────────────┘
                               │ PurchaseEvent (normalized, provider-agnostic)
                ┌──────────────▼───────────────┐
                │  TransactionProcessor        │  validate → dedupe → persist → route
                └───────┬───────────────┬──────┘
                        │               │
        ┌───────────────▼──────┐   ┌────▼─────────────────┐
        │  RewardEngine        │   │  RevocationEngine    │
        │  (persist → execute) │   │  (reversal rules)    │
        └───────────┬──────────┘   └──────────────────────┘
                    │ completed
        ┌───────────▼────────────┐   ┌──────────────────────┐
        │  AnnouncementService   │   │  DiscordDelivery     │  independent of filters
        │  + CachingSkinRenderer │   └──────────────────────┘
        └────────────────────────┘
                    │
              ┌─────▼─────┐
              │  Storage  │  SQLite (WAL), schema v6
              └───────────┘
```

## Why these boundaries

- **Connectors only parse and verify.** They never touch storage or rewards, so one failing provider
  cannot affect another, and a new provider needs no core change.
- **The core only sees `PurchaseEvent`.** Provider payloads never leak into reward or announcement code.
- **Rewards are persisted before they run.** That single decision makes replays, restarts and crashes
  safe: the operation row is the source of truth, not an in-memory flag.
- **Side deliveries are separated.** Announcements and Discord have their own queues and history; their
  failures cannot change a transaction's status. This is what prevents "announcement failed → reward
  delivered twice" and "Discord down → purchase cancelled".

## Transaction lifecycle

```
RECEIVED → (validate) → QUEUED → PROCESSING → COMPLETED
                                   │           PARTIAL      (some operations failed)
                                   │           RETRY_PENDING(deferred/backoff)
                                   │           FAILED       (all operations failed)
REFUND / CHARGEBACK / SUBSCRIPTION_ENDED → REFUNDED / REVOKED
cancellation requested → COMPLETED (informational, rewards kept)
unknown transaction reversal → AWAITING_PURCHASE (applied when the purchase arrives)
```

## Idempotency

| Level | Key |
|---|---|
| Transaction | `provider + transaction_id` (unique index) |
| Webhook event | `provider + event_id` (unique index) |
| Reward operation | `transaction row + rule + operation id` (unique index) |
| Delivery | `transaction row + channel` (unique index) |
| Tebex renewal | subscription reference + charge timestamp + charge id |

## Concurrency

- SQLite runs on a single dedicated daemon thread (WAL, `busy_timeout`); callers receive futures.
- One processing queue with a bounded capacity; a full queue rejects the event so the store retries.
- Reward execution uses a small worker pool; command dispatch hops to the main thread (Bukkit
  requirement) with a watchdog timeout.
- Configuration is an immutable `Settings` snapshot swapped atomically on reload; running tasks keep the
  snapshot they started with.
- Skin lookups and HTTP calls use a bounded IO pool and a semaphore; only `textures.minecraft.net`
  textures are accepted.

## Schema (v6)

| Table | Purpose |
|---|---|
| `transactions` | normalized transactions, state, note, subscription reference |
| `reward_operations` | per-command state, attempts, backoff, ambiguity marker |
| `reversals` | refund/chargeback/subscription-end history (may precede the purchase) |
| `webhook_events` | provider event dedup record |
| `deliveries` | Discord (and future channel) delivery state |
| `metadata` | reserved for future use |

Migrations are additive and run inside a transaction with an explicit `PRAGMA user_version`. A database
created by a newer version is refused rather than downgraded.

## Failure matrix

| Failure | Behaviour |
|---|---|
| Player offline | rewards with `offline: QUEUE` deferred, delivered on join |
| Webhook replayed | duplicate detected, HTTP 200 returned, nothing re-executed |
| Refund before purchase | reversal stored, applied when the purchase arrives |
| Provider unreachable | nothing to do server-side; the store retries its webhook |
| Discord unavailable | bounded retry, purchase unaffected |
| Skin unavailable | cached fallback face, announcement still sent |
| Reward command fails | operation retried with backoff, `PARTIAL` status, `/sd retry` |
| Server restarts mid-execution | operation marked `AMBIGUOUS`, never silently re-run |
| Queue full | event rejected with 5xx so the store retries later |
