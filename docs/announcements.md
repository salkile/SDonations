# Announcement configuration

`announcements.yml` controls what players see in Minecraft. Discord delivery is configured separately
and is **not** affected by these filters.

## Template

```yaml
chat: |-
  <gradient:#39ff88:#f5d76e><bold>       ✦ NOVA COMPRA ✦</bold></gradient>
  {head}  <white><bold>{player}</bold></white> <gray>adquiriu</gray> <gold><bold>{product}</bold></gold>
          <gray>por</gray> <green><bold>{amount} {currency}</bold></green><dark_gray>!</dark_gray>
          <green>Solte </green><white><bold>GG</bold></white><green> para comemorar!</green>
title: ""
subtitle: ""
action-bar: ""
```

- MiniMessage everywhere: <https://docs.advntr.dev/minimessage/format.html>
- `{head}` is replaced by the player's real 8×8 face. It anchors the two-column block, see below.
- Titles, subtitles and action bars accept the same placeholders (but not `{head}`, which is a chat
  composition).
- The header, the main line and the celebration line are all just template text: change or delete them
  freely.

```yaml
title-times: { fade-in: 10, stay: 60, fade-out: 10 }   # ticks
sound:
  sound: "entity.player.levelup"
  volume: 0.7
  pitch: 1.2
particle: "happy_villager"
permission-visibility: ""      # e.g. "sdonations.announce.see" restricts sound/title
log-to-console: true
```

## Filters

```yaml
filters:
  enabled: true
  include-product-ids: []
  exclude-product-ids: ["vip_test"]
  include-product-names: []
  exclude-product-names: []
  include-providers: []
  exclude-providers: []
```

- Matching is case-insensitive and supports `*` (`"vip*"`).
- Empty include list = everything allowed.
- An exclude always wins.
- Filtering only affects Minecraft; the Discord announcement is still sent.

## Per-product and per-provider templates

```yaml
templates:
  vip:
    match: "vip*"                  # provider key, product id or product name
    chat: "<gold>★</gold> {head} <white>{player}</white> <gold>joined the VIP club!</gold>"
    title: "<gold>New VIP</gold>"
    action-bar: "<gold>{player} is now VIP</gold>"
```

The first matching override wins; anything it leaves empty falls back to the global template.

## Placeholders

`{player}` `{uuid}` `{product}` `{product_id}` `{product_ids}` `{quantity}` `{amount}` `{currency}`
`{provider}` `{provider_name}` `{transaction_id}` `{server}` `{date}` `{time}` `{status}` `{kind}` `{head}`

## How the chat layout works

`chat` is a **block of lines**, not a single line. The line that contains `{head}` becomes a two-column
row: the player's 8×8 face on the left, the text on its right, aligned line by line. Every face row is
exactly eight block characters, so the text column starts at the same offset on every line.

Lines written **above** the `{head}` line are printed before the block, which is how the header
(`✦ NOVA COMPRA ✦`) sits over the composition instead of next to the face:

```yaml
chat: |-
  <gradient:#39ff88:#f5d76e><bold>       ✦ NOVA COMPRA ✦</bold></gradient>
  {head}  <white><bold>{player}</bold></white> <gray>adquiriu</gray> <gold><bold>{product}</bold></gold>
          <gray>por</gray> <green><bold>{amount} {currency}</bold></green><dark_gray>!</dark_gray>
          <green>Solte </green><white><bold>GG</bold></white><green> para comemorar!</green>
```

![Purchase announcement preview](announcement-preview.png)

<p align="center"><em>Rendered from the bundled <code>announcements.yml</code> and the real Mojang texture of the
player; see <a href="face-diagnostic.txt"><code>face-diagnostic.txt</code></a> for the pixel-level check.</em></p>

Rules that keep it aligned:

| Rule | Why |
|---|---|
| Put `{head}` once | A second occurrence is ignored, so the face is never drawn twice |
| Indent continuation lines with 10 spaces | 8 face columns + the `head.gap` (default `2`) |
| Remove a line to remove an element | The celebration line is optional; nothing is hardcoded |
| No `{head}` at all | The template renders as plain text, useful for a compact announcement |

Nothing is injected by the plugin: there is no built-in `[Store]` prefix, no automatic header and no
automatic "GG" line. What you write in `announcements.yml` is what players see.

### Presentation options

```yaml
head:
  position: left      # left or right of the text
  gap: 2              # spaces between the face and the text column

spacing:
  blank-line-above: false   # empty chat line before the block
  blank-line-below: false   # empty chat line after it
```

### Placeholder for the face

`{head}` is the player's real skin face, rendered without a resource pack. It is resolved
asynchronously and cached; when a skin is temporarily unavailable the configured
`skin.fallback-rows` placeholder is shown (one dim row by default) and the lookup is retried in the
background, so a real face replaces it as soon as the skin can be fetched.

Only characters that exist in Minecraft's own font may be used — `█` (`U+2588`), `▀` (`U+2580`) and `▄`
(`U+2584`). Anything else is drawn by the client as a missing-glyph square with a cross, which looks like a
broken render. `skin.fallback-rows` follows the same rule.

### Diagnosing a missing face

Run `/sd test skin <player>`. It reports the UUID that was used, whether the result is a real skin or the
placeholder, the texture size and the face in real colours. When no source produced a texture the console
logs one line naming the player, the UUID and every source that was tried:

```
[SDonations] No skin could be resolved for Salkile (uuid ...) through [server-profile, mojang]; the
placeholder is shown and the lookup will be retried in the background.
```

That message means the server could not obtain the texture: check that the machine can reach
`api.mojang.com` and `textures.minecraft.net`, and that `skin.provider` in `config.yml` allows the source you
expect. The full pipeline used is: local profile → GeyserMC (Bedrock) → Mojang (name → UUID → signed
profile → PNG → 8×8 face).

## Previewing an announcement

Run `/sd test simulate` in game as a server operator. The plugin builds a fictive purchase for your own
player — `VIP Supremo`, `R$ 49,90` — and renders it through the real announcement pipeline: same filters,
same templates, same placeholders, same skin renderer and cache, same sound, title and action bar.

```
/sd test simulate                    # defaults: VIP Supremo, 49.90 BRL
/sd test simulate 129.90             # another amount
/sd test simulate 49.90 vip_gold     # another product id, to test templates matches
```

The preview is presentation only. It does **not** create a transaction, enter the purchase queue,
deliver rewards, run reward commands, change history, fire purchase events, reach Discord or touch any
store integration. The skin used is your real one, served from the renderer's cache when possible.

If `announcements.yml` filters would hide the product, the preview is not broadcast and the command tells
you which filter is responsible — which is itself useful, since the same filter would hide the real
purchase.

## Hiding announcements from a player

Grant `sdonations.announce.hidden` (default: false) to mute purchase announcements for that player.
