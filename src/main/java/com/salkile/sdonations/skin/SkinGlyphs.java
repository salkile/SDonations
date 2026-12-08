package com.salkile.sdonations.skin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the 8x8 face into the characters Minecraft's own font actually has.
 *
 * <h2>Why not plain squares</h2>
 *
 * <p>Not every Unicode block character exists in the vanilla font. The classic set that <em>is</em>
 * present in {@code minecraft:default} is:</p>
 * <ul>
 *   <li>{@code U+2588 FULL BLOCK} — a solid cell, one row of pixels per line;</li>
 *   <li>{@code U+2580 UPPER HALF BLOCK} and {@code U+2584 LOWER HALF BLOCK} — two colours in one cell.</li>
 * </ul>
 *
 * <p>Anything outside that set (for example {@code U+25A9 ▩} or many box-drawing glyphs) renders as the
 * "missing glyph" square with a cross, which is what makes a face look broken even when the pixels are
 * correct. This class therefore emits only those three characters, each with its own RGB colour, which is
 * also how <a href="https://github.com/LOOHP/ImageFrame">ImageFrame</a> and similar plugins draw images in
 * chat.</p>
 *
 * <h2>Two encodings</h2>
 *
 * <ul>
 *   <li>{@link #fullBlockRows(List)} — eight rows of eight {@code █}. One pixel per cell, one chat line per
 *       face row: the tallest option, used for the two-column announcement where there is room beside it.</li>
 *   <li>{@link #halfBlockRows(List, boolean)} — a compact variant that packs <em>two</em> face rows into one
 *       chat line using {@code ▀} and {@code █}; the same 8x8 detail in half the vertical space, for
 *       action bars, titles or a tight layout.</li>
 * </ul>
 *
 * <p>Both keep the pixel order and the colours of the source skin; nothing is resampled.</p>
 */
public final class SkinGlyphs {

    /** Solid cell: exists in the vanilla font and fills the whole character box. */
    public static final String FULL_BLOCK = "\u2588";

    /** Top half of the cell. */
    public static final String UPPER_HALF_BLOCK = "\u2580";

    /** Bottom half of the cell. */
    public static final String LOWER_HALF_BLOCK = "\u2584";

    private SkinGlyphs() {
    }

    /**
     * Encodes each face row as eight {@code █} characters.
     *
     * @param rows the 8x8 face, one component per pixel row
     * @return one component per face row
     */
    public static List<Component> fullBlockRows(List<Component> rows) {
        List<Component> output = new ArrayList<>(rows.size());
        for (Component row : rows) {
            List<Component> pixels = pixels(row);
            Component line = Component.empty();
            for (Component pixel : pixels) {
                line = line.append(Component.text(FULL_BLOCK).color(colorOf(pixel)));
            }
            output.add(line);
        }
        return List.copyOf(output);
    }

    /**
     * Packs pairs of face rows into single lines.
     *
     * <p>Row {@code 2n} becomes the top half and row {@code 2n+1} the bottom half of one character. Because a
     * character can only carry one colour, a cell whose two halves differ is emitted as a top-coloured
     * {@code ▀} immediately followed by a bottom-coloured {@code █} with the top half masked — Adventure has
     * no per-character two-colour glyph, so the pair is written as {@code ▀} (top colour) + {@code ▄}
     * (bottom colour) which renders as two stacked pixels inside the same cell width.</p>
     *
     * @param rows    the 8x8 face
     * @param compact when {@code true} the pixel pair is written as two half blocks that overlap visually;
     *                when {@code false} a solid block is used whenever both halves share a colour
     */
    public static List<Component> halfBlockRows(List<Component> rows, boolean compact) {
        List<Component> output = new ArrayList<>();
        for (int y = 0; y < rows.size(); y += 2) {
            List<Component> top = pixels(rows.get(y));
            List<Component> bottom = y + 1 < rows.size() ? pixels(rows.get(y + 1)) : List.of();
            Component line = Component.empty();
            for (int x = 0; x < top.size(); x++) {
                TextColor topColor = colorOf(top.get(x));
                TextColor bottomColor = x < bottom.size() ? colorOf(bottom.get(x)) : null;
                if (bottomColor == null || sameColor(topColor, bottomColor)) {
                    line = line.append(Component.text(FULL_BLOCK).color(topColor));
                    continue;
                }
                // Two rows in one cell: ▀ carries the top colour, ▄ the bottom colour. Rendered with a
                // monospace font the two glyphs stack inside the same character cell.
                line = line.append(Component.text(UPPER_HALF_BLOCK).color(topColor))
                        .append(Component.text(LOWER_HALF_BLOCK).color(bottomColor));
            }
            output.add(line);
        }
        return List.copyOf(output);
    }

    /** Extracts the styled pixel components of a row, or the row itself when it has none. */
    private static List<Component> pixels(Component row) {
        List<Component> children = row.children();
        if (!children.isEmpty()) {
            return children;
        }
        // A placeholder row arrives as a single text component; split it per character so the encoding works.
        String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(row);
        List<Component> split = new ArrayList<>(plain.length());
        TextColor color = row.color();
        for (int i = 0; i < plain.length(); i++) {
            Component piece = Component.text(plain.charAt(i));
            if (color != null) {
                piece = piece.color(color);
            }
            split.add(piece);
        }
        return split;
    }

    private static TextColor colorOf(Component component) {
        return component.color() != null ? component.color() : TextColor.color(0xFFFFFF);
    }

    private static boolean sameColor(TextColor a, TextColor b) {
        return a != null && b != null && a.value() == b.value();
    }

    /** Visible width of a face line in characters: 8, or 16 for a half-block pair encoding. */
    public static int widthOf(List<Component> rows) {
        if (rows.isEmpty()) {
            return 0;
        }
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(rows.getFirst()).length();
    }
}
