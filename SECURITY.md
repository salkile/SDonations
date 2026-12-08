# Security Policy

**SDonations — Developed by tybakk (salkile)**

SDonations sits between a payment provider and your Minecraft server, so it handles signed webhooks, provider
secrets and Discord credentials. This document explains how to report a problem and how to run it safely.

## Supported versions

| Version | Supported |
|---|---|
| 1.0.x | ✅ security fixes |
| < 1.0 | ❌ pre-release, not supported |

Only the latest patch of the current minor line receives fixes. Always run the newest release.

## Reporting a vulnerability

**Do not open a public issue, discussion or pull request for a security problem.**

Use GitHub's private reporting:

1. Open <https://github.com/salkile/SDonations/security/advisories/new>
2. Describe the issue privately.

If private reporting is unavailable to you, contact the maintainer through the GitHub profile
<https://github.com/salkile> and ask for a private channel — do not include the details in the first message.

There is no security email address. Please do not invent or guess one, and do not publish details while a fix
is being prepared.

### What a report should contain

- The version you are running (`/sd version`), Paper version and Java version.
- A clear description of the impact: what an attacker gains.
- Reproduction steps, or a minimal proof of concept.
- Whether the issue is reachable remotely (webhook port) or requires console/operator access.
- Any suggested fix, if you have one.

Redact everything sensitive: provider secrets, Discord webhook URLs, player data, tokens.

### What to expect

| Stage | Target |
|---|---|
| Acknowledgement | within 5 days |
| Initial assessment | within 10 days |
| Fix or mitigation | depends on severity; a webhook-authentication issue is treated as urgent |
| Disclosure | coordinated, after a fixed release is available |

Credit is given in the release notes unless you prefer to stay anonymous.

## Scope

In scope:

- Signature verification bypass, replay acceptance or cross-provider confusion.
- Any way an unsigned or forged request can create a transaction, run a reward or reach Discord.
- Command injection through placeholders or payload fields.
- Path traversal, SSRF or arbitrary download through the skin renderer.
- Secret leakage into logs, error messages or API responses.
- SQL injection or database corruption from crafted payloads.
- Denial of service through unbounded queues, threads or memory.

Out of scope:

- Issues that require an already-compromised server, console access or file-system write access.
- Weak secrets chosen by the operator.
- Vulnerabilities in Paper, the store provider or Discord.
- The lack of TLS on the webhook port itself: terminate TLS with a reverse proxy (see below).

## Handling secrets

Never share, commit or screenshot:

- **Provider secrets** (`connectors.yml`) — they authenticate webhooks.
- **Discord webhook URLs** (`discord.yml`) — anyone holding the URL can post to your channel.
- **`sdonations.db`** — it contains transaction history with player identifiers.

If a secret leaks: rotate it at the provider, update `connectors.yml`, `/sd reload`. If a Discord URL leaks,
delete the webhook in Discord and create a new one. Rotating invalidates the old value immediately; there is no
grace period.

`config.yml` may include `webhooks.trusted-proxies`. Never list an address you do not control.

## Webhook security model

| Control | Implementation |
|---|---|
| Authentication | HMAC signature per provider, compared in constant time |
| Integrity | the body is signed **as received**; parsing happens only after verification |
| Replay | timestamp window (`signature-tolerance-seconds`) where the provider signs a timestamp; per-provider event ids for deduplication |
| Sender IP | optional, only for providers that publish their addresses (Tebex); honoured behind a declared proxy |
| Size limit | `webhooks.max-body-bytes` (256 KiB default) rejects oversized bodies early |
| Duplicate delivery | unique `(provider, transaction_id)` index plus persisted reward-operation state |
| Command execution | commands come **only** from `rewards.yml`; payload values are substituted as text, never executed |

The webhook listener speaks HTTP. **Put it behind a reverse proxy with TLS** and bind it to `127.0.0.1` when
your provider supports a domain. Even though the signature protects integrity, the payload (player names,
purchase details) travels in clear text otherwise.

`X-Forwarded-For` is ignored unless the peer is listed in `webhooks.trusted-proxies`. This is intentional: a
trusted, unvalidated header would let anyone claim any source IP.

## Database security

- SQLite file inside `plugins/SDonations/`, readable by the server user only. Restrict directory permissions
  (`chmod 700`) and never host it on a network share or a sync folder.
- All queries are prepared statements.
- The database contains player names, UUIDs, amounts and transaction ids. Treat it as personal data: keep
  backups private and honour your local data-protection rules.
- `history.retention-days` can limit how long finished transactions are kept.

## Safe configuration practices

- Run the server as an unprivileged user.
- Keep the plugin jar and configuration files writable only by that user.
- Grant `sdonations.*` permissions only to staff who need them; every command can reveal transaction history.
- Test changes with `/sd test simulate` (renders only) rather than by making real purchases.
- Keep `debug: false` in production: debug logging includes payload details.
- Watch the startup `Configuration:` warnings — they exist to catch dangerous misconfiguration.
- Update promptly: security fixes ship as patch releases.

## Credits

SDonations is MIT licensed. Dependency licenses and third-party notices are in
[NOTICE.md](NOTICE.md).
