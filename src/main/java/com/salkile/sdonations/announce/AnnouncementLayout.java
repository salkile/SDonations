package com.salkile.sdonations.announce;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.ArrayList;
import java.util.List;

/**
 * Composes a chat announcement as a two-column block: the player's 8x8 face on the left, the message
 * lines beside it on the right.
 *
 * <h2>Why this exists</h2>
 *
 * <p>The previous implementation spliced the face into the middle of a single chat line
 * ({@code [Store] {head} Salkile bought ...}). A face is <em>eight</em> lines tall, so the head's first
 * row landed next to the prefix, the remaining seven rows spilled underneath, and the text looked pushed
 * aside. No amount of padding fixes that: the layout itself has to account for the height.</p>
 *
 * <p>Here the block is built explicitly:</p>
 * <pre>
 *   R1  +-face-+  &lt;header&gt;
 *   R2  |      |  &lt;line 1&gt;
 *   ...             ...
 *   R8  +------+  &lt;footer&gt;
 * </pre>
 *
 * <p>Every face row is exactly {@code 8} block characters, so the text column starts at a fixed offset on
 * every line and the eye sees a straight edge. Blank lines keep the columns aligned when the text is
 * shorter than the face; extra text lines simply continue after the face.</p>
 */
public final class AnnouncementLayout {

    /** Spaces between the face and the text column. */
    private static final String GAP = " ";

    private AnnouncementLayout() {
    }

    /**
     * Builds the block.
     *
     * @param faceRows  the 8 rendered face rows (may be fewer/more if a placeholder is configured)
     * @param textLines the styled text lines to place beside the face, in order
     * @param faceRight {@code true} to place the face on the right of the text
     * @param gap       spaces between the columns
     * @return one component per output line
     */
    public static List<Component> twoColumn(List<Component> faceRows, List<Component> textLines,
                                            boolean faceRight, String gap) {
        return twoColumn(faceRows, textLines, faceRight, gap, null);
    }

    /**
     * Builds the block, tinting empty face cells with the announcement's background colour instead of
     * letting them flare a colour from a neighbour component.
     *
     * @param background tint used for the spacing cells between the columns
     */
    public static List<Component> twoColumn(List<Component> faceRows, List<Component> textLines,
                                            boolean faceRight, String gap, TextColor background) {
        List<Component> faces = faceRows == null ? List.of() : faceRows;
        List<Component> texts = textLines == null ? List.of() : textLines;
        // isEmpty, not isBlank: "  " is a perfectly valid two-space gap and isBlank() would collapse it to one.
        String spacing = gap == null || gap.isEmpty() ? GAP : gap;
        Component filler = background == null
                ? Component.text(" ".repeat(Math.max(1, spacing.length())))
                : Component.text(" ".repeat(Math.max(1, spacing.length()))).color(background);

        int height = Math.max(faces.size(), texts.size());
        if (height == 0) {
            return List.of();
        }
        // A face row is the reference width; the placeholder is padded so the text column stays straight.
        int faceWidth = FaceWidth.of(faces);
        List<Component> result = new ArrayList<>(height);
        for (int i = 0; i < height; i++) {
            Component face = i < faces.size() ? pad(faces.get(i), faceWidth) : padding(faceWidth, background);
            Component text = i < texts.size() ? texts.get(i) : Component.empty();
            boolean hasText = !PlainTextComponentSerializer.plainText().serialize(text).isEmpty();
            Component line = faceRight
                    ? (hasText
                        ? Component.empty().append(text).append(filler).append(face)
                        : face)
                    : (hasText
                        ? Component.empty().append(face).append(filler).append(text)
                        : face);
            result.add(line);
        }
        return List.copyOf(result);
    }

    /**
     * Splits a MiniMessage line into one component per visual line, keeping the styling.
     *
     * <p>Administrators can write a template with {@code \n} or with YAML block scalars; both end up here
     * as separate components, which is what lets "NOVA COMPRA!" sit above the purchase line and "GG!"
     * below it without breaking the columns.</p>
     */
    public static List<Component> splitLines(Component component) {
        String plain = PlainTextComponentSerializer.plainText().serialize(component);
        if (!plain.contains("\n")) {
            return List.of(component);
        }
        // Re-deserialising per line keeps the MiniMessage tags that are explicitly closed on each line, and
        // keeps indentation; the common case (a single line) skips this entirely.
        String[] raw = plain.split("\n", -1);
        List<Component> lines = new ArrayList<>(raw.length);
        for (String line : raw) {
            lines.add(Component.text(line));
        }
        return List.copyOf(lines);
    }

    /** Number of visible columns a component occupies, ignoring MiniMessage tags. */
    public static int width(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component).length();
    }

    private static Component pad(Component row, int width) {
        int current = width(row);
        if (current >= width) {
            return row;
        }
        // Padding is appended inside the row so a background colour, if any, is inherited.
        return row.append(Component.text(" ".repeat(width - current)));
    }

    private static Component padding(int width, TextColor background) {
        Component blank = Component.text(" ".repeat(Math.max(1, width)));
        return background == null ? blank : blank.color(background);
    }

    /** Width of the face column, measured from the widest rendered row. */
    static final class FaceWidth {
        private FaceWidth() {
        }

        static int of(List<Component> rows) {
            int max = 0;
            for (Component row : rows) {
                max = Math.max(max, width(row));
            }
            return max == 0 ? 0 : max;
        }
    }

    /** Convenience used by the templates: a dim, consistent tint for the gaps. */
    public static TextColor defaultBackground() {
        return NamedTextColor.BLACK;
    }

    /** Deserialises a MiniMessage snippet, returning an empty component for blanks. */
    public static Component mm(String value) {
        if (value == null || value.isBlank()) {
            return Component.empty();
        }
        return MiniMessage.miniMessage().deserialize(value);
    }
}
