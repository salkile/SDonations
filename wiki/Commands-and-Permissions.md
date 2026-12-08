# Commands and Permissions

All commands are under `/sd` (aliases: `/sdonations`). Every message they print is configurable in
`messages.yml`.

## Commands

| Command | Permission | What it does |
|---|---|---|
| `/sd help` | `sdonations.admin` | command list |
| `/sd version` | `sdonations.admin` | plugin, API and schema versions |
| `/sd status` | `sdonations.admin` | storage, listener, queues, Discord, skin renderer, debug state |
| `/sd providers` | `sdonations.providers` | each provider: `ready`, `disabled`, or `not ready` with the reason |
| `/sd queue` | `sdonations.queue` | pending transaction and reward work |
| `/sd history [page]` | `sdonations.history` | recent transactions |
| `/sd transaction <id\|provider:id>` | `sdonations.history` | one transaction: state, products, matched rule, every reward operation and its result |
| `/sd retry <id\|provider:id>` | `sdonations.retry` | re-runs only the **failed** operations of that transaction |
| `/sd rewards` | `sdonations.rewards` | every reward rule, enabled state and how many transactions matched |
| `/sd simulate <provider> <player> <product_id> [amount] [currency]` | `sdonations.simulate` | injects a fake transaction through the **real** pipeline |
| `/sd test <provider\|discord\|skin> [player]` | `sdonations.test` | sends a provider test payload, a Discord test embed, or a skin diagnostic |
| `/sd test simulate [amount] [product_id]` | server operator (`isOp`), player only | **announcement preview** — renders a purchase with your own skin, nothing else |
| `/sd debug` | `sdonations.debug` | toggles verbose logging at runtime |
| `/sd reload` | `sdonations.reload` | re-reads every configuration file |

`sdonations.admin` grants all of the above.

## Permissions

| Permission | Default | Effect |
|---|---|---|
| `sdonations.admin` | op | all commands |
| `sdonations.reload` | op | `/sd reload` |
| `sdonations.debug` | op | `/sd debug` |
| `sdonations.providers` | op | `/sd providers` |
| `sdonations.queue` | op | `/sd queue` |
| `sdonations.history` | op | `/sd history`, `/sd transaction` |
| `sdonations.retry` | op | `/sd retry` |
| `sdonations.rewards` | op | `/sd rewards` |
| `sdonations.simulate` | op | `/sd simulate` |
| `sdonations.test` | op | `/sd test …` |
| `sdonations.announce.hidden` | false | **hides purchase announcements** from this player (chat, titles, action bar) |

`/sd test simulate` is intentionally an **operator** check (`Player#isOp()`), not a permission: it is a
dangerous-looking command that only ever renders, so it stays with whoever already runs the server.

## Examples

**See what a purchase will look like**

```
/sd test simulate
/sd test simulate 149.90 vip_diamond
```

**Exercise the whole pipeline without a store**

```
/sd simulate tebex Salkile vip_gold 49.90 BRL
/sd history
/sd transaction tebex:tbx-1234
```

This stores a transaction, runs the matching rule and announces it. Discord delivery is queued too. It is
the fastest way to validate `rewards.yml` end to end.

**Find out why a purchase is stuck**

```
/sd status                 → queues, failed counts, ambiguous operations
/sd queue                  → what is waiting
/sd transaction <id>       → per-operation state and error
/sd retry <id>             → re-run just the failures
```

**Check a connector**

```
/sd providers
/sd test tebex             → sends a signed test payload through the real endpoint
/sd test discord           → sends a test embed
/sd test skin Notch        → skin diagnostic with the rendered face
```

**Reload safely**

```
/sd reload
/sd status
```

`/sd reload` re-reads all files. It does not re-bind the webhook port or reopen the database — change those in
the file and restart.

## Tab completion

`/sd` completes subcommands, provider keys, `test` targets and the optional arguments of
`/sd test simulate` (amount and product ids), so you rarely need to remember the exact spelling.

---

<sub>Developed by tybakk (salkile).</sub>
