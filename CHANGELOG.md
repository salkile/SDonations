# Changelog

All notable changes to SDonations are documented here.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.1] — 2026-12-08

### Fixed

- **Skin renderer produced a placeholder grid instead of the real face.** Seven independent causes were
  fixed, all in the existing renderer (no parallel implementation was added):
  - the server profile was read from an I/O thread, but Bukkit's profile/texture cache is not thread
    safe, so the lookup frequently failed; the read now hops to the main thread with a bounded wait;
  - Mojang still serves `http://textures.minecraft.net` URLs, which `HttpClient` refuses; the URL is
    upgraded to `https` for trusted hosts and the `http` scheme is accepted by the host validator;
  - the `slim`/`classic` model reported by the profile was dropped by the profile source;
  - PNGs were decoded without normalising to ARGB, so images without an alpha channel could lose their
    transparency handling;
  - HD skins (128×128 and up) were read with a `+1` pixel loop, dropping the last rows of the face; the
    face region is now scaled by `width / 64` and averaged per block;
  - a single failed lookup was cached for the whole negative TTL, so the placeholder stuck for minutes;
    failures are now retried in the background and upgraded as soon as the skin arrives;
  - the cached in-flight entry was removed after its future completed, letting a concurrent caller
    receive the previous (placeholder) result.
- **Announcements were misaligned.** The face is eight lines tall but was spliced into the middle of a
  single chat line, so the header sat next to the first row and the remaining seven rows spilled
  underneath. The chat template is now composed as a proper two-column block: header lines above, face on
  the left, message lines beside it, celebration line below.

- **The face showed as squares with crosses.** The placeholder used `U+25A9 ▩`, which is not in
  `minecraft:default`; the client draws its missing-glyph square instead. The renderer now emits only
  `U+2588 █`, `U+2580 ▀` and `U+2584 ▄`, each with its own RGB colour, and a regression test scans the
  composed components (and the bundled YAML) for any other code point.
- **Offline-mode servers could never resolve a face.** The Mojang source used the UUID it was given and
  gave up when the session server answered 204; on an offline-mode server that UUID does not exist in
  Mojang's database. The name is now resolved first and the UUID is only a fallback. The name→UUID mapping
  is cached (Mojang rate limits this endpoint with 429) and a rate-limit answer is logged as a warning
  rather than swallowed at debug level.
- `/sd test skin <player>` now prints a diagnostic: the UUID used, whether the result is a real skin or the
  placeholder, the texture size, and the face rendered with its real colours.

### Added

- `head.position` (`left`/`right`), `head.gap`, `spacing.blank-line-above` and
  `spacing.blank-line-below` in `announcements.yml`.
- Per-template `sound` overrides.
- A small placeholder (`skin.fallback-rows`, one dim row by default) built only from characters that exist
  in Minecraft's own font.

### Changed

- The operator preview retries the skin lookup once before rendering, so `/sd test simulate` shows the real
  face instead of racing a cold profile. Live announcements keep using the placeholder immediately, so a slow
  skin API never delays a purchase message; the retry stays asynchronous and never blocks the server thread.
- The default `chat` template is now a celebratory composition (header, purchase line, GG line) with no
  `[Store]` prefix injected by the code.

### Added in this release

- `/sd test simulate [amount] [product_id]` — renders a purchase announcement for the executing operator
  using their own player, the real 8×8 skin render and the configured templates, filters, sound, title and
  action bar. It is presentation only: no transaction is stored, no reward is executed, no event is fired
  and nothing is sent to Discord. It is the fastest way to verify the layout after editing
  `announcements.yml`.

## [1.0.0] — 2026-12-08

First complete release.

### Added

- **Connectors**: CentralCart, Tebex and CraftingStore with documented signature verification
  (CentralCart `timestamp.body` HMAC, Tebex two-step body-hash HMAC, CraftingStore raw-body HMAC),
  sender-IP allow lists where the provider publishes them, replay windows and per-event mapping.
- **Transaction engine**: normalization, validation, `provider + transaction id` idempotency, webhook
  event deduplication, bounded processing queue, worker pool, startup recovery and a documented state
  machine (`RECEIVED` … `COMPLETED` / `PARTIAL` / `FAILED` / `REFUNDED` / `REVOKED`).
- **Persistence**: SQLite with WAL, schema version 6 and in-place migrations for transactions,
  reward operations, reversals (including reversals that arrive before the purchase), webhook events,
  Discord deliveries and offline deferrals.
- **Rewards**: multiple rules and commands per product, placeholders, delays, offline policy
  (`QUEUE` / `RUN`), MESSAGE and CONSOLE types, extension reward types, retry with backoff,
  ambiguity detection for interrupted operations, manual retry.
- **Revocation**: refund, chargeback and subscription-end handling with configurable per-rule
  behaviour; cancellation requests intentionally do not revoke a paid period.
- **Skin renderer**: 8×8 face from the real skin (base + overlay layer), server profile → Mojang →
  GeyserMC resolution, trusted-host validation, positive/negative caching, concurrency limit, documented
  fallback, Floodgate UUID support.
- **Announcements**: MiniMessage chat, titles, subtitles, action bars, sounds, particles, per-product and
  per-provider templates, case-insensitive filters, permission-based visibility.
- **Discord**: embeds with player thumbnail and store link, bounded queue, rate-limit handling,
  exponential backoff, independent from Minecraft filters, no URL in logs.
- **Public API**: `SDonationsApi`, `ExtensionRegistry`, `TransactionService`, `AnnouncementService`,
  `SkinRenderer`, `StoreConnector`, `RewardType` and transaction events, published as a separate API JAR
  and as Bukkit services.
- **Commands**: `/sd help|version|status|providers|queue|history|transaction|retry|rewards|simulate|test|debug|reload`
  with permissions and tab completion.
- **Configuration**: seven files, all reloadable, validated with safe fallbacks and startup warnings.
- **Documentation**: installation, connector setup for all three providers, rewards, announcements,
  Discord, API with a full connector example, architecture, testing, release process.
- **Project**: MIT license, SVG logo, security policy, contribution guide, code of conduct, CI and
  release workflows, issue and pull request templates, Dependabot configuration, annotated
  configuration examples.

### Known limitations

- MySQL/MariaDB storage is designed for but not implemented in 1.0.0.
- CraftingStore does not publish sender IPs and does not emit refund webhooks.
- Bedrock skins depend on Floodgate's converted skin and fall back when unavailable.
- The release was built and tested against the official Paper 26.3 API and the documented provider
  contracts; live end-to-end verification with real store and Discord credentials is left to the operator.

## [0.1.0]

Internal milestone: SQLite persistence, schema migrations, transaction deduplication, refund history,
bounded queues, Tebex recurring events, immutable announcement and skin policies, public API JAR.
