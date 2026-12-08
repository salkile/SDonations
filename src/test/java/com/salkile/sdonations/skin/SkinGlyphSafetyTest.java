package com.salkile.sdonations.skin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The renderer must only emit characters that exist in Minecraft's own font.
 *
 * <p>A decorative Unicode block such as {@code U+25A9 ▩} is not in {@code minecraft:default} and the client
 * draws the "missing glyph" square with a cross instead — which looks exactly like a broken skin. These
 * tests fail the build if such a character is ever introduced again, in code, defaults or tests.</p>
 */
class SkinGlyphSafetyTest {

    /** Characters the vanilla font provides and that the renderer is allowed to use. */
    private static final Set<Character> ALLOWED = Set.of(
            SkinGlyphs.FULL_BLOCK.charAt(0),
            SkinGlyphs.UPPER_HALF_BLOCK.charAt(0),
            SkinGlyphs.LOWER_HALF_BLOCK.charAt(0),
            ' ');

    private static SkinData skin() {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 8; y < 16; y++) {
            for (int x = 8; x < 16; x++) {
                image.setRGB(x, y, 0xFF000000 | (x * 0x0F0F0F));
            }
        }
        return new SkinData(image, false);
    }

    private static void assertFontSafe(Component component, String what) {
        for (Component child : component.children()) {
            if (!child.children().isEmpty()) {
                assertFontSafe(child, what);
                continue;
            }
            String content = ((TextComponent) child).content();
            for (char c : content.toCharArray()) {
                assertTrue(ALLOWED.contains(c), what + " must not use U+"
                        + String.format("%04X", (int) c) + " ('" + c + "'): not in Minecraft's font");
            }
        }
    }

    @Test
    void composedFaceUsesOnlyFontSafeBlockCharacters() {
        List<Component> rows = FaceComposer.compose(skin());
        assertEquals(8, rows.size());
        for (Component row : rows) {
            assertFontSafe(row, "face row");
            assertEquals(8, row.children().size(), "one block per pixel");
        }
        assertEquals(SkinGlyphs.FULL_BLOCK, ((TextComponent) rows.getFirst().children().getFirst()).content());
    }

    @Test
    void fullBlockEncodingKeepsEveryPixelColor() {
        List<Component> rows = FaceComposer.compose(skin());
        List<Component> encoded = SkinGlyphs.fullBlockRows(rows);
        assertEquals(8, encoded.size());
        for (int y = 0; y < 8; y++) {
            assertEquals(rows.get(y).children().get(y).color(), encoded.get(y).children().get(y).color(),
                    "the colour of pixel (" + y + "," + y + ") must survive encoding");
            assertFontSafe(encoded.get(y), "encoded row");
        }
    }

    @Test
    void halfBlockEncodingHalvesTheHeightAndStaysFontSafe() {
        List<Component> rows = FaceComposer.compose(skin());
        List<Component> compact = SkinGlyphs.halfBlockRows(rows, true);
        assertEquals(4, compact.size(), "8 face rows packed into 4 lines");
        for (Component line : compact) {
            assertFontSafe(line, "half-block line");
        }
    }

    @Test
    void theOldDecorativePlaceholderCharacterIsGone() {
        // U+25A9 is not in the vanilla font; it must not exist anywhere in the bundled configuration.
        for (String resource : List.of("config.yml", "announcements.yml", "messages.yml")) {
            String content = readResource(resource);
            assertFalse(content.contains("\u25A9"),
                    resource + " still uses U+25A9, which renders as a missing-glyph square in Minecraft");
        }
        assertFalse(readResource("config.yml").contains("\u25A8"),
                "U+25A8 is not in the vanilla font either");
    }

    private static String readResource(String name) {
        try (var stream = SkinGlyphSafetyTest.class.getClassLoader().getResourceAsStream(name)) {
            assertNotNull(stream, name + " must be on the classpath");
            return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            fail("could not read " + name + ": " + e.getMessage());
            return "";
        }
    }
}
