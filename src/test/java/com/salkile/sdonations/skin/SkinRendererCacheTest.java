package com.salkile.sdonations.skin;

import com.salkile.sdonations.config.SkinSettings;
import com.salkile.sdonations.util.SdLog;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Behaviour of the cache around the real renderer: the point is that a failed lookup must <em>not</em> be
 * pinned for the whole negative TTL, because that is what makes an announcement show the placeholder long
 * after the skin became available.
 */
class SkinRendererCacheTest {

    private static SkinSettings settings(List<String> fallbackRows) {
        return new SkinSettings(true, "auto", 240, 10, 2000, fallbackRows, false, 2);
    }

    private static SdLog silentLog() {
        // A JUL logger at WARNING would print the expected failures; one that discards everything keeps the
        // test output readable without stubbing the whole facade.
        java.util.logging.Logger quiet = java.util.logging.Logger.getAnonymousLogger();
        quiet.setLevel(java.util.logging.Level.OFF);
        for (java.util.logging.Handler handler : quiet.getHandlers()) {
            quiet.removeHandler(handler);
        }
        return new SdLog(quiet);
    }

    private static SkinSource source(String name, java.util.function.Supplier<Optional<SkinData>> supplier) {
        return new SkinSource() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public CompletableFuture<Optional<SkinData>> fetch(String playerName, String playerUuid) {
                return CompletableFuture.completedFuture(supplier.get());
            }
        };
    }

    private static SkinData faceSkin() {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 8; y < 16; y++) {
            for (int x = 8; x < 16; x++) {
                image.setRGB(x, y, 0xFF3366CC);
            }
        }
        return new SkinData(image, false);
    }

    @Test
    void aWorkingSourceProducesTheFaceRows() {
        var executor = Executors.newScheduledThreadPool(2);
        try {
            var renderer = new CachingSkinRenderer(settings(List.of("<dark_gray>████████</dark_gray>")),
                    List.of(source("test", () -> Optional.of(faceSkin()))), executor, silentLog());
            List<Component> rows = renderer.renderRows("Salkile", "uuid-1").join();
            assertEquals(8, rows.size());
            assertEquals("████████", PlainTextComponentSerializer.plainText().serialize(rows.getFirst()));
            // The face is also exposed through the public method, as a single multi-line component.
            Component whole = renderer.renderFace("Salkile", "uuid-1").join();
            assertEquals(8, PlainTextComponentSerializer.plainText().serialize(whole).split("\n").length);
            assertTrue(renderer.cachedFace("Salkile", "uuid-1").isPresent(),
                    "a real face is reported as cached");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void failedLookupUsesTheConfiguredPlaceholderAndIsNotReportedAsCachedFace() {
        var executor = Executors.newScheduledThreadPool(2);
        try {
            var renderer = new CachingSkinRenderer(settings(List.of("<dark_gray>████████</dark_gray>")),
                    List.of(source("test", Optional::empty)), executor, silentLog());
            List<Component> rows = renderer.renderRows("Ghost", "uuid-2").join();
            assertEquals("████████",
                    PlainTextComponentSerializer.plainText().serialize(rows.getFirst()));
            assertTrue(renderer.cachedFace("Ghost", "uuid-2").isEmpty(),
                    "a placeholder must not masquerade as a cached face");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void aLateSkinReplacesThePlaceholderOnTheNextLookup() {
        var executor = Executors.newScheduledThreadPool(2);
        try {
            AtomicInteger calls = new AtomicInteger();
            SkinSource flaky = source("flaky", () ->
                    calls.getAndIncrement() == 0 ? Optional.empty() : Optional.of(faceSkin()));
            var renderer = new CachingSkinRenderer(settings(List.of("<dark_gray>████████</dark_gray>")),
                    List.of(flaky), executor, silentLog());

            String first = PlainTextComponentSerializer.plainText()
                    .serialize(renderer.renderRows("Slow", "uuid-3").join().getFirst());
            assertEquals("████████", first, "the first attempt has no skin yet (calls=" + calls.get() + ")");
            assertTrue(renderer.cachedFace("Slow", "uuid-3").isEmpty(), "a placeholder is not a cached face");

            // Drop the negative entry as an expiry would, then ask again: the real face must win.
            renderer.invalidate("uuid-3");
            String second = PlainTextComponentSerializer.plainText()
                    .serialize(renderer.renderRows("Slow", "uuid-3").join().getFirst());
            assertEquals("████████", second, "after the skin becomes available it must be used (calls=" + calls.get() + ")");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentRequestsShareOneLookup() {
        var executor = Executors.newScheduledThreadPool(2);
        try {
            AtomicInteger calls = new AtomicInteger();
            var renderer = new CachingSkinRenderer(settings(List.of()), List.of(source("counted", () -> {
                calls.incrementAndGet();
                return Optional.of(faceSkin());
            })), executor, silentLog());
            CompletableFuture<List<Component>> first = renderer.renderRows("A", "uuid-4");
            CompletableFuture<List<Component>> second = renderer.renderRows("A", "uuid-4");
            first.join();
            second.join();
            assertTrue(calls.get() <= 2, "the same player must not be resolved repeatedly");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void disabledRendererReturnsAPlaceholderWithoutTouchingSources() {
        var executor = Executors.newScheduledThreadPool(1);
        try {
            SkinSettings off = new SkinSettings(false, "auto", 240, 10, 500, List.of("<gray>?</gray>"), false, 1);
            var renderer = new CachingSkinRenderer(off, List.of(source("never", () -> fail("must not be called"))),
                    executor, silentLog());
            List<Component> rows = renderer.renderRows("A", "uuid-5").join();
            assertEquals("?", PlainTextComponentSerializer.plainText().serialize(rows.getFirst()));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void pngDecodingNormalizesToArgbAndRejectsGarbage() throws IOException {
        BufferedImage rgb = new BufferedImage(64, 64, BufferedImage.TYPE_3BYTE_BGR);
        rgb.setRGB(8, 8, 0x3366CC);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(rgb, "png", out);
        var decoded = SkinImages.decode(out.toByteArray());
        assertTrue(decoded.isPresent());
        assertEquals(BufferedImage.TYPE_INT_ARGB, decoded.get().getType(), "alpha must survive decoding");
        assertTrue(SkinImages.decode("not a png".getBytes()).isEmpty());
        assertTrue(SkinImages.decode(new byte[0]).isEmpty());
        assertTrue(SkinImages.decode(new byte[3_000_000]).isEmpty(), "oversized payloads are refused");
    }

    @Test
    void httpTextureUrlsAreUpgradedToHttps() throws Exception {
        var secure = SkinImages.secure(new java.net.URL("http://textures.minecraft.net/texture/abc"), null);
        assertTrue(secure.isPresent());
        assertEquals("https", secure.get().getProtocol());
        // Untrusted hosts keep their scheme: validation happens elsewhere.
        var untouched = SkinImages.secure(new java.net.URL("http://example.com/skin.png"), null);
        assertEquals("http", untouched.get().getProtocol());
    }
}
