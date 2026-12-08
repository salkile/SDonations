# Installation

## Requirements

| Component | Version | Notes |
|---|---|---|
| Paper | 26.3 | `api-version: '26.3'`; the plugin refuses to load on older APIs |
| Java | 25 | Paper 26.x requires Java 25 |
| Store | CentralCart, Tebex or CraftingStore | One or more providers can be active at once |

## Steps

1. **Install the plugin.** Copy `SDonations-1.0.1.jar` into `plugins/` and restart the server.
2. **Inspect the generated folder.** `plugins/SDonations/` receives `config.yml`, `storage.yml`,
   `connectors.yml`, `discord.yml`, `announcements.yml`, `rewards.yml` and `messages.yml`.
3. **Expose the webhook endpoint.** The listener binds `0.0.0.0:8089` by default. Either publish that
   port, or place a reverse proxy (nginx, Caddy, Cloudflare Tunnel) in front of it.
   If you use a proxy, add its address to `webhooks.trusted-proxies` — otherwise `X-Forwarded-For` is
   ignored, which is what keeps the Tebex sender check meaningful.
4. **Create a reward rule.** `rewards.yml` ships with a catch-all rule; add product-specific rules as
   shown in [rewards.md](rewards.md).
5. **Configure a provider** — see the per-provider guide in [connectors/](connectors/).
6. **Reload and verify.**

   ```
   /sd reload
   /sd providers      # your provider must read "ready"
   /sd simulate tebex Notch vip_gold 49.90 BRL
   /sd history
   ```

## Reverse proxy example (nginx)

```nginx
location /sdonations/webhook/ {
    proxy_pass         http://127.0.0.1:8089;
    proxy_set_header   Host $host;
    proxy_set_header   X-Forwarded-For $remote_addr;   # single, trusted value
    client_max_body_size 256k;
}
```

```yaml
# config.yml
webhooks:
  bind-address: "127.0.0.1"
  trusted-proxies: ["127.0.0.1"]
```

With a proxy in front, the Tebex check compares the proxy-forwarded client address with Tebex's two
documented addresses. Keep `require-tebex-source-ip: true`.

## Upgrading

Replace the jar and restart. The database schema is migrated automatically and in place
(current version: 6). Older rows are preserved. Back up `plugins/SDonations/sdonations.db` before a
major upgrade as a matter of routine.

## Uninstalling

Delete the jar. The database stays in `plugins/SDonations/`; remove the folder to delete history.

## Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `providers` shows *disabled* | `enabled: false` in `connectors.yml`, or `/sd reload` was not run |
| `providers` shows *missing secret* | the provider entry has no `secret` |
| Webhook returns 404 | wrong path or unknown provider — compare with `/sd providers` |
| Webhook returns 401 | signature mismatch: wrong secret, or a proxy rewrote the body |
| Webhook returns 413 | body larger than `webhooks.max-body-bytes` |
| Rewards never run | no rule matched (`/sd rewards`), queue full (`/sd queue`), or the command failed (`/sd transaction <id>`) |
| Announcement filtered out | `announcements.filters` excluded the product (this does **not** affect Discord) |
| Fallback face instead of a skin | Mojang lookup failed or the player is Bedrock without a converted skin |
