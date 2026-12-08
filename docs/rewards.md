# Reward configuration

Rewards live in `rewards.yml`. A rule is selected by product id, product name, provider and minimum
amount, and **every matching rule contributes its commands**.

## Rule anatomy

```yaml
rules:
  vip_gold:
    enabled: true
    product-ids: ["vip_gold", "vip-ouro"]     # case-insensitive, * wildcards
    product-names: ["VIP Ouro"]               # optional
    providers: ["centralcart", "tebex"]       # empty = every provider
    min-amount: 0
    commands:
      rank:   { command: "lp user {player} parent add vip_gold", offline: RUN }
      money:  { command: "eco give {player} 100000" }
      delay:  { command: "kit vip {player}", delay-seconds: 300 }
      thanks: { type: MESSAGE, command: "<gold>Thanks for supporting {server}!</gold>" }
    revocation:
      enabled: true
      on-refund: true
      on-chargeback: true
      on-subscription-end: true
      on-cancellation: false
      notify-player: true
      notify-admins: true
      revoke:
        rank: { command: "lp user {player} parent remove vip_gold", offline: RUN }
```

Two authoring styles are accepted:

```yaml
commands:
  - "give {player} diamond 10"                       # console command, immediate
  - type: MESSAGE
    payload: "<green>Thanks!</green>"
```

## Placeholders

| Placeholder | Value |
|---|---|
| `{player}`, `{player_name}` | in-game name from the store |
| `{uuid}` | resolved UUID (empty when unknown) |
| `{product}`, `{products}` | product name(s) |
| `{product_id}`, `{product_ids}` | product id(s) |
| `{quantity}` | total quantity |
| `{amount}`, `{amount_raw}` | formatted / raw amount |
| `{currency}` | currency code |
| `{provider}`, `{provider_name}` | provider key / display name |
| `{transaction_id}` | provider transaction id |
| `{server}`, `{date}`, `{time}` | from configuration |
| `{status}`, `{kind}` | transaction state |

`%player%` style is accepted as well.

## Reward types

| Type | Behaviour |
|---|---|
| `CONSOLE` (default) | dispatches the payload as the console; a leading `/` is optional |
| `MESSAGE` | sends the payload to the player as MiniMessage; requires the player online |
| extension type | any type registered through the public API (see [api.md](api.md)) |

## Offline players and delays

```yaml
players:
  allow-offline: true
```

- `offline: QUEUE` (default) — the operation waits until the player joins. Pending rewards are delivered
  on `PlayerJoinEvent` and announced in chat.
- `offline: RUN` — run immediately even if the player is offline. Use it for commands that accept
  offline names (LuckPerms, balances stored in a database).
- `delay-seconds` — the operation is persisted with a future `available_at` and picked up by the
  recovery pass or its own scheduled retry.

## Failure handling

- Every operation is stored **before** execution, with a unique `(transaction, rule, operation)` key.
- A failure marks only that operation: the retry policy applies exponential backoff
  (`processing.max-attempts`, `base-retry-seconds`, `max-retry-seconds`), and the operation is re-queued
  automatically.
- Completed operations are never re-run and never downgraded by a later failure.
- If the server stops while an operation is executing, it becomes **AMBIGUOUS** on the next start
  instead of being executed again — automatic recovery could duplicate a reward. `/sd transaction <id>`
  lists ambiguous operations; `/sd retry <id>` re-queues them once you have decided.

## Revocation semantics

| Event | Default | Why |
|---|---|---|
| Refund | revoke | the money was returned |
| Chargeback | revoke | disputed and lost |
| Subscription ended | revoke | the paid period is over |
| Cancellation requested | **keep** | the customer already paid for the running period; the provider sends `recurring-payment.ended` afterwards |
| Purchase | never | — |

Set `revocation.enabled: false` to keep rewards after a refund; the reversal is still recorded in the
transaction history for audit.
