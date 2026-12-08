# Testing

The project keeps a focused suite — 59 tests — covering the parts where a bug would cost money or
security. Everything runs in-process, no Minecraft server is downloaded.

```bash
mvn clean verify
```

| Test class | What it protects |
|---|---|
| `provider.TebexConnectorTest` (10) | documented signature formula, sender IP allow list, validation handshake, refunds, renewal idempotency, cancellation vs refund, declined payments |
| `provider.CentralCartConnectorTest` (7) | `timestamp.body` HMAC, replay window, tamper detection, event mapping, `ORDER_UPDATED` ignored |
| `provider.CraftingStoreConnectorTest` (5) | HMAC over raw body, template parsing, formatted price, combined product names, optional IP list |
| `storage.SqliteStorageTest` (8) | schema v6, re-open/migration, duplicate rejection, idempotent operations, reversal-before-purchase, due operations, event dedup, delivery upsert |
| `RewardPipelineTest` (5) | commands run once, failing command retried without downgrading completed ones, refund revocation, cancellation keeps rewards, ambiguity marker, payload sanitizing |
| `util.CryptoAndPlaceholdersTest` (8) | HMAC helpers, secret masking, placeholder set, backoff policy, case-insensitive wildcards, money parsing |
| `announce.AnnouncementFilterTest` (5) | filters, case-insensitivity, provider include list, disabled announcements |
| `config.RewardSelectorTest` (5) | product/provider/amount matching, multiple rules, revocation event semantics |
| `skin.FaceComposerTest` (6) | 8×8 rendering, overlay blending, invalid skins, trusted texture hosts, Floodgate XUID extraction |

Not covered automatically (operator verification): a live Paper server, real store webhooks, a real
Discord webhook, and Mojang's live skin API.
