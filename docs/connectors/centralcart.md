# CentralCart

Reference: <https://docs.centralcart.com/api-reference/webhooks>

## 1. Create the webhook

CentralCart dashboard → **Configurações → Webhooks → Novo webhook**.

- **URL**: `https://your-domain/sdonations/webhook/centralcart` (or `http://your-ip:8089/...`)
- **Events**: subscribe to `ORDER_APPROVED`, `ORDER_REFUNDED`, `ORDER_CHARGEDBACK`,
  `ORDER_REJECTED` and `ORDER_ABANDONED`. `ORDER_CREATED` / `ORDER_UPDATED` are optional: they are
  acknowledged and ignored, because acting on them would deliver rewards twice.
- **Secret**: copy the generated secret.

## 2. Configure SDonations

```yaml
# connectors.yml
providers:
  centralcart:
    enabled: true
    secret: "your-secret-here"
```

```yaml
# config.yml
webhooks:
  signature-tolerance-seconds: 300   # replay window
```

## 3. Verify

```bash
/sd reload
/sd providers        # CentralCart — ready
```

Make a test purchase (or use CentralCart's webhook test). The console logs
`Accepted centralcart PURCHASE from <player> …` and `/sd history` shows the transaction.

## Security model

| Control | Implementation |
|---|---|
| Signature | `x-centralcart-signature = HMAC-SHA256(secret, "<timestamp>.<raw body>")`, hex, constant-time compare |
| Replay | `x-centralcart-timestamp` must be within `signature-tolerance-seconds` |
| Duplicate delivery | `provider + internal_id` unique index; the `id` event field is also recorded |
| Size limit | `webhooks.max-body-bytes` |

## Field mapping

| CentralCart | SDonations |
|---|---|
| `data.internal_id` | transaction id (idempotency key) |
| `data.client_identifier` | player name |
| `data.price`, `data.currency` | amount and currency |
| `data.packages[].package_id`, `name`, `quantity`, `price` | products |
| `data.created_at` | purchase timestamp |
| `event.id` | webhook event id (dedup record) |

`ORDER_APPROVED` → purchase. `ORDER_REFUNDED` → refund (revocation). `ORDER_CHARGEDBACK` → chargeback
(revocation). `ORDER_REJECTED` / `ORDER_ABANDONED` → cancelled, no rewards.
