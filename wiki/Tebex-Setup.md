# Tebex Setup

Complete walkthrough for connecting a [Tebex](https://tebex.io) store. Reference:
<https://docs.tebex.io/developers/webhooks/overview>.

## 1. Create the endpoint

Tebex creator panel → **Developers → Webhooks → Endpoints → Add Endpoint**.

- **URL:** `https://your-domain/sdonations/webhook/tebex`
- **Events:** `payment.completed`, `payment.refunded`, `payment.dispute.*`, `recurring-payment.started`,
  `recurring-payment.renewed`, `recurring-payment.ended`, `recurring-payment.cancellation.requested`,
  `recurring-payment.cancellation.aborted`
- Click **Add**, then **Validate**.

Validation is handled: SDonations answers the `validation.webhook` with `{"id":"<payload id>"}` and HTTP
200, which is exactly what Tebex expects. If validation fails, the signature secret is wrong — not the URL.

## 2. Get the secret

The endpoint screen shows the **webhook secret** for that endpoint. It is used to compute
`X-Signature`, so it must match the value in `connectors.yml`. There is one secret per endpoint; if you
create a second endpoint (staging), it has its own.

## 3. Configure SDonations

```yaml
# connectors.yml
providers:
  tebex:
    enabled: true
    secret: "webhook-secret-from-the-endpoint-screen"
    path: "/sdonations/webhook/tebex"
```

```
/sd reload
/sd providers          # Tebex — ready
```

Use **Send Test** in the panel to fire a real signed webhook before making a purchase.

## 4. How signature verification works

Tebex signs `X-Signature = HMAC_SHA256(secret, hex(SHA256(rawBody)))`.

SDonations:

1. reads the raw body exactly as received, without parsing;
2. computes `SHA256(rawBody)`, hex encodes it;
3. computes `HMAC-SHA256(secret, thatHexString)`;
4. compares with `X-Signature` in constant time;
5. parses the JSON only after the comparison succeeds.

Any transformation of the body in transit (a proxy that rewrites JSON, adds whitespace or re-encodes)
invalidates the signature. If you see `invalid signature` while using a CDN or WAF, disable body rewriting
for that path.

## 5. Sender IPs and proxies

Tebex publishes its senders: `18.209.80.3` and `54.87.231.232`. `config.yml` ships with:

```yaml
webhooks:
  require-tebex-source-ip: true
  tebex-sender-ips: ["18.209.80.3", "54.87.231.232"]
```

| Situation | What to do |
|---|---|
| Plugin directly exposed | keep `require-tebex-source-ip: true` |
| Behind nginx/Caddy/Cloudflare **on the same host** | add the proxy to `trusted-proxies` so the real client IP is read from `X-Forwarded-For` |
| Behind a CDN that hides the client IP | set `require-tebex-source-ip: false` — the signature still authenticates |

Never add a proxy address to `trusted-proxies` unless it is really your proxy: trusting the header from an
untrusted peer lets anyone claim any IP.

## 6. Event semantics

| Tebex event | Kind | Reward effect |
|---|---|---|
| `payment.completed` (status 1) | PURCHASE | rewards delivered |
| `payment.completed` status 2 / 21 (refund / refund pending) | REFUND | revocation per configuration |
| `payment.completed` status 3 | CHARGEBACK | revocation per configuration |
| `payment.declined` / status 18 | — | logged, nothing delivered |
| `payment.dispute.opened/won/closed` | — | logged, no reward change |
| `payment.dispute.lost` | CHARGEBACK | revocation |
| `recurring-payment.started` | SUBSCRIPTION_STARTED | rewards delivered |
| `recurring-payment.renewed` | SUBSCRIPTION_RENEWED | rewards delivered again |
| `recurring-payment.ended` | SUBSCRIPTION_ENDED | revocation |
| `recurring-payment.cancellation.requested` | CANCELLATION_REQUESTED | **no revocation** by default |
| `recurring-payment.cancellation.aborted` | CANCELLATION_ABORTED | informational |

## 7. Refunds and chargebacks

Both are reversals, not new purchases. What happens to the rewarded items is decided in `rewards.yml`:

```yaml
rules:
  vip:
    revocation:
      enabled: true
      on-refund: true
      on-chargeback: true
      on-subscription-end: true
      on-cancellation: false
      revoke:
        rank: { command: "lp user {player} parent remove vip_gold", offline: RUN }
      notify-player: true
      notify-admins: true
```

A refund that arrives **before** the original purchase was processed is stored and applied once the purchase
lands, so the order of webhook delivery does not matter.

## 8. Subscription and cancellation behaviour

- A **cancellation request** does not remove anything: the customer paid until the end of the period.
  `on-cancellation` defaults to `false` for exactly this reason.
- A **renewal** is a new charge and grants rewards again. Its idempotency key is
  `<subscription reference>:<charge timestamp>:<charge transaction id>`, so a replayed renewal webhook is
  ignored while next month's renewal is not.
- An **overdue** subscription grants nothing until a renewal webhook actually arrives.

## 9. Test it

1. **Send Test** in the Tebex panel → the console shows `Webhook accepted: tebex …`.
2. Real purchase of a cheap product.
3. `/sd history` → `/sd transaction tebex:<transaction id>`.
4. `/sd rewards` to confirm the rule matched.

Without a store: `/sd simulate tebex <player> vip_gold 49.90 BRL`.

## 10. Common errors

| Symptom | Cause | Fix |
|---|---|---|
| Validation fails in the panel | wrong secret | re-copy from the endpoint screen |
| `403` rejected | IP check + proxy | configure `trusted-proxies` or disable the IP check |
| `invalid signature` | proxy rewrote the body | disable rewriting for the path |
| Purchase stored, no reward | product id mismatch | `/sd rewards` shows `matched 0` |
| Duplicate rewards after "resend" | the store generated a new transaction id | this is a new charge from SDonations' point of view; keep the store's resend semantics in mind |
| Renewals not granting | `recurring-payment.renewed` not subscribed | add the event at the provider |

---

<sub>Developed by tybakk (salkile).</sub>
