package com.salkile.sdonations.config;

import java.util.List;
import java.util.Map;

/**
 * Per-connector configuration.
 *
 * @param key              provider key
 * @param enabled          connector accepts webhooks
 * @param secret           shared secret used for signature verification
 * @param path             overridden webhook path, or {@code null} for the default
 * @param extra            connector-specific extras (API tokens, product name maps, ...)
 */
public record ConnectorSettings(String key, boolean enabled, String secret, String path,
                                Map<String, Object> extra) {

    public ConnectorSettings {
        extra = extra == null ? Map.of() : Map.copyOf(extra);
    }

    public String subjectLines() {
        return String.join("\n", subjectLinesList());
    }

    public List<String> subjectLinesList() {
        Object value = extra.get("subject-lines");
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return List.of();
    }

    public boolean isConfigured() {
        return enabled && secret != null && !secret.isBlank();
    }
}
