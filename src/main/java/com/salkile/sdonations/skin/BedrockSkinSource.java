package com.salkile.sdonations.skin;

import com.salkile.sdonations.util.Json;
import com.salkile.sdonations.util.SdLog;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * Bedrock (Geyser/Floodgate) skin lookup through the public GeyserMC Global API.
 *
 * <p>Floodgate derives a Bedrock player's Java UUID from the Xbox XUID, so the XUID can be recovered
 * from the UUID without any extra plugin API. The Global API then returns the most recently converted
 * skin ({@code texture_id}), which is a regular Java skin hosted by Mojang.</p>
 *
 * <p>Limitations, documented in the README as well: only players who have joined at least once through
 * Floodgate have a converted skin, custom geometry is lost in the conversion, and the conversion may
 * lag behind the player's current skin. When anything is missing the renderer falls back to the
 * configured placeholder instead of failing.</p>
 */
public final class BedrockSkinSource implements SkinSource {

    private static final String API = "https://api.geysermc.org/v2/skin/";
    private static final String TEXTURES = "https://textures.minecraft.net/texture/";

    private final HttpClient client;
    private final ExecutorService imageExecutor;
    private final int timeoutMs;
    private final SdLog log;

    public BedrockSkinSource(HttpClient client, ExecutorService imageExecutor, int timeoutMs, SdLog log) {
        this.client = client;
        this.imageExecutor = imageExecutor;
        this.timeoutMs = timeoutMs;
        this.log = log;
    }

    @Override
    public String name() {
        return "geyser";
    }

    @Override
    public CompletableFuture<Optional<SkinData>> fetch(String playerName, String uuid) {
        Optional<Long> xuid = xuidFromFloodgateUuid(uuid);
        if (xuid.isEmpty()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(API + xuid.get()))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("User-Agent", "SDonations/1.0.1 (Minecraft Paper plugin; salkile)")
                .GET()
                .build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenCompose(response -> {
                    if (response.statusCode() != 200) {
                        log.debug("Geyser API returned HTTP {} for xuid {}", response.statusCode(), xuid.get());
                        return CompletableFuture.completedFuture(Optional.<SkinData>empty());
                    }
                    Optional<String> textureId = Json.parseObject(response.body())
                            .flatMap(object -> Json.string(object, "texture_id"));
                    if (textureId.isEmpty()) {
                        return CompletableFuture.completedFuture(Optional.<SkinData>empty());
                    }
                    String url = TEXTURES + textureId.get();
                    if (!MojangSkinSource.isTrustedTextureHost(url)) {
                        return CompletableFuture.completedFuture(Optional.<SkinData>empty());
                    }
                    return download(url);
                })
                .exceptionally(throwable -> {
                    log.debug("Bedrock skin lookup failed for {}: {}", playerName, throwable.getMessage());
                    return Optional.empty();
                });
    }

    private CompletableFuture<Optional<SkinData>> download(String url) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("User-Agent", "SDonations/1.0.1")
                .GET()
                .build();
        CompletableFuture<Optional<SkinData>> future = new CompletableFuture<>();
        client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray())
                .thenAccept(response -> imageExecutor.execute(() -> {
                    try {
                        if (response.statusCode() != 200 || response.body().length == 0) {
                            future.complete(Optional.empty());
                            return;
                        }
                        BufferedImage image = ImageIO.read(new ByteArrayInputStream(response.body()));
                        future.complete(image == null ? Optional.empty() : Optional.of(new SkinData(image, false)));
                    } catch (Exception e) {
                        future.complete(Optional.empty());
                    }
                }))
                .exceptionally(throwable -> {
                    future.complete(Optional.empty());
                    return null;
                });
        return future;
    }

    /**
     * Floodgate UUIDs are {@code 00000000-0000-0000-xxxx-xxxxxxxxxxxx}, where the last 16 hex digits
     * are the decimal XUID.
     */
    static Optional<Long> xuidFromFloodgateUuid(String uuid) {
        if (uuid == null || uuid.isBlank()) {
            return Optional.empty();
        }
        String normalized = uuid.trim().toLowerCase(Locale.ROOT).replace("-", "");
        if (normalized.length() != 32 || !normalized.matches("[0-9a-f]{32}")) {
            return Optional.empty();
        }
        String prefix = normalized.substring(0, 16);
        if (!prefix.matches("0{16}")) {
            return Optional.empty();
        }
        String tail = normalized.substring(16);
        // Strip the zero-padded version nibble Floodgate writes into the low bits.
        try {
            long xuid = Long.parseUnsignedLong(tail, 16);
            return xuid == 0 ? Optional.empty() : Optional.of(xuid);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
