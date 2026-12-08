package com.salkile.sdonations.skin;

import com.salkile.sdonations.util.Json;
import com.salkile.sdonations.util.SdLog;
import com.google.gson.JsonObject;

import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;

/**
 * Official Mojang session/profile lookup.
 *
 * <ol>
 *   <li>{@code /users/profiles/minecraft/{name}} resolves a name into a UUID (rate limited by
 *       Mojang, so callers must cache — see {@code CachingSkinRenderer});</li>
 *   <li>{@code /session/minecraft/profile/{uuid}} returns the signed {@code textures} property;</li>
 *   <li>the property is base64 JSON; {@code textures.SKIN.url} points at the PNG.</li>
 * </ol>
 *
 * <p>The URL is validated against the Mojang texture hosts before it is fetched, so a tampered
 * profile cannot make the server download arbitrary content.</p>
 */
public final class MojangSkinSource implements SkinSource {

    private static final String USER_AGENT = "SDonations/1.0.1 (Minecraft Paper plugin; salkile)";

    /**
     * Name -> UUID memo.
     *
     * <p>{@code api.mojang.com} rate limits hard and answers 429 when hammered, which would turn into a
     * placeholder for every player during a burst of purchases. The mapping never changes for a given name,
     * so it is cached here (bounded) instead of being asked again for every announcement.</p>
     */
    private final Map<String, UUID> nameCache = new ConcurrentHashMap<>();
    private static final int NAME_CACHE_LIMIT = 2000;

    private final HttpClient client;
    private final ExecutorService imageExecutor;
    private final int timeoutMs;
    private final SdLog log;

    public MojangSkinSource(HttpClient client, ExecutorService imageExecutor, int timeoutMs, SdLog log) {
        this.client = client;
        this.imageExecutor = imageExecutor;
        this.timeoutMs = timeoutMs;
        this.log = log;
    }

    @Override
    public String name() {
        return "mojang";
    }

    @Override
    public CompletableFuture<Optional<SkinData>> fetch(String playerName, String uuid) {
        return fetchByName(playerName)
                .thenCompose(result -> result.isPresent() || uuid == null || uuid.isBlank()
                        ? CompletableFuture.completedFuture(result)
                        : fetchProfile(uuidOf(uuid).orElse(null)))
                .exceptionally(throwable -> {
                    log.debug("Mojang skin lookup failed for {}: {}", playerName, rootMessage(throwable));
                    return Optional.empty();
                });
    }

    /**
     * Resolves a name to a UUID and then to a skin.
     *
     * <p>The name is authoritative on purpose. On an <b>offline-mode</b> server the UUID the player is
     * known by locally is derived from their name and does not exist in Mojang's database, so the session
     * server answers 204 and a UUID-first lookup would fail for every player — which is exactly how an
     * announcement ends up showing a placeholder. Asking for the name first works in both online and
     * offline mode.</p>
     */
    private CompletableFuture<Optional<SkinData>> fetchByName(String playerName) {
        if (playerName == null || playerName.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return resolveUuid(playerName)
                .thenCompose(optionalUuid -> optionalUuid.isEmpty()
                        ? CompletableFuture.completedFuture(Optional.<SkinData>empty())
                        : fetchProfile(optionalUuid.get()));
    }

    /** Resolves an in-game name to the Mojang UUID it belongs to. */
    private CompletableFuture<Optional<UUID>> resolveUuid(String playerName) {
        UUID cached = nameCache.get(playerName.toLowerCase(java.util.Locale.ROOT));
        if (cached != null) {
            return CompletableFuture.completedFuture(Optional.of(cached));
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "https://api.mojang.com/users/profiles/minecraft/" + urlEncode(playerName)))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .GET()
                .build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    if (response.statusCode() == 429) {
                        log.warn("Mojang is rate limiting the name lookup for " + playerName
                                + "; the face will use the placeholder until the background retry succeeds.");
                        return Optional.<UUID>empty();
                    }
                    if (response.statusCode() != 200) {
                        log.debug("Mojang name lookup for {} returned HTTP {}", playerName, response.statusCode());
                        return Optional.<UUID>empty();
                    }
                    Optional<UUID> resolved = Json.parseObject(response.body())
                            .flatMap(object -> Json.string(object, "id"))
                            .flatMap(MojangSkinSource::dashUuid);
                    resolved.ifPresent(uuid -> {
                        if (nameCache.size() >= NAME_CACHE_LIMIT) {
                            nameCache.clear();
                        }
                        nameCache.put(playerName.toLowerCase(java.util.Locale.ROOT), uuid);
                    });
                    return resolved;
                });
    }

    private CompletableFuture<Optional<SkinData>> fetchProfile(UUID uuid) {
        if (uuid == null) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        String undashed = uuid.toString().replace("-", "");
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "https://sessionserver.mojang.com/session/minecraft/profile/" + undashed))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .GET()
                .build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenCompose(response -> {
                    if (response.statusCode() == 204 || response.statusCode() == 404) {
                        log.debug("No Mojang profile for {} (HTTP {})", uuid, response.statusCode());
                        return CompletableFuture.completedFuture(Optional.<SkinData>empty());
                    }
                    if (response.statusCode() != 200) {
                        log.debug("Mojang profile lookup for {} returned HTTP {}", uuid, response.statusCode());
                        return CompletableFuture.completedFuture(Optional.<SkinData>empty());
                    }
                    Optional<TextureReference> texture = extractTexture(response.body());
                    if (texture.isEmpty()) {
                        return CompletableFuture.completedFuture(Optional.<SkinData>empty());
                    }
                    return downloadSkin(texture.get());
                });
    }

    private CompletableFuture<Optional<SkinData>> downloadSkin(TextureReference texture) {
        Optional<URL> secured = SkinImages.secure(texture.url(), log);
        if (secured.isEmpty()) {
            log.debug("Skin texture URL could not be used: {}", texture.url());
            return CompletableFuture.completedFuture(Optional.empty());
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(secured.get().toString()))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
        CompletableFuture<Optional<SkinData>> future = new CompletableFuture<>();
        client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray())
                .thenAccept(response -> imageExecutor.execute(() -> {
                    try {
                        if (response.statusCode() != 200) {
                            log.debug("Skin texture download returned HTTP {}", response.statusCode());
                            future.complete(Optional.empty());
                            return;
                        }
                        // SkinImages validates the size, keeps the alpha channel and rejects tiny images.
                        future.complete(SkinImages.decode(response.body())
                                .map(image -> new SkinData(image, texture.slim())));
                    } catch (RuntimeException e) {
                        future.complete(Optional.empty());
                    }
                }))
                .exceptionally(throwable -> {
                    log.debug("Skin texture download failed: {}", rootMessage(throwable));
                    future.complete(Optional.empty());
                    return null;
                });
        return future;
    }

    private Optional<TextureReference> extractTexture(String profileJson) {
        return Json.parseObject(profileJson)
                .flatMap(object -> Json.objectArray(object, "properties").stream().findFirst())
                .flatMap(property -> Json.string(property, "value"))
                .flatMap(this::decodeTextureProperty);
    }

    private Optional<TextureReference> decodeTextureProperty(String base64Value) {
        try {
            String json = new String(Base64.getDecoder().decode(base64Value), StandardCharsets.UTF_8);
            return Json.parseObject(json)
                    .flatMap(object -> Json.object(object, "textures"))
                    .flatMap(textures -> {
                        Optional<JsonObject> skin = Json.object(textures, "SKIN");
                        if (skin.isEmpty()) {
                            return Optional.empty();
                        }
                        Optional<String> url = Json.string(skin.get(), "url");
                        if (url.isEmpty() || !isTrustedTextureHost(url.get())) {
                            log.warn("Refusing skin texture from untrusted host: {}", url.orElse("<none>"));
                            return Optional.empty();
                        }
                        String model = Json.string(skin.get(), "metadata", "model").orElse("classic");
                        try {
                            return Optional.of(new TextureReference(URI.create(url.get()).toURL(),
                                    "slim".equalsIgnoreCase(model)));
                        } catch (IllegalArgumentException | java.net.MalformedURLException e) {
                            return Optional.empty();
                        }
                    });
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Only the hosts Mojang uses for skin textures are accepted. */
    static boolean isTrustedTextureHost(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            // Mojang still hands out http:// texture URLs for some profiles; the host check below is what
            // actually keeps this safe, and the scheme is upgraded to https before the download.
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
                return false;
            }
            String host = uri.getHost();
            if (host == null) {
                return false;
            }
            String lower = host.toLowerCase(java.util.Locale.ROOT);
            return lower.equals("textures.minecraft.net")
                    || lower.endsWith(".textures.minecraft.net")
                    || lower.equals("sessionserver.mojang.com")
                    || lower.equals("api.mojang.com");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Parses a UUID reported by a store; returns empty when the value is malformed. */
    private static Optional<UUID> uuidOf(String raw) {
        try {
            return Optional.of(UUID.fromString(raw.trim()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Optional<UUID> dashUuid(String raw) {
        String value = raw.trim();
        if (value.matches("[0-9a-fA-F]{32}")) {
            value = value.substring(0, 8) + "-" + value.substring(8, 12) + "-" + value.substring(12, 16)
                    + "-" + value.substring(16, 20) + "-" + value.substring(20);
        }
        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    /** Decoded texture property: the PNG location plus the slim/classic model flag. */
    private record TextureReference(URL url, boolean slim) {
    }
}
