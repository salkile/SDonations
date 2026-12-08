package com.salkile.sdonations.skin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.*;

class FaceComposerTest {

    private static SkinData skin(int faceArgb, int overlayArgb) {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 8; y < 16; y++) {
            for (int x = 8; x < 16; x++) {
                image.setRGB(x, y, faceArgb);
                image.setRGB(40 + x - 8, y, overlayArgb);
            }
        }
        return new SkinData(image, false);
    }

    @Test
    void rendersEightRowsOfEightPixels() {
        var rows = FaceComposer.compose(skin(new Color(1, 2, 3).getRGB(), 0));
        assertEquals(8, rows.size());
        assertEquals(8, rows.getFirst().children().size());
        assertEquals(FaceComposer.PIXEL, ((TextComponent) rows.getFirst().children().getFirst()).content());
    }

    @Test
    void usesBaseFaceColorWhenOverlayIsTransparent() {
        var rows = FaceComposer.compose(skin(new Color(10, 20, 30).getRGB(), 0));
        var color = rows.getFirst().children().getFirst().color();
        assertNotNull(color);
        assertEquals(0x0A141E, color.value());
    }

    @Test
    void appliesOpaqueHatLayer() {
        var rows = FaceComposer.compose(skin(new Color(10, 20, 30).getRGB(), 0xFF00FF00));
        assertEquals(0x00FF00, rows.getFirst().children().getFirst().color().value());
    }

    @Test
    void rejectsUnusableSkin() {
        assertTrue(FaceComposer.compose(new SkinData(new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB), false)).isEmpty());
        assertTrue(FaceComposer.compose(null).isEmpty());
    }

    /**
     * The regression that produced a "green grid" in game: the face must come from the front of the head
     * at (8,8), never from the top of the head at (8,0) and never from the side at (0,8).
     */
    @Test
    void readsTheFrontFaceAndNotTheTopOrTheSides() {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        fill(image, 8, 8, 0xFFFF0000);   // front face  -> red
        fill(image, 8, 0, 0xFF0000FF);   // top of head -> blue
        fill(image, 0, 8, 0xFF00FF00);   // right side  -> green
        var rows = FaceComposer.compose(new SkinData(image, false));
        for (Component row : rows) {
            for (Component pixel : row.children()) {
                assertEquals(0xFF0000, pixel.color().value(), "every pixel must come from the front face");
            }
        }
    }

    @Test
    void keepsRowOrderTopToBottom() {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 8; y++) {
            // Each face row a distinct grey level so a vertical flip is detectable.
            fill(image, 8, 8 + y, 0xFF000000 | (y * 0x101010));
        }
        var rows = FaceComposer.compose(new SkinData(image, false));
        for (int y = 0; y < 8; y++) {
            assertEquals(y * 0x101010, rows.get(y).children().getFirst().color().value(),
                    "row " + y + " must not be flipped");
        }
    }

    @Test
    void averagesBlocksOfHdSkinsInsteadOfDroppingRows() {
        // 128x128 skin: the face occupies (16,16)-(31,31); the last output row must still exist.
        BufferedImage image = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        fill(image, 16, 16, 0xFF102030);
        fill(image, 30, 30, 0xFFAABBCC); // bottom-right corner of the HD face region
        var rows = FaceComposer.compose(new SkinData(image, true));
        assertEquals(8, rows.size());
        assertEquals(0x102030, rows.getFirst().children().getFirst().color().value());
        assertEquals(0xAABBCC, rows.getLast().children().getLast().color().value());
    }

    @Test
    void halfTransparentHatIsBlendedNotIgnored() {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        fill(image, 8, 8, 0xFF000000);          // black face
        fill(image, 40, 8, 0x80FFFFFF);         // 50% white hat
        int color = FaceComposer.pixelColor(new SkinData(image, false), 0, 0);
        int red = (color >> 16) & 0xFF;
        assertTrue(red > 0x60 && red < 0xA0, "expected a blended grey, got " + red);
    }

    @Test
    void legacySkinWithoutHatQuadrantStillRenders() {
        // 64x32 skins have no second layer at (40,8); the base face must be used unchanged.
        BufferedImage image = new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB);
        fill(image, 8, 8, 0xFF3366CC);
        var rows = FaceComposer.compose(new SkinData(image, false));
        assertEquals(8, rows.size());
        assertEquals(0x3366CC, rows.getFirst().children().getFirst().color().value());
    }

    @Test
    void inlineKeepsRowsOnTheirOwnLines() {
        var rows = FaceComposer.compose(skin(new Color(1, 2, 3).getRGB(), 0));
        String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(FaceComposer.inline(rows, "\n", null));
        assertEquals(8, plain.split("\n").length);
    }

    @Test
    void floodgateUuidYieldsXuid() {
        // Floodgate shape: zero high bits, XUID in the low 64 bits.
        assertEquals(Long.parseLong("2535432196048835"),
                BedrockSkinSource.xuidFromFloodgateUuid("00000000-0000-0000-0009-01f64f65c7c3").orElse(-1L));
        assertTrue(BedrockSkinSource.xuidFromFloodgateUuid("069a79f4-44e9-4726-a5be-fca90e38aaf5").isEmpty());
        assertTrue(BedrockSkinSource.xuidFromFloodgateUuid("not-a-uuid").isEmpty());
        assertTrue(BedrockSkinSource.xuidFromFloodgateUuid(null).isEmpty());
    }

    @Test
    void onlyTrustedTextureHostsAreAccepted() {
        assertTrue(MojangSkinSource.isTrustedTextureHost("https://textures.minecraft.net/texture/abc"));
        assertTrue(MojangSkinSource.isTrustedTextureHost("http://textures.minecraft.net/texture/abc"),
                "Mojang still serves http texture URLs; the scheme is upgraded before download");
        assertFalse(MojangSkinSource.isTrustedTextureHost("https://evil.example.com/skin.png"));
        assertFalse(MojangSkinSource.isTrustedTextureHost("ftp://textures.minecraft.net/texture/abc"));
        assertFalse(MojangSkinSource.isTrustedTextureHost("https://textures.minecraft.net.evil.com/x.png"));
    }

    private static void fill(BufferedImage image, int originX, int originY, int argb) {
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                if (originX + x < image.getWidth() && originY + y < image.getHeight()) {
                    image.setRGB(originX + x, originY + y, argb);
                }
            }
        }
    }
}
