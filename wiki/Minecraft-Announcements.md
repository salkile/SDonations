# Minecraft Announcements

Every purchase can be announced in chat, as a title, in the action bar, with a sound and particles — all
configurable and all reloadable.

## The template is a block, not a line

`chat` in `announcements.yml` is a multi-line MiniMessage string. The line containing `{head}` is the
**anchor**: the player's face is drawn on its left, and that line plus every line below it becomes the text
column beside the face. Lines **above** the anchor are printed before the block.

```yaml
chat: |-
  <gradient:#39ff88:#f5d76e><bold>       ✦ NOVA COMPRA ✦</bold></gradient>
  {head}  <white><bold>{player}</bold></white> <gray>adquiriu</gray> <gold><bold>{product}</bold></gold>
          <gray>por</gray> <green><bold>{amount} {currency}</bold></green><dark_gray>!</dark_gray>
          <green>Solte </green><white><bold>GG</bold></white><green> para comemorar!</green>
```

Result in game:

```
       ✦ NOVA COMPRA ✦
████████  Salkile adquiriu VIP Supremo
████████          por 49.90 BRL!
████████          Solte GG para comemorar!
```

Rules that keep it aligned:

| Rule | Why |
|---|---|
| Put `{head}` once | a second occurrence is ignored, so the face is never drawn twice |
| Indent continuation lines by `8 + head.gap` spaces (10 by default) | that is the width of the face plus the gap |
| Remove a line to remove an element | the header and the GG line are just text; nothing is injected by the code |
| No `{head}` at all | renders as plain text, useful for a compact announcement |

`head.position: right` puts the face on the right instead.

## Placeholders

```
{player} {uuid} {product} {product_id} {product_ids} {products} {quantity}
{amount} {amount_raw} {currency} {provider} {provider_name}
{transaction_id} {server} {date} {time} {status} {kind}
{head}   → the 8×8 face
```

## Colours and formatting

MiniMessage only — hex colours, gradients, decorations, click and hover events:

```yaml
chat: "<gradient:#39ff88:#f5d76e><bold>✦ NOVA COMPRA ✦</bold></gradient>"
action-bar: "<gray>{player}</gray> <green>comprou</green> <gold>{product}</gold>"
title: "<gold>Nova compra!</gold>"
subtitle: "<white>{player}</white> <gray>·</gray> <green>{product}</green>"
```

Reference: <https://docs.advntr.dev/minimessage/format.html>.

A clickable celebration line (optional, it is your choice — the plugin does not add commands):

```yaml
<click:run_command:'/say GG'><hover:show_text:'<green>GG!</green>'>Solte GG para comemorar!</hover></click>
```

## Titles, action bar, sound, particles

```yaml
title: ""            # empty disables
subtitle: ""
action-bar: ""       # empty disables
title-times: { fade-in: 10, stay: 60, fade-out: 10 }   # ticks

sound:
  sound: "entity.player.levelup"
  volume: 0.7
  pitch: 1.2

particle: ""         # e.g. "happy_villager"; empty disables
```

Sound and particle names are Bukkit keys (`entity.player.levelup`, `ui.toast.challenge_complete`). An unknown
name is logged at debug level and skipped — it never breaks the announcement.

`permission-visibility: ""` restricts titles, action bar, sound and particles to a permission; chat visibility
is controlled separately by `sdonations.announce.hidden`.

## Filters

```yaml
filters:
  enabled: true
  include-product-ids: []
  exclude-product-ids: ["coins_*"]
  include-product-names: []
  exclude-product-names: []
  include-providers: []
  exclude-providers: ["craftingstore"]
```

- Case-insensitive, `*` wildcards supported.
- An empty include list means "everything".
- Filters affect **chat/title/sound only** — Discord delivery is independent, by design.
- `/sd test simulate <amount> <product_id>` tells you when a filter is the reason nothing would be shown.

## Per-product and per-provider templates

```yaml
templates:
  vip:
    match: "vip*"          # matched against provider, product id and product name
    chat: |-
      <gradient:#f5d76e:#ffb84d><bold>       ★ NOVO VIP ★</bold></gradient>
      {head}  <white><bold>{player}</bold></white> <gold>entrou para o clube VIP</gold>
    title: "<gold>Novo VIP</gold>"
    action-bar: "<gold>{player} agora é VIP</gold>"
    sound: "ui.toast.challenge_complete"
```

The first matching entry wins and only overrides the keys it sets.

## Spacing and placement

```yaml
head:
  position: left     # left | right
  gap: 2             # spaces between the face and the text

spacing:
  blank-line-above: false
  blank-line-below: false
```

## Preview it before a real purchase

```
/sd test simulate                    # VIP Supremo, 49.90 BRL, your own skin
/sd test simulate 129.90             # another amount
/sd test simulate 49.90 vip_gold     # another product id, to see a per-product template
```

Operator only, player only. It renders through the **same** pipeline as a real purchase — filters, templates,
placeholders, skin renderer, sound, titles, particles — and does nothing else: no transaction, no queue, no
reward, no event, no Discord.

---

<sub>Developed by tybakk (salkile).</sub>
