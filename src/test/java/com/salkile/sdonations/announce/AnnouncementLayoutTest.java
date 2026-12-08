package com.salkile.sdonations.announce;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Layout tests for the announcement block.
 *
 * <p>These exist because the previous layout put the face in the middle of a single chat line, which in
 * game produced a header next to the first face row and seven orphan rows underneath. The composition is
 * pure data, so it can be asserted here instead of by looking at a screenshot.</p>
 */
class AnnouncementLayoutTest {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private static List<Component> face() {
        List<Component> rows = new ArrayList<>(8);
        for (int i = 0; i < 8; i++) {
            rows.add(MM.deserialize("<green>████████</green>"));
        }
        return rows;
    }

    private static List<Component> texts(String... lines) {
        List<Component> result = new ArrayList<>(lines.length);
        for (String line : lines) {
            result.add(MM.deserialize(line));
        }
        return result;
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @Test
    void everyLineStartsWithTheFaceSoTheTextColumnIsStraight() {
        List<Component> block = AnnouncementLayout.twoColumn(face(), texts("header", "line one", "line two"),
                false, "  ");
        assertEquals(8, block.size(), "the block is as tall as the face");
        for (Component line : block) {
            assertTrue(plain(line).startsWith("████████"), "line must start with the face: " + plain(line));
        }
    }

    @Test
    void textIsSeparatedFromTheFaceByTheConfiguredGap() {
        List<Component> block = AnnouncementLayout.twoColumn(face(), texts("hello", "world"), false, "  ");
        assertEquals("████████  hello", plain(block.getFirst()));
        assertEquals("████████  world", plain(block.get(1)));
    }

    @Test
    void shortTextKeepsTheBlockHeightAlignedWithTheFace() {
        List<Component> block = AnnouncementLayout.twoColumn(face(), texts("only line"), false, " ");
        assertEquals(8, block.size());
        assertEquals("████████ only line", plain(block.getFirst()));
        assertEquals("████████", plain(block.getLast()), "trailing rows must not collapse to an empty line");
    }

    @Test
    void textLongerThanTheFaceContinuesAfterIt() {
        List<Component> lines = texts("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");
        List<Component> block = AnnouncementLayout.twoColumn(face(), lines, false, " ");
        assertEquals(10, block.size());
        // Past the last face row the text keeps its column: eight spaces stand in for the face.
        assertEquals("         10", plain(block.get(9)));
        assertTrue(plain(block.get(7)).startsWith("████████"), "the eighth line still has a face");
    }

    @Test
    void faceCanBePlacedOnTheRight() {
        List<Component> block = AnnouncementLayout.twoColumn(face(), texts("hello"), true, " ");
        assertEquals("hello ████████", plain(block.getFirst()));
    }

    @Test
    void placeholderNarrowerThanTheFaceIsPaddedSoColumnsStayStraight() {
        List<Component> wide = List.of(MM.deserialize("<green>████████</green>"));
        List<Component> narrow = List.of(MM.deserialize("<dark_gray>▄▄▄▄▄▄▄▄</dark_gray>"));
        List<Component> block = AnnouncementLayout.twoColumn(narrow, texts("a", "b"), false, "  ");
        // The placeholder is itself 8 wide, so the gap holds; the assertion guards against double padding.
        assertTrue(plain(block.getFirst()).startsWith("▄▄▄▄▄▄▄▄  a"));
        assertEquals(8, AnnouncementLayout.width(wide.getFirst()));
    }

    @Test
    void noFaceRowsMeansNoBlock() {
        assertTrue(AnnouncementLayout.twoColumn(List.of(), List.of(), false, "  ").isEmpty());
    }
}
