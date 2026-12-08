# CentralCart Setup

Complete walkthrough for connecting a [CentralCart](https://centralcart.com) store. Reference:
<https://docs.centralcart.com/api-reference/webhooks>.

## 1. Where to configure it

In the CentralCart dashboard: **Configurações → Webhooks → Novo webhook**.

You will need two things from that screen: the **webhook secret** and the **events** you subscribe to.

## 2. Get the credentials

1. Open the webhook creation form.
2. Create the webhook (or edit an existing one) — the secret is shown/generated there.
3. Copy the secret. It is only needed in `connectors.yml` and must never be shared.

CentralCart signs with `HMAC-SHA256(secret, "<timestamp>.<raw JSON body>")`, hex encoded, sent as
`x-centralcart-signature`, with the Unix timestamp in `x-centralcart-timestamp`. SDonations implements
exactly that, so the secret is the only value you need.

## 3. Configure the connector

```yaml
# plugins/SDonations/connectors.yml
providers:
  centralcart:
    enabled: true
    secret: "cole-o-secret-aqui"
    path: "/sdonations/webhook/centralcart"
```

Adjust the replay window if your server's clock is not NTP-synced (default 300 s):

```yaml
# config.yml
webhooks:
  signature-tolerance-seconds: 300
```

Then:

```
/sd reload
/sd providers       # CentralCart — ready
```

## 4. Register the webhook

- **URL:** `https://your-domain/sdonations/webhook/centralcart`
  (or `http://your-ip:8089/sdonations/webhook/centralcart` if the port is directly reachable)
- **Secret:** the same value you put in `connectors.yml`
- **Events:** `ORDER_APPROVED`, `ORDER_REFUNDED`, `ORDER_CHARGEDBACK`, `ORDER_REJECTED`,
  `ORDER_ABANDONED`

`ORDER_CREATED` and `ORDER_UPDATED` are **optional**: SDonations acknowledges them and ignores them on
purpose, because acting on them as well as on `ORDER_APPROVED` would deliver rewards twice.

## 5. Which events mean what

| CentralCart event | SDonations result |
|---|---|
| `ORDER_APPROVED` | purchase completed → rewards delivered, announcement, Discord |
| `ORDER_REFUNDED` | refund → revocation rules run, transaction marked `REFUNDED` |
| `ORDER_CHARGEDBACK` | chargeback → revocation, transaction marked `CHARGEDBACK` |
| `ORDER_REJECTED` | stored as rejected, no reward |
| `ORDER_ABANDONED` | stored as cancelled, no reward |

## 6. How signature validation works

1. The raw body is read **without** parsing it first.
2. `x-centralcart-timestamp` is checked against the replay window.
3. `HMAC-SHA256(secret, timestamp + "." + rawBody)` is computed and compared to
   `x-centralcart-signature` in constant time.
4. Only then is the JSON parsed.

The port is HTTP-only unless you put a reverse proxy in front. Provider secrets in the signature are not
sent over the wire, but the **payload** is — use TLS.

## 7. Product mapping

CentralCart sends packages, not your local product ids:

```json
"packages": [ { "package_id": "vip_gold", "name": "VIP Ouro", "price": 49.90, "quantity": 1 } ]
```

`package_id` becomes the SDonations product id, so your `rewards.yml` rule must match it:

```yaml
rules:
  vip:
    product-ids: ["vip_gold"]
    commands:
      rank: { command: "lp user {player} parent add vip_gold", offline: QUEUE }
```

If your CentralCart package id differs from what you use locally, either rename the rule's `product-ids` or
use `product-aliases` in `rewards.yml` to map it to a nicer name.

## 8. Test it

1. Make a real (small) purchase in the store, or use the dashboard's webhook test.
2. Console should print `Webhook accepted: centralcart ...`.
3. In game: `/sd history`, then `/sd transaction centralcart:<internal_id>`.
4. `/sd rewards` shows which rule matched.

Need to test without touching the store? `/sd simulate centralcart <player> vip_gold 49.90 BRL`.

## 9. Common errors

| Error | Cause | Fix |
|---|---|---|
| Provider reports `401`/timeout | URL or path mismatch | the registered path must equal `connectors.yml` `path` |
| `invalid signature` in console | wrong secret, or the body was modified in transit by a proxy | copy the secret again; disable any proxy body rewriting |
| `timestamp outside tolerance` | server clock skew | sync NTP, or raise `signature-tolerance-seconds` |
| Accepted but no reward | rule does not match `package_id` | check `/sd rewards` |
| `413` | body larger than `max-body-bytes` | raise it (rarely needed) |

## 10. Troubleshooting checklist

```
/sd status          → is the listener running on the expected port?
/sd providers       → is CentralCart "ready"?
tail -f logs/latest.log | grep -i sdonations
curl -i https://your-domain/sdonations/webhook/centralcart   → should answer 405/400, not 404
```

A `404` means the path is wrong; a `405`/`400` means the listener is alive and rejecting a GET, which is
correct.

---

<sub>Developed by tybakk (salkile).</sub>
