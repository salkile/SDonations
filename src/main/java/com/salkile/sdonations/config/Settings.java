package com.salkile.sdonations.config;

import java.util.List;
import java.util.Map;

/**
 * Immutable snapshot of the full configuration.
 *
 * <p>A reload builds a brand new {@code Settings} instance and swaps it atomically. Asynchronous
 * workers capture the instance they started with, so a reload can never leave a task reading a
 * half-updated policy.</p>
 */
public record Settings(
        String language,
        boolean debug,
        String serverName,
        StorageSettings storage,
        ProcessingSettings processing,
        WebhookSettings webhook,
        Map<String, ConnectorSettings> connectors,
        DiscordSettings discord,
        SkinSettings skin,
        AnnouncementSettings announcements,
        List<RewardRule> rewardRules,
        boolean allowOfflinePlayerRewards,
        boolean requireKnownPlayer,
        Map<String, String> productAliases,
        List<String> startupWarnings
) {

    public Settings {
        connectors = connectors == null ? Map.of() : Map.copyOf(connectors);
        rewardRules = rewardRules == null ? List.of() : List.copyOf(rewardRules);
        productAliases = productAliases == null ? Map.of() : Map.copyOf(productAliases);
        startupWarnings = startupWarnings == null ? List.of() : List.copyOf(startupWarnings);
    }

    public ConnectorSettings connector(String key) {
        return connectors.getOrDefault(key.toLowerCase(java.util.Locale.ROOT),
                new ConnectorSettings(key, false, null, null, Map.of()));
    }

    public boolean isProviderEnabled(String key) {
        ConnectorSettings settings = connectors.get(key.toLowerCase(java.util.Locale.ROOT));
        return settings != null && settings.enabled();
    }
}
