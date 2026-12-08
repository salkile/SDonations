# Tebex

Reference: <https://docs.tebex.io/developers/webhooks/overview>

## 1. Create the endpoint

Tebex creator panel → **Developers → Webhooks → Endpoints → Add Endpoint**.

- **URL**: `https://your-domain/sdonations/webhook/tebex`
- **Events**: `payment.completed`, `payment.refunded`, `payment.dispute.*`,
  `recurring-payment.started`, `recurring-payment.renewed`, `recurring-payment.ended`,
  `recurring-payment.cancellation.requested`, `recurring-payment.cancellation.aborted`.
- Click **Add**, then **Validate**. SDonations answers the `validation.webhook` with
  `{"id":"<webhook id>"}` and HTTP 200, which is exactly what Tebex requires.

## 2. Configure SDonations

```yaml
# connectors.yml
providers:
  tebex:
    enabled: true
    secret: "webhook secret from Developers > Webhooks > Endpoints"
```

## 3. Verify

```bash
/sd reload
/sd providers           # Tebex — ready
```

Use **Send Test** in the Tebex panel to fire a real signed webhook.

## Security model

| Control | Implementation |
|---|---|
| Signature | `X-Signature = HMAC-SHA256(secret, SHA256(raw body))`, hex, constant-time compare |
| Sender IP | only `18.209.80.3` and `54.87.231.232` unless disabled or a trusted proxy is configured |
| Duplicate delivery | `provider + transaction id`; repeat webhooks are acknowledged and ignored |
| Proxy handling | `X-Forwarded-For` honoured only for peers listed in `webhooks.trusted-proxies` |

The body is hashed **exactly as received**; the JSON is parsed only after the signature matches.

## Event semantics

| Tebex event | Kind | Reward effect |
|---|---|---|
| `payment.completed` (status 1) | `PURCHASE` | rewards delivered |
| `payment.completed` with status 2 / 21 | `REFUND` | revocation according to configuration |
| `payment.completed` with status 3 | `CHARGEBACK` | revocation according to configuration |
| `payment.declined` / status 18 | — | logged, nothing delivered |
| `payment.dispute.opened/won/closed` | — | logged, no reward change |
| `payment.dispute.lost` | `CHARGEBACK` | revocation |
| `recurring-payment.started` | `SUBSCRIPTION_STARTED` | rewards delivered |
| `recurring-payment.renewed` | `SUBSCRIPTION_RENEWED` | rewards delivered again (distinct idempotency key per renewal) |
| `recurring-payment.ended` | `SUBSCRIPTION_ENDED` | revocation |
| `recurring-payment.cancellation.requested` | `SUBSCRIPTION_CANCELLATION_REQUESTED` | **no revocation** by default: the paid period is still running |
| `recurring-payment.cancellation.aborted` | `SUBSCRIPTION_CANCELLATION_ABORTED` | informational |

## Idempotency detail

A renewal is a genuinely new charge, so its identity is
`<subscription reference>:<charge timestamp>:<charge transaction id>`. A replayed renewal webhook maps to
the same key and is ignored; next month's renewal maps to a different key and delivers again. The
original payment keeps `tbx-…` as its key.
