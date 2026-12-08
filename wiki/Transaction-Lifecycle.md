# Transaction Lifecycle

What happens between "the customer clicked pay" and "the rank is on their account".

## The pipeline

```
 Store
   │  POST signed webhook
   ▼
 1. HTTP layer        size limit → path → provider lookup
   ▼
 2. Verification      HMAC signature (constant time) → replay window → sender IP (if configured)
   ▼
 3. Parsing           provider-specific mapper → normalized Transaction + event kind
   ▼
 4. Idempotency       (provider, transaction_id) unique + webhook event id
   ▼
 5. Persistence       SQLite row written BEFORE any reward runs
   ▼
 6. Processing queue  worker picks it up
   ▼
 7. Rewards           rule selection → operations persisted → execution
   ▼
 8. Announcements     Minecraft chat/title/action bar
   ▼
 9. Discord           queued delivery, independent of step 8
```

Steps 5 onwards are durable. A crash after step 5 resumes on the next start; a crash after step 7 does not
re-deliver what already ran.

## States

| State | Meaning |
|---|---|
| `RECEIVED` | stored, not yet processed |
| `VALIDATED` | normalized and accepted |
| `PROCESSING` | a worker is delivering rewards |
| `COMPLETED` | all reward operations succeeded |
| `PARTIAL` | some operations succeeded, some failed permanently |
| `FAILED` | nothing succeeded |
| `REFUNDED` | a refund was received; revocation applied per rule |
| `CHARGEDBACK` | a chargeback or lost dispute was received |
| `REVOKED` | the reward was explicitly revoked |
| `CANCELLED` | abandoned or rejected before completion |

Inspect any of them with `/sd transaction <provider>:<id>`.

## Event kinds

| Kind | Trigger | Reward effect |
|---|---|---|
| `PURCHASE` | `ORDER_APPROVED`, `payment.completed` (status 1) | rewards delivered |
| `REFUND` | `ORDER_REFUNDED`, Tebex status 2/21 | revocation (`on-refund`) |
| `CHARGEBACK` | `ORDER_CHARGEDBACK`, Tebex status 3 or `payment.dispute.lost` | revocation (`on-chargeback`) |
| `SUBSCRIPTION_STARTED` | `recurring-payment.started` | rewards delivered |
| `SUBSCRIPTION_RENEWED` | `recurring-payment.renewed` | rewards delivered again (new charge) |
| `SUBSCRIPTION_ENDED` | `recurring-payment.ended` | revocation (`on-subscription-end`) |
| `SUBSCRIPTION_CANCELLATION_REQUESTED` | `recurring-payment.cancellation.requested` | **no** revocation by default — the paid period still runs |
| `SUBSCRIPTION_CANCELLATION_ABORTED` | `...cancellation.aborted` | informational |
| `REJECTED` / `ABANDONED` | CentralCart equivalents | stored, no reward |

## How duplicates are avoided

Three independent layers:

1. **Signature** — a request that is not signed with the secret is rejected before touching the database.
2. **Transaction identity** — `(provider, transaction_id)` has a unique index. A replayed webhook hits the
   existing row, is acknowledged with `200`, and does nothing.
3. **Webhook event id** — the provider's own event id is recorded, so a store that changes its transaction
   id but resends the same event is still deduplicated.

Reward operations add a fourth layer: each operation is persisted with a state before it executes, so a
retry after a crash or a manual `/sd retry` never re-runs an operation that already succeeded.

A renewal, by contrast, is a genuinely new charge: its key includes the charge timestamp and charge
transaction id, so each month grants rewards and a replay of the same renewal does not.

## Reversals that arrive early

A refund can arrive before the purchase webhook was processed. It is stored as a pending reversal, applied
as soon as the purchase lands, and the final state reflects both. You do not need to order the webhooks.

## Refunds, chargebacks and cancellation

- A refund or chargeback sets the transaction to `REFUNDED` / `CHARGEDBACK` and runs the rule's revocation
  commands. The purchase record stays — history is append-only, not rewritten.
- A **cancellation request** changes nothing by default (`on-cancellation: false`): the customer paid until
  the end of the period. A subscription **end** does revoke, when configured.
- Revocation is idempotent: the same refund delivered twice removes the rank once.

## Ambiguous operations

If the server stops while a command is executing, SDonations cannot know whether the command took effect.
It records the operation as **AMBIGUOUS** rather than guessing and re-running (which could double-grant a
rank). `/sd status` counts them and `/sd transaction <id>` shows them; resolve manually if needed.

## Failed deliveries

An operation that exhausts `processing.max-attempts` is `FAILED` with its last error. Fix the cause, then:

```
/sd retry <provider>:<id>
```

Only the failed operations are attempted again.

---

<sub>Developed by tybakk (salkile).</sub>
