package com.salkile.sdonations.config;

/**
 * Skin renderer configuration.
 *
 * @param enabled            enable the 8x8 face renderer
 * @param provider           {@code auto}, {@code mojang} or {@code textures}
 * @param cacheMinutes       positive cache lifetime
 * @param negativeCacheMinutes lifetime of "skin unavailable" results
 * @param timeoutMs          HTTP timeout per lookup
 * @param fallbackRows       rendered lines used when no skin is available
 * @param bedrockLookup      try the Geyser/Floodgate UUID route for Bedrock players
 */
public record SkinSettings(
        boolean enabled,
        String provider,
        int cacheMinutes,
        int negativeCacheMinutes,
        int timeoutMs,
        java.util.List<String> fallbackRows,
        boolean bedrockLookup,
        int maxConcurrentLookups
) {
}
