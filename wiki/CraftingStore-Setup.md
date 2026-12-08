# CraftingStore Setup

Complete walkthrough for connecting a [CraftingStore](https://craftingstore.net) store. Reference:
<https://docs.craftingstore.net> (webhook configuration).

## 1. Where to find the credentials

CraftingStore is different from the other two providers: **you write the webhook payload yourself** in the
dashboard. The secret is shown in the webhook screen and is what signs the request.

In the CraftingStore dashboard: **Webhooks → Add webhook**.

## 2. Configure CraftingStore

1. **URL:** `https://your-domain/sdonations/webhook/craftingstore`
2. **Secret:** shown in the same screen; copy it.
3. **Payload:** choose which fields to send. SDonations reads these:

| Field | Required | Meaning |
|---|---|---|
| `transaction_id` | recommended | idempotency key; without it the plugin falls back to a content hash |
| `in_game_name` | yes (or `uuid`) | the player to reward |
| `uuid` | yes (or `in_game_name`) | preferred over the name when present |
| `price` | recommended | amount; defaults to `0` when absent |
| `currency` | optional | defaults to `BRL` |
| `package_id` / `package_name` | recommended | product id used by `rewards.yml` |
| `timestamp` | optional | stored as the purchase time when present |
| `gateway` | optional | recorded for diagnostics |

Example payload template:

```json
{
  "transaction_id": "{transaction_id}",
  "in_game_name": "{in_game_name}",
  "uuid": "{uuid}",
  "package_id": "{package_id}",
  "package_name": "{package_name}",
  "price": "{price}",
  "currency": "BRL",
  "timestamp": "{timestamp}"
}
```

## 3. Configure SDonations

```yaml
# connectors.yml
providers:
  craftingstore:
    enabled: true
    secret: "the-secret-from-the-webhook-screen"
    path: "/sdonations/webhook/craftingstore"
```

```
/sd reload
/sd providers         # CraftingStore — ready
```

## 4. Register the webhook

Save the webhook in the CraftingStore dashboard, then use its test button. The console should print
`Webhook accepted: craftingstore …`.

## 5. Signature validation

`X-Signature = HMAC-SHA256(secret, rawBody)`, hex, compared in constant time against the raw body exactly
as received. The JSON is parsed only after the signature matches.

Unlike CentralCart there is no timestamp in the signature, so the replay window does not apply. Duplicate
protection uses `transaction_id` (or a content hash when the dashboard does not send one).

## 6. Product mapping

`package_id` (or `package_name` when no id is sent) becomes the SDonations product id:

```yaml
rules:
  vip:
    product-ids: ["vip_gold"]
    commands:
      rank: { command: "lp user {player} parent add vip_gold", offline: QUEUE }
```

If CraftingStore only sends display names, match on the name instead:

```yaml
rules:
  vip:
    product-names: ["VIP Ouro"]
```

## 7. Sender IPs

CraftingStore does not publish its sender IPs, so `require-craftingstore-source-ip` is `false` by default and
`craftingstore-sender-ips` is empty. If you learn the addresses your store posts from, you can enable the
check — it is an extra layer, and the signature is what actually authenticates the request.

## 8. Test it

1. Test button in the dashboard.
2. Cheap real purchase.
3. `/sd history` → `/sd transaction craftingstore:<transaction_id>`.
4. `/sd rewards` to confirm the rule matched.

Without the store: `/sd simulate craftingstore <player> vip_gold 49.90 BRL`.

## 9. Known limitations

**CraftingStore does not send refund or chargeback webhooks.** This is a provider limitation, not a plugin
configuration issue, and it is not hidden anywhere in this documentation:

- A refund made in the CraftingStore panel produces **no** webhook, so SDonations cannot revoke the reward
  automatically and the transaction stays `COMPLETED`.
- If you need revocation, do it manually (permissions plugin, `/sd transaction <id>` shows the transaction)
  or mirror refunds from another channel.
- Any guide claiming CraftingStore refunds are handled automatically by webhooks is wrong.

## 10. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| `invalid signature` | secret mismatch, or the payload template was changed after copying the secret | re-copy both |
| `400 missing player` | neither `in_game_name` nor `uuid` in the payload | add one to the template |
| Reward for the wrong product | `package_id` not sent, matched on a display name | send `package_id` |
| Same purchase rewarded twice | store resends with a new `transaction_id` | make the template send the real transaction id |
| Nothing arrives | webhook not saved/enabled in the dashboard | save and use the test button |

---

<sub>Developed by tybakk (salkile).</sub>
