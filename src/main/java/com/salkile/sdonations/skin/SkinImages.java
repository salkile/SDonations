package com.salkile.sdonations.skin;

import com.salkile.sdonations.util.SdLog;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.util.Locale;
import java.util.Optional;

/**
 * Decoding helpers shared by every {@link SkinSource}.
 *
 * <p>Two real-world details are handled here so each source does not have to:</p>
 * <ul>
 *   <li>Mojang profiles still hand out <b>http</b> texture URLs. Java's {@code HttpURLConnection}
 *       follows that fine, but Java's {@code HttpClient} refuses plain {@code http} and would fail the
 *       whole lookup; the URL is therefore upgraded to https for the known texture hosts.</li>
 *   <li>skins may be 64x32 (legacy), 64x64 or "HD" (128+, always square). Everything is normalized to
 *       an ARGB image with a usable head region before it reaches {@link FaceComposer}.</li>
 * </ul>
 */
public final class SkinImages {

    /** Refuse anything larger than this; a skin is a few KiB at most. */
    private static final int MAX_BYTES = 2_000_000;

    private SkinImages() {
    }

    /** Decodes PNG bytes into an ARGB skin image, or empty when the payload is not a usable skin. */
    public static Optional<BufferedImage> decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            return Optional.empty();
        }
        try {
            BufferedImage raw = ImageIO.read(new ByteArrayInputStream(bytes));
            return normalize(raw);
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** Ensures the image is ARGB and large enough for the 64x64 head layout. */
    public static Optional<BufferedImage> normalize(BufferedImage raw) {
        if (raw == null) {
            return Optional.empty();
        }
        if (raw.getWidth() < 64 || raw.getHeight() < 32) {
            return Optional.empty();
        }
        if (raw.getType() == BufferedImage.TYPE_INT_ARGB) {
            return Optional.of(raw);
        }
        BufferedImage copy = new BufferedImage(raw.getWidth(), raw.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = copy.createGraphics();
        try {
            graphics.drawImage(raw, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        return Optional.of(copy);
    }

    /**
     * Upgrades {@code http} to {@code https} for Mojang texture hosts.
     *
     * <p>Only the scheme is changed and only for hosts the plugin already trusts; a URL for any other
     * host is returned untouched so the caller's own validation still applies.</p>
     */
    public static Optional<URL> secure(URL url, SdLog log) {
        if (url == null) {
            return Optional.empty();
        }
        if ("https".equalsIgnoreCase(url.getProtocol())) {
            return Optional.of(url);
        }
        String host = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
        boolean trusted = host.equals("textures.minecraft.net") || host.endsWith(".textures.minecraft.net");
        if (!"http".equalsIgnoreCase(url.getProtocol()) || !trusted) {
            return Optional.of(url);
        }
        try {
            URL secure = URI.create("https://" + url.getAuthority() + url.getFile()).toURL();
            if (log != null) {
                log.debug("Upgraded skin texture URL to https for {}", host);
            }
            return Optional.of(secure);
        } catch (IllegalArgumentException | MalformedURLException e) {
            return Optional.empty();
        }
    }
}
