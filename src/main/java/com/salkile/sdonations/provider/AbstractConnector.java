package com.salkile.sdonations.provider;

import com.salkile.sdonations.api.provider.ConnectorResult;
import com.salkile.sdonations.api.provider.StoreConnector;
import com.salkile.sdonations.api.provider.WebhookRequest;
import com.salkile.sdonations.api.provider.WebhookResponse;
import com.salkile.sdonations.config.ConnectorSettings;
import com.salkile.sdonations.util.Crypto;
import com.salkile.sdonations.util.Json;
import com.salkile.sdonations.util.SdLog;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Shared plumbing for the built-in connectors: configuration snapshot handling, path matching,
 * JSON extraction and safe logging.
 */
public abstract class AbstractConnector implements StoreConnector {

    protected final SdLog log;
    private final AtomicReference<ConnectorSettings> settings;

    protected AbstractConnector(SdLog log, ConnectorSettings settings) {
        this.log = log;
        this.settings = new AtomicReference<>(settings == null
                ? new ConnectorSettings(key(), false, null, null, java.util.Map.of())
                : settings);
    }

    public void applySettings(ConnectorSettings newSettings) {
        if (newSettings != null) {
            settings.set(newSettings);
        }
    }

    protected ConnectorSettings settings() {
        return settings.get();
    }

    /** Default path when the administrator did not override it. */
    protected abstract String defaultPath();

    @Override
    public List<String> webhookPaths() {
        String configured = settings().path();
        String path = configured == null || configured.isBlank() ? defaultPath() : configured;
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return List.of(path);
    }

    public boolean matchesPath(String path) {
        if (path == null) {
            return false;
        }
        String normalized = path.toLowerCase(Locale.ROOT);
        for (String candidate : webhookPaths()) {
            if (candidate.equalsIgnoreCase(normalized)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isReady() {
        return configurationProblem().isEmpty();
    }

    @Override
    public Optional<String> configurationProblem() {
        if (!settings().enabled()) {
            return Optional.of("disabled in connectors.yml");
        }
        if (!settings().isConfigured()) {
            return Optional.of("missing secret in connectors.yml");
        }
        return Optional.empty();
    }

    @Override
    public void reload() {
        log.debug("{} connector configuration reloaded (enabled={})", displayName(), settings().enabled());
    }

    /** Guards the common entry checks and returns the parsed body. */
    protected Optional<JsonObject> prepare(WebhookRequest request, String expectedMethod) {
        if (expectedMethod != null && !expectedMethod.equalsIgnoreCase(request.method())) {
            return Optional.empty();
        }
        Optional<JsonObject> body = Json.parseObject(request.bodyAsString());
        if (body.isEmpty()) {
            log.warn("{}: received a webhook with a non-JSON body ({} bytes) from {}",
                    displayName(), request.body().length, request.remoteAddress());
        }
        return body;
    }

    protected ConnectorResult unauthorized(String reason) {
        log.warn("{}: rejected webhook — {}", displayName(), reason);
        return ConnectorResult.rejected(WebhookResponse.unauthorized(reason));
    }

    protected ConnectorResult badRequest(String reason) {
        log.warn("{}: bad webhook payload — {}", displayName(), reason);
        return ConnectorResult.rejected(WebhookResponse.badRequest(reason));
    }

    /** Verifies an HMAC-SHA256 signature over the raw body in constant time. */
    protected boolean verifyHmac(String secret, byte[] rawBody, String providedSignature) {
        if (secret == null || secret.isBlank() || providedSignature == null || providedSignature.isBlank()) {
            return false;
        }
        String expected = Crypto.hmacSha256Hex(secret, new String(rawBody, java.nio.charset.StandardCharsets.UTF_8));
        return Crypto.constantTimeEquals(expected, providedSignature);
    }

    /** Reads an optional string with a fallback, tolerating absent nested objects. */
    protected static String text(JsonObject object, String fallback, String... path) {
        return Json.string(object, path).orElse(fallback);
    }

    protected static <T> T orDefault(Supplier<Optional<T>> supplier, T fallback) {
        return supplier.get().orElse(fallback);
    }
}
