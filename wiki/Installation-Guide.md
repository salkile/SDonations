# Installation Guide

A slower, beginner-oriented version of [Getting Started](Getting-Started), with the mistakes people actually
make.

## Before you touch anything

Write these down, you will need them:

- Your provider: CentralCart, Tebex or CraftingStore.
- The **secret** your provider gives you for webhook signing.
- The **public address** of your server that the provider can reach (domain or IP).
- Whether the player identifier your store sends is a **UUID** or a **player name**.

That last point determines how rewards resolve players. If your store sends only a name, SDonations needs
the player online or cached on the server — see [Reward Configuration](Reward-Configuration#offline-players).

## Step 1 — Check Paper and Java

```bash
java -version      # must be 25
```

Paper 26.x requires Java 25. On Java 21 the server will not boot, and it is the most common
"the plugin doesn't work" cause that has nothing to do with the plugin.

Your `server.properties`/`paper-global.yml` do not need changes for SDonations.

## Step 2 — Install the JAR

1. Stop the server (`stop` in the console — not `kill`).
2. Put `SDonations-<version>.jar` in `plugins/`.
3. If you are upgrading, **delete the old jar** first. Two versions in `plugins/` is undefined behaviour.
4. Start the server.

Expected console output on a healthy start:

```
[SDonations] Enabling SDonations v1.0.1
[SDonations] Webhook listener started on 0.0.0.0:8089
[SDonations] SDonations 1.0.1 enabled (schema v6, 0 reward rule(s)).
```

Read every line that starts with `[SDonations]`. Configuration problems are logged as
`Configuration: ...` warnings at startup, with the file name included.

## Step 3 — Know your configuration folder

```
plugins/SDonations/
├── config.yml
├── storage.yml
├── connectors.yml
├── discord.yml
├── announcements.yml
├── rewards.yml
├── messages.yml
└── sdonations.db          ← created on the first stored transaction
```

Every option is documented in [Configuration Guide](Configuration-Guide). You do not need to touch most of
them: the defaults are safe.

## Step 4 — Open the webhook port

The plugin listens on `0.0.0.0:8089` by default, path `/sdonations/webhook/<provider>`.

Three common setups:

**Direct** — the store posts straight to your server:

```
https://store.yourdomain.com/sdonations/webhook/tebex
```

Put a reverse proxy (nginx, Caddy, Cloudflare Tunnel) in front and forward to `127.0.0.1:8089`. This gives
you TLS, which you want: provider secrets do not travel over plain HTTP.

**Reverse proxy example (nginx)**

```nginx
location /sdonations/ {
    proxy_pass         http://127.0.0.1:8089;
    proxy_set_header   Host              $host;
    proxy_set_header   X-Real-IP         $remote_addr;
    # Only needed if you enable trusted-proxies in config.yml (see below)
    proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
    proxy_set_header   X-Forwarded-Proto $scheme;
    client_max_body_size 512k;
}
```

**Port mapping** — if your host exposes ports directly, map `8089/tcp`.

### If you use a reverse proxy and sender-IP checks

`config.yml` has:

```yaml
webhooks:
  trusted-proxies: []          # e.g. ["127.0.0.1", "10.0.0.5"]
  require-tebex-source-ip: true
```

With `trusted-proxies` empty, the plugin uses the TCP peer address and **ignores `X-Forwarded-For`**
entirely. That is deliberate: trusting the header without a known proxy lets anyone spoof Tebex's IPs.
If — and only if — you run behind a proxy, add the proxy's address to `trusted-proxies` so the real client
IP is read from the header. Getting this wrong is the number one cause of "Tebex webhook rejected (403)".

If you cannot control the proxy, set `require-tebex-source-ip: false`. Signature verification still protects
you; the IP check is defence in depth.

## Step 5 — Configure one provider

Pick your store and follow its guide:

- [CentralCart Setup](CentralCart-Setup)
- [Tebex Setup](Tebex-Setup)
- [CraftingStore Setup](CraftingStore-Setup)

The shape is always the same in `connectors.yml`:

```yaml
providers:
  tebex:
    enabled: true
    secret: "the-secret-from-the-tebex-dashboard"
    path: "/sdonations/webhook/tebex"     # must match what you registered at the provider
  centralcart:
    enabled: false
  craftingstore:
    enabled: false
```

Rules:

- Never commit or share this file with the secret in it.
- The `path` must match the URL registered at the provider, or the provider's POST hits nothing.
- One provider can share the port with the others; the path distinguishes them.

## Step 6 — Reload and verify

```
/sd reload
/sd providers
```

Each provider line should say **ready**. Other states:

| State | Meaning | Fix |
|---|---|---|
| `disabled` | `enabled: false` | set `enabled: true` |
| `not ready` + reason | missing/short secret, bad path | read the reason, it names the field |
| runtime error | the port is taken | change `webhooks.port` or stop the other process |

Reload only re-reads configuration. It does **not** restart the listener on a different port or re-bind
sockets; change `webhooks.port` and restart the server for that.

## Step 7 — Send a test purchase from the store

Do a real low-value purchase in your store with a test product, or use your provider's webhook test button.
Watch the console:

```
[SDonations] Webhook accepted: tebex payment.completed (transaction 12345)
```

Then in game:

```
/sd history
/sd transaction tebex:12345
```

If the transaction is stored but no reward ran, the rule selector did not match. `/sd rewards` prints every
rule, whether it is enabled, and how many transactions it matched — see
[Reward Configuration](Reward-Configuration#why-didnt-my-reward-run).

## Common mistakes

| Symptom | Real cause |
|---|---|
| Nothing in the log at all | Wrong URL or path registered at the provider; the POST never reached the plugin |
| `401`/`403` at the provider | Wrong secret, or sender-IP check plus reverse proxy without `trusted-proxies` |
| Transaction stored, no reward | `rewards.yml` rule does not match the product id the store sends |
| Reward ran twice | Your store sends a different transaction id per retry — check the store's "resend" behaviour |
| Face missing in chat | Skin lookup blocked (outbound HTTPS) — `/sd test skin <player>` says which |
| Announcement missing but reward worked | Announcement filters in `announcements.yml` exclude that product |
| Plugin disabled at startup | Database folder not writable, or malformed YAML — read the error above the disable line |

## Upgrading

1. Stop the server.
2. Replace the JAR.
3. Start. The database schema migrates automatically; existing data is preserved.
4. Check the console for `schema v` — it should report the version of the new build.
5. New configuration keys take their defaults; your existing values are kept. To see a newly added block,
   compare your file with the one inside the JAR (`unzip -p SDonations-*.jar announcements.yml`).

Back up `plugins/SDonations/sdonations.db` before a major upgrade. It is a single file; copying it while the
server is stopped is enough.

---

<sub>Developed by tybakk (salkile).</sub>
