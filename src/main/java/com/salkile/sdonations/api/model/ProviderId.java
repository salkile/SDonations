package com.salkile.sdonations.api.model;

import java.util.Locale;
import java.util.Optional;

/**
 * Identifiers of the built-in store providers.
 *
 * <p>Third-party connectors registered through the extension API are free to use any other
 * lower-case identifier; {@link #key()} is only a canonical form of the built-in ones.</p>
 */
public enum ProviderId {
    CENTRALCART,
    TEBEX,
    CRAFTINGSTORE,
    /** Pseudo-provider used by {@code /sd simulate} and the API test helpers. */
    MANUAL;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<ProviderId> fromKey(String key) {
        if (key == null) {
            return Optional.empty();
        }
        String normalized = key.trim().toUpperCase(Locale.ROOT);
        for (ProviderId id : values()) {
            if (id.name().equals(normalized)) {
                return Optional.of(id);
            }
        }
        return Optional.empty();
    }
}
