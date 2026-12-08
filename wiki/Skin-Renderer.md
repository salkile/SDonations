# Skin Renderer

SDonations draws the buyer's real Minecraft face in chat using coloured block characters. **No resource pack
and no client mod** are required.

## What it draws

```
████████   ← 8 rows of 8 pixels, one block per pixel
████████
████████
████████
████████
████████
████████
████████
```

Each pixel is a `█` (`U+2588 FULL BLOCK`) with its own RGB colour, taken from the skin texture.

## Where the texture comes from

| Order | Source | When it works |
|---|---|---|
| 1 | **Server profile** | player is online: the texture the server already has, instant, no network |
| 2 | **GeyserMC** | Bedrock player who joined through Floodgate (UUID converted to XUID) |
| 3 | **Mojang** | name → UUID (`api.mojang.com`) → signed profile (`sessionserver.mojang.com`) → PNG |

The order matters: an online Java player never waits for an HTTP request.

Only `textures.minecraft.net` is accepted as a texture host, and `http` URLs are upgraded to `https` before
download, so a tampered profile cannot make your server fetch arbitrary content.

**Offline-mode note:** resolution asks Mojang for the **name** first. An offline-mode UUID is derived from
the name and does not exist in Mojang's database, so a UUID-first lookup would fail for everyone on such a
server — that is handled.

## Which pixels

The face comes from the standard 64×64 layout:

| Region | Coordinates |
|---|---|
| front face (the part you read as a face) | `(8,8)`–`(15,15)` |
| hat / second layer overlay | `(40,8)`–`(47,15)` |

Not the top of the head, not a side, not the back. Overlay pixels are composited over the base — a
half-transparent pixel is blended, a fully opaque one replaces — which is how hats, masks and glasses stay
visible.

Skins larger than 64×64 (128, 256, "HD") are handled: each output pixel is the average of its block, so the
last rows are never dropped. Legacy 64×32 skins render from the base face only.

## Characters and fonts

Only three characters are used, all present in Minecraft's own font:

| Character | Code point | Role |
|---|---|---|
| `█` | U+2588 | one pixel |
| `▀` | U+2580 | top half of a cell |
| `▄` | U+2584 | bottom half of a cell |

Anything else — decorative Unicode blocks, box drawing, emoji — is drawn by the client as a **missing glyph
square with a cross**. That is why a "broken skin" often is not a rendering bug at all: it is a character the
font does not have. The plugin has a regression test that fails the build if any other code point reaches a
composed component.

## Caching and performance

```yaml
skin:
  cache-minutes: 240            # a real face is cached for 4 hours
  negative-cache-minutes: 10    # a failure is cached briefly
  timeout-ms: 5000              # per HTTP request
  max-concurrent-lookups: 4     # bounded, so a burst cannot hammer Mojang
```

- Concurrent requests for the same player share one lookup.
- A failed lookup is **retried in the background** and the cache entry is upgraded as soon as the skin
  arrives, so the placeholder never sticks for the whole negative TTL.
- A slow skin API never delays a purchase: the announcement uses the placeholder immediately and the retry
  happens afterwards. Only `/sd test simulate` waits for the real face, because a placeholder would tell the
  operator nothing.
- The cache is invalidated for a player when they join, so a skin change is picked up.

## Fallback

```yaml
skin:
  fallback-rows:
    - "<dark_gray>████████</dark_gray>"
```

One row by default. It is deliberately small and uses only safe characters: a full 8×8 grid of blocks reads
as a rendering bug rather than as "no skin available". Use exactly 8 characters per row to keep the text
column aligned.

## Bedrock, Geyser and Floodgate

- Only players who joined through **Floodgate** at least once have a converted skin.
- The conversion may lag behind the first join, and custom geometry (ears, tails, animated parts) is lost —
  the face is still correct.
- If `floodgate` is not installed, or the player has no converted skin, the placeholder is used.
- Set `bedrock-lookup: false` to skip that source entirely.

## Diagnosing a missing face

```
/sd test skin <player>
```

prints:

```
Skin diagnostic for Salkile (uuid: …)
Source: real skin (8 rows of 8 pixels)
████████
████████
…
```

or, when nothing could be resolved:

```
Source: placeholder — no skin could be resolved. Check the console line 'No skin could be resolved' …
```

With no skin resolved, the console prints one line at **INFO** level (no debug needed):

```
[SDonations] No skin could be resolved for Salkile (uuid …) through [server-profile, mojang];
the placeholder is shown and the lookup will be retried in the background.
```

Checklist when that happens:

1. Can the server reach `api.mojang.com` and `textures.minecraft.net` over HTTPS?
   `curl -I https://api.mojang.com` from the server's shell.
2. Is `skin.enabled: true` and is `skin.provider` not set to something unexpected?
3. Is the player's name the exact Minecraft name (spaces, capitalisation do not matter, typos do)?
4. Behind a very strict firewall, allow outbound 443 to those hosts.

## Limitations

- The face is 8×8 pixels; it is a faithful downscale-free sample of the texture, not a 3D render.
- The cape, body and arms are not drawn — only the head, which is what reads well in chat.
- A player who has never joined and has no Mojang account cannot have a skin.

---

<sub>Developed by tybakk (salkile).</sub>
