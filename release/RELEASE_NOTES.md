# SDonations 1.0.1

> Fixes the skin renderer and the announcement layout. If your announcements showed a grid of green
> squares instead of the player's face, this release is the fix.

## What changed in 1.0.1

- **The real face is back.** The renderer reads the profile on the main thread (Bukkit's texture cache is
  not thread safe), upgrades Mojang's `http` texture URLs to `https`, keeps the `slim`/`classic` model,
  decodes PNGs to ARGB, scales HD skins by `width / 64` instead of dropping their last rows, and retries a
  failed lookup in the background instead of caching the placeholder for minutes.
- **Aligned announcements.** The chat template is composed as a two-column block — header above, face on the
  left, message lines beside it, celebration line below — instead of splicing an eight-line face into the
  middle of a single chat line.
- **No more missing-glyph squares.** The face and its placeholder now use only `█`, `▀` and `▄`, which exist in
  Minecraft's own font; decorative block characters were the reason a face could resolve yet still look
  broken.
- **Offline-mode servers are supported.** The Mojang lookup resolves the player name first, so a locally
  generated UUID no longer prevents the skin from being found. Name lookups are cached and 429 rate limits are
  logged instead of silently degrading to the placeholder.
- **No more `[Store]`.** The prefix is gone from the default template, and nothing is injected by the code.
- **Configurable layout.** `head.position`, `head.gap`, `spacing.blank-line-*`, per-template `sound`, and
  the whole header/message/footer text live in `announcements.yml`.

## Upgrade from 1.0.0

Replace the jar. Your `announcements.yml` keeps working. To get the new layout, delete the file so
the new default is written on startup, or copy the `chat` block from the bundled file; then run
`/sd test simulate` in game as an operator to preview it.

```yaml
chat: |-
  <gradient:#39ff88:#f5d76e><bold>       ✦ NOVA COMPRA ✦</bold></gradient>
  {head}  <white><bold>{player}</bold></white> <gray>adquiriu</gray> <gold><bold>{product}</bold></gold>
          <gray>por</gray> <green><bold>{amount} {currency}</bold></green><dark_gray>!</dark_gray>
          <green>Solte </green><white><bold>GG</bold></white><green> para comemorar!</green>
```

extension API.

## Requirements

- Paper **26.3** (api-version `26.3`)
- Java **25**

## Install

1. Copy `SDonations-1.0.0.jar` into `plugins/` and restart.
2. Configure a provider in `plugins/SDonations/connectors.yml` (secret + `enabled: true`).
3. Point the store webhook at `http://<your-ip>:8089/sdonations/webhook/<provider>`.
4. `/sd reload` then `/sd providers` — the connector must read **ready**.
5. `/sd simulate tebex <player> vip_gold 49.90 BRL` to verify rewards and the announcement.

## Artifacts

| File | Purpose |
|---|---|
| `SDonations-1.0.0.jar` | the plugin |
| `SDonations-1.0.0-api.jar` | public API for third-party extensions |
| `SDonations-1.0.0.sha256` | checksums |

## Highlights

- **CentralCart / Tebex / CraftingStore** with documented signature verification, replay protection,
  sender-IP checks where the provider publishes addresses, and full event mapping
  (purchase, refund, chargeback, subscription started/renewed/ended/cancellation).
- **Never double-delivers**: provider transactions, webhook events, reward operations and deliveries are
  each deduplicated; operations are persisted before execution; interrupted operations are flagged
  AMBIGUOUS instead of being re-run.
- **Refunds are not guesses**: a cancellation request keeps the paid period, a refund or ended
  subscription revokes according to `rewards.yml`.
- **Real faces in chat**: 8×8 render from the player's own skin (base + hat layer), no resource pack,
  cached, with Geyser/Floodgate support and a documented fallback.
- **Discord embeds** with player thumbnail and configurable store link, independent from in-game filters,
  rate-limit aware.
- **Public API**: connectors, reward types, transaction access, announcement and skin services, plus
  transaction events — shipped in a 26 KB API jar.

## Known limitations

- MySQL/MariaDB storage is designed for but not implemented; SQLite only.
- CraftingStore does not publish sender IPs and does not emit refund webhooks.
- Bedrock skins depend on Floodgate's converted skin; a fallback face is used when unavailable.
- Built and tested against the official Paper 26.3 API and the documented provider contracts;
  end-to-end verification with live store and Discord credentials is the operator's step.

## Verification

`mvn clean verify` — 59 tests passing (connectors, storage, reward pipeline, revocation, filters,
placeholders, skin renderer).
