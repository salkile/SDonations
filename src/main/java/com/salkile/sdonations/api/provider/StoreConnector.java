package com.salkile.sdonations.api.provider;

/**
 * Contract every store connector implements.
 *
 * <p>Connectors are registered through {@link com.salkile.sdonations.api.extension.ExtensionRegistry}
 * (or declared in the core for the three built-in providers). The core only depends on this
 * interface: it never inspects provider payloads itself.</p>
 *
 * <p>Implementations must be thread-safe: webhook handling happens on the HTTP dispatcher thread.</p>
 */
public interface StoreConnector {

    /** Stable provider key, lower case, e.g. {@code tebex}. Used in configuration and storage. */
    String key();

    /** Human readable name used in commands and embeds. */
    String displayName();

    /** Endpoint paths served for this connector, e.g. {@code /sdonations/webhook/tebex}. */
    java.util.List<String> webhookPaths();

    /** True when the connector has everything it needs to accept traffic. */
    boolean isReady();

    /** Human readable readiness problem, empty when ready. */
    java.util.Optional<String> configurationProblem();

    /**
     * Validates and parses a webhook request into normalized events.
     *
     * <p>Must never throw: authentication failures, malformed payloads and unsupported events are
     * reported through the returned {@link ConnectorResult}.</p>
     */
    ConnectorResult handle(WebhookRequest request);

    /** Called after a successful configuration reload. Connectors re-read their settings here. */
    default void reload() {
    }
}
