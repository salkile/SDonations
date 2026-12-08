package com.salkile.sdonations.skin;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * Skin source that reuses the texture already loaded by the server for online players.
 *
 * <p>This avoids a Mojang HTTP round-trip for players who are currently connected (the common case for
 * a purchase announcement). It is still fully asynchronous and it is the fastest way to show the real
 * face of the player who ran {@code /sd test simulate}.</p>
 *
 * <p>{@code http} texture URLs are upgraded to {@code https} before connecting, because Java refuses
 * cleartext through {@code HttpClient} and mixed-content redirects make the download fail silently.</p>
 */
public final class ProfileSkinSource implements SkinSource {

    private final ExecutorService executor;
    private final TextureLookup textureLookup;
    private final int timeoutMs;

    public ProfileSkinSource(ExecutorService executor, TextureLookup textureLookup, int timeoutMs) {
        this.executor = executor;
        this.textureLookup = textureLookup;
        this.timeoutMs = timeoutMs;
    }

    @Override
    public String name() {
        return "server-profile";
    }

    @Override
    public CompletableFuture<Optional<SkinData>> fetch(String playerName, String playerUuid) {
        Optional<TextureReference> reference = textureLookup.lookup(playerName, playerUuid);
        if (reference.isEmpty()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        TextureReference texture = reference.get();
        CompletableFuture<Optional<SkinData>> future = new CompletableFuture<>();
        executor.execute(() -> {
            Optional<URL> url = SkinImages.secure(texture.url(), null);
            if (url.isEmpty()) {
                future.complete(Optional.empty());
                return;
            }
            try {
                URLConnection connection = url.get().openConnection();
                connection.setConnectTimeout(timeoutMs);
                connection.setReadTimeout(timeoutMs);
                connection.setUseCaches(false);
                connection.setRequestProperty("User-Agent", "SDonations/1.0.1");
                try (InputStream input = connection.getInputStream()) {
                    byte[] bytes = input.readAllBytes();
                    future.complete(SkinImages.decode(bytes).map(image -> new SkinData(image, texture.slim())));
                }
            } catch (IOException | RuntimeException e) {
                future.complete(Optional.empty());
            }
        });
        return future;
    }

    /**
     * Resolves the skin texture of a player from the server's profile.
     *
     * <p>Implementations must be non-blocking and must run on the server thread; they only read data the
     * server already has in memory.</p>
     */
    @FunctionalInterface
    public interface TextureLookup {
        Optional<TextureReference> lookup(String playerName, String playerUuid);
    }

    /** Texture URL plus the slim/classic model flag, when the server knows it. */
    public record TextureReference(URL url, boolean slim) {
        public TextureReference {
            if (url == null) {
                throw new IllegalArgumentException("url");
            }
        }
    }

    /** Legacy helper kept for source compatibility with the previous signature. */
    public static Optional<TextureReference> of(Optional<URL> url) {
        return url.map(value -> new TextureReference(value, false));
    }

    /** Utility used by {@link MojangSkinSource} too: reads a PNG from an input stream defensively. */
    static Optional<BufferedImage> read(InputStream input) {
        try {
            return SkinImages.normalize(ImageIO.read(input));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
