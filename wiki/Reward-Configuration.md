# Reward Configuration

`rewards.yml` decides what a purchase actually does on your server. It is the only place commands come from
— a webhook payload can never inject a command.

## The shape of a rule

```yaml
rules:
  <rule name>:
    enabled: true
    product-ids: ["vip_gold"]        # empty = every product
    product-names: ["VIP Ouro"]      # matched case-insensitively, * wildcards allowed
    providers: ["tebex"]             # empty = every provider
    min-amount: 0                    # rule applies at or above this amount
    commands: { … }
    revocation: { … }
```

Rule selection: **every** matching rule contributes its commands, in file order. A catch-all rule
(`global`) can therefore send a thank-you message while a specific rule grants the rank.

## Command authoring styles

Two styles, both valid — use whichever reads better:

```yaml
commands:
  - "give {player} diamond 10"                       # console, immediate
  - type: MESSAGE                                    # MiniMessage to the player
    payload: "<gold>Thanks for supporting the server!</gold>"
  - type: CONSOLE                                    # console, delayed
    payload: "kit vip {player}"
    delay-seconds: 300
    offline: QUEUE
```

```yaml
commands:
  vip:    { command: "lp user {player} parent add vip", offline: QUEUE }
  thanks: { type: MESSAGE, command: "<green>Thanks!</green>" }
```

A leading `/` is optional.

| Type | Runs as | Notes |
|---|---|---|
| `CONSOLE` (default) | server console | use for permission plugins, economy, kit plugins |
| `MESSAGE` | a chat message to the player | MiniMessage; nothing executes |

## Offline players

```yaml
players:
  allow-offline: true            # keep reward for offline buyers
  require-known-player: false    # do not reject first-time buyers
```

Per command:

| Policy | Behaviour |
|---|---|
| `QUEUE` (default) | deferred until the player joins; delivered within seconds of login |
| `RUN` | executed immediately even if offline — use for commands that accept offline names (LuckPerms group assignment, database-backed balance) |

Deferred rewards survive restarts: they are persisted and resumed by the startup recovery pass.

If your store sends only a player **name** and the player has never joined, SDonations cannot resolve a
UUID. With `require-known-player: false` the purchase is still stored and the reward is deferred; it is
delivered after the player's first join.

## Placeholders

```
{player} {uuid} {product} {product_id} {product_names} {quantity}
{amount} {amount_raw} {currency} {provider} {provider_name}
{transaction_id} {server} {date} {time} {status} {kind}
```

Values are substituted as text. A player name containing characters that are valid in a command is the
operator's risk to manage — which is why commands and their placeholders are configured only by you, never
taken from a store payload.

## Delays

`delay-seconds` schedules the command without holding a worker. Delayed operations are persisted, so a
restart in the middle does not lose them. An operation that was interrupted mid-execution is marked
**ambiguous** rather than blindly re-run, and appears in `/sd status` as
`Ambiguous operations: N`.

## Failure, recovery and retry

- Each operation retries up to `processing.max-attempts` with exponential backoff
  (`base-retry-seconds` → `max-retry-seconds`).
- After the last attempt it is marked `FAILED` and counted in `/sd status`.
- Fix the cause (wrong plugin name, permission, missing player) and run `/sd retry <id>` — the retry runs only
  the failed operations, never the ones that already succeeded.
- `/sd transaction <id>` shows each operation and its state.

## Revocation (refunds, chargebacks, subscriptions)

```yaml
revocation:
  enabled: true
  on-refund: true
  on-chargeback: true
  on-subscription-end: true
  on-cancellation: false        # the paid period is still running
  notify-player: true
  notify-admins: true
  revoke:
    rank: { command: "lp user {player} parent remove vip_gold", offline: RUN }
```

Revocation commands mirror the grant: they should undo exactly what was granted. Revocation is itself
idempotent — a refund webhook replayed twice removes the rank once.

## Safe configuration examples

**LuckPerms rank, kept for offline buyers**

```yaml
rules:
  vip_gold:
    product-ids: ["vip_gold"]
    commands:
      rank: { command: "lp user {player} parent add vip_gold", offline: QUEUE }
    revocation:
      enabled: true
      revoke:
        rank: { command: "lp user {player} parent remove vip_gold", offline: RUN }
```

**Economy credit with a delay, and a thank-you message**

```yaml
rules:
  coins:
    product-ids: ["coins_1000"]
    commands:
      money:
        command: "eco give {player} 1000"
        delay-seconds: 10
        offline: QUEUE
      thanks:
        type: MESSAGE
        command: "<green>You received <white>1000 coins</white>!</green>"
```

**Catch-all for every purchase**

```yaml
rules:
  global:
    enabled: true
    commands:
      thanks:
        type: MESSAGE
        command: "<green>Thanks for supporting {server}!</green>"
```

## Why didn't my reward run?

```
/sd rewards
```

prints every rule, whether it is enabled, and how many transactions it matched. Then:

```
/sd history                    → find the transaction
/sd transaction <provider>:<id> → shows the matched rule, each command and its state
```

The three usual causes:

1. **Product id mismatch.** The store sends `vip` but the rule says `vip_gold`. Align the rule or use
   `product-aliases`.
2. **Rule disabled or `min-amount` too high.**
3. **Command failed.** The transaction detail shows the error from the command runner.

---

<sub>Developed by tybakk (salkile).</sub>
