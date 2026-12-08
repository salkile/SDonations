# CraftingStore

Reference: <https://help.craftingstore.net/premium-features/webhooks/> (Gold plan required)

CraftingStore does not send a fixed payload: you define the JSON template in the dashboard. SDonations
reads a documented set of field names, so use this template.

## 1. Create the webhook

CraftingStore dashboard → **Webhooks → New webhook**.

- **URL**: `https://your-domain/sdonations/webhook/craftingstore`
- **Secret**: generate/copy the secret.
- **Payload** (minified, exactly one line):

```json
{"transaction_id":"{transaction_id}","in_game_name":"{in_game_name}","uuid":"{uuid}","price":"{price}","payment_name":"{payment_name}","currency":"BRL","timestamp":"{timestamp}","gateway":"{gateway}"}
```

`currency` and `gateway` are optional. If your store can emit an unformatted number, prefer that — the
default `{price}` may look like `R$ 24,90`, which SDonations parses into `24.90`.

## 2. Configure SDonations

```yaml
# connectors.yml
providers:
  craftingstore:
    enabled: true
    secret: "same secret as in CraftingStore"
```

## 3. Verify

```bash
/sd reload
/sd providers        # CraftingStore — ready
```

Then trigger a real (or free) purchase in the store. Manual dashboard payments do **not** fire webhooks.

## Security model

| Control | Implementation |
|---|---|
| Signature | `X-Signature = HMAC-SHA256(secret, raw body)`, hex, constant-time compare |
| Sender IP | disabled by default (CraftingStore publishes no addresses); enable it with `require-craftingstore-source-ip` and your verified CIDRs |
| Duplicate delivery | `provider + transaction_id` |

## Field mapping

| Template field | Usage |
|---|---|
| `transaction_id` | transaction id (required) |
| `in_game_name` | player name (required) |
| `uuid` | player UUID when it is a real Minecraft UUID |
| `price` | amount, formatted strings accepted |
| `payment_name` | combined product name; split on commas into products |
| `timestamp` | unix seconds (or any ISO-8601 value) |
| `type` (optional) | `refunded` / `cancelled` when your deployment sends state changes |

Because CraftingStore only fires webhooks for completed payments, refunds are handled by the store's own
chargeback commands or manually — SDonations will not receive a refund event it cannot be sent.
