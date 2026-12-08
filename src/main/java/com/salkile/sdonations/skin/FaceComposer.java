package com.salkile.sdonations.skin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns a skin atlas into 8x8 colored blocks.
 *
 * <h2>Coordinates</h2>
 *
 * <p>The vanilla 64x64 skin layout places the head in the top-left quadrant, next to the hat:</p>
 * <pre>
 *   base head front face   (8,8)   .. (15,15)
 *   hat / second layer     (40,8)  .. (47,15)
 * </pre>
 *
 * <p>The front face is the <em>side of the cube the player looks out of</em>. It is not the top of the
 * head {@code (8,0)-(15,7)}, not a side {@code (0,8)-(7,15)} and not the hat layer. Reading (8,8) is
 * what makes the eyes and mouth appear in the right place; mixing the quadrants is what produces a
 * rectangle that looks "almost right" but shows hair instead of a face.</p>
 *
 * <h2>Overlay</h2>
 *
 * <p>Pixels from the hat layer replace the base colour when they are at least half opaque, which is how
 * vanilla renders hats, masks and glasses. Fully transparent overlay pixels are ignored, so a skin
 * without an overlay renders exactly as its base face.</p>
 *
 * <h2>Scaling</h2>
 *
 * <p>Skins are usually 64x64 but "HD" skins are 128x128, 256x256, ... The face region is always
 * {@code 8 * scale} pixels wide, where {@code scale = width / 64}; each of the 8 output pixels is the
 * average of its {@code scale x scale} source block. That keeps colours faithful on HD skins instead of
 * dropping the last rows, which is what a naive {@code +1} loop does.</p>
 */
public final class FaceComposer {

    /**
     * Block character that renders as a solid square in Minecraft's default font.
     *
     * <p>Deliberately {@code U+2588 FULL BLOCK} and not a decorative character: every glyph used by the
     * renderer must exist in {@code minecraft:default}, otherwise the client draws the missing-glyph square
     * with a cross and the face looks broken. See {@link SkinGlyphs}.</p>
     */
    public static final String PIXEL = SkinGlyphs.FULL_BLOCK;

    /** Width/height of the rendered face, in characters. */
    public static final int SIZE = 8;

    /** Source coordinates of the front face (in the 64x64 layout). */
    static final int FACE_U = 8;
    static final int FACE_V = 8;

    /** Source coordinates of the hat / second layer overlay. */
    static final int HAT_U = 40;
    static final int HAT_V = 8;

    private FaceComposer() {
    }

    /**
     * Composes the 8 rows of the face.
     *
     * @return eight components, one per row (top to bottom); empty when the skin is unusable
     */
    public static List<Component> compose(SkinData skin) {
        if (skin == null || !skin.isValid()) {
            return List.of();
        }
        BufferedImage image = skin.image();
        int scale = Math.max(1, image.getWidth() / 64);
        boolean hasHat = image.getWidth() >= HAT_U + SIZE * scale && image.getHeight() >= 64;

        List<Component> rows = new ArrayList<>(SIZE);
        for (int y = 0; y < SIZE; y++) {
            Component row = Component.empty();
            for (int x = 0; x < SIZE; x++) {
                int rgb = averageBlock(image, FACE_U * scale + x * scale, FACE_V * scale + y * scale, scale);
                if (hasHat) {
                    int overlay = averageBlock(image, HAT_U * scale + x * scale, HAT_V * scale + y * scale, scale);
                    int overlayAlpha = averageAlpha(image, HAT_U * scale + x * scale, HAT_V * scale + y * scale, scale);
                    if (overlayAlpha == 255) {
                        rgb = overlay;
                    } else if (overlayAlpha > 0) {
                        // Partially transparent overlays (tinted glass, translucent capes) are composited,
                        // not dropped: vanilla draws them, so the chat face must match the game.
                        rgb = blend(rgb, overlay, overlayAlpha / 255.0);
                    }
                }
                row = row.append(Component.text(PIXEL).color(TextColor.color(0xFF000000 | (rgb & 0xFFFFFF))));
            }
            rows.add(row);
        }
        return List.copyOf(rows);
    }

    /**
     * Flattens the rows into one component.
     *
     * @param separator     inserted between rows; Minecraft needs {@code "\n"}
     * @param rowIndent     spaces prefixed to every row, used to align the face under a centred header
     */
    public static Component inline(List<Component> rows, String separator, String rowIndent) {
        Component result = Component.empty();
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                result = result.append(Component.text(separator));
            }
            if (rowIndent != null && !rowIndent.isEmpty()) {
                result = result.append(Component.text(rowIndent));
            }
            result = result.append(rows.get(i));
        }
        return result;
    }

    /** Colour of one face pixel as {@code 0xRRGGBB}; used by tests and tooling. */
    public static int pixelColor(SkinData skin, int x, int y) {
        List<Component> rows = compose(skin);
        if (rows.isEmpty() || y < 0 || y >= rows.size()) {
            return 0;
        }
        List<Component> children = rows.get(y).children();
        if (x < 0 || x >= children.size()) {
            return 0;
        }
        TextColor color = children.get(x).color();
        return color == null ? 0 : color.value();
    }

    private static int offset(BufferedImage image, int x, int y) {
        if (x < 0 || y < 0 || x >= image.getWidth() || y >= image.getHeight()) {
            return 0;
        }
        return image.getRGB(x, y);
    }

    /** Average RGB of the {@code scale x scale} block that the output pixel stands for. */
    private static int averageBlock(BufferedImage image, int originX, int originY, int scale) {
        if (scale <= 1) {
            return offset(image, originX, originY) & 0xFFFFFF;
        }
        long r = 0;
        long g = 0;
        long b = 0;
        int count = 0;
        for (int dy = 0; dy < scale; dy++) {
            for (int dx = 0; dx < scale; dx++) {
                int argb = offset(image, originX + dx, originY + dy);
                if (((argb >>> 24) & 0xFF) == 0) {
                    continue;
                }
                r += (argb >> 16) & 0xFF;
                g += (argb >> 8) & 0xFF;
                b += argb & 0xFF;
                count++;
            }
        }
        if (count == 0) {
            return 0;
        }
        return (int) ((r / count) << 16 | (g / count) << 8 | (b / count));
    }

    /** Average alpha of the block, so a half-transparent hat pixel does not flicker per sub-pixel. */
    private static int averageAlpha(BufferedImage image, int originX, int originY, int scale) {
        if (scale <= 1) {
            return (offset(image, originX, originY) >>> 24) & 0xFF;
        }
        long total = 0;
        for (int dy = 0; dy < scale; dy++) {
            for (int dx = 0; dx < scale; dx++) {
                total += (offset(image, originX + dx, originY + dy) >>> 24) & 0xFF;
            }
        }
        return (int) (total / (scale * scale));
    }

    /** Source-over composite of a translucent overlay pixel onto the base colour. */
    private static int blend(int base, int overlay, double alpha) {
        int r = (int) Math.round(((overlay >> 16 & 0xFF) * alpha) + ((base >> 16 & 0xFF) * (1 - alpha)));
        int g = (int) Math.round(((overlay >> 8 & 0xFF) * alpha) + ((base >> 8 & 0xFF) * (1 - alpha)));
        int b = (int) Math.round(((overlay & 0xFF) * alpha) + ((base & 0xFF) * (1 - alpha)));
        return (r << 16) | (g << 8) | b;
    }

    /**
     * Number of blank character cells the face occupies on screen, so callers can pad text that is
     * placed beside it. Every face row is exactly {@link #SIZE} block characters wide.
     */
    public static int visualWidth() {
        return SIZE;
    }
}
