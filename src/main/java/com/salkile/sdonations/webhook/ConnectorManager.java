package com.salkile.sdonations.webhook;

import com.salkile.sdonations.api.extension.ExtensionRegistry;
import com.salkile.sdonations.api.extension.RewardType;
import com.salkile.sdonations.api.provider.StoreConnector;
import com.salkile.sdonations.config.ConnectorSettings;
import com.salkile.sdonations.config.Settings;
import com.salkile.sdonations.config.WebhookSettings;
import com.salkile.sdonations.provider.CentralCartConnector;
import com.salkile.sdonations.provider.CraftingStoreConnector;
import com.salkile.sdonations.provider.TebexConnector;
import com.salkile.sdonations.util.SdLog;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Owns the connector registry and the configurable reward types.
 *
 * <p>Built-in connectors are always constructed (so their status is visible in {@code /sd providers}),
 * but they only accept traffic when enabled and configured. Extensions can add more through
 * {@link ExtensionRegistry}.</p>
 */
public final class ConnectorManager implements ExtensionRegistry {

    private final SdLog log;
    private final Map<String, StoreConnector> connectors = new ConcurrentHashMap<>();
    private final Map<String, RewardType> rewardTypes = new ConcurrentHashMap<>();

    private volatile Settings settings;

    public ConnectorManager(SdLog log, Settings settings) {
        this.log = log;
        this.settings = settings;
        registerDefaults();
    }

    private void registerDefaults() {
        ConnectorSettings tebex = settings.connector("tebex");
        ConnectorSettings centralCart = settings.connector("centralcart");
        ConnectorSettings craftingStore = settings.connector("craftingstore");
        connectors.put(tebex.key(), new TebexConnector(log, tebex));
        connectors.put(centralCart.key(), new CentralCartConnector(log, centralCart));
        connectors.put(craftingStore.key(), new CraftingStoreConnector(log, craftingStore));
    }

    /** Applies a reloaded configuration to every connector without rebuilding them. */
    public void applySettings(Settings settings) {
        this.settings = settings;
        WebhookSettings webhook = settings.webhook();
        connectors.forEach((key, connector) -> {
            if (connector instanceof TebexConnector tebexConnector) {
                tebexConnector.applySettings(settings.connector("tebex"));
                tebexConnector.applyWebhookSettings(webhook);
            } else if (connector instanceof CentralCartConnector centralCartConnector) {
                centralCartConnector.applySettings(settings.connector("centralcart"));
                centralCartConnector.applyWebhookSettings(webhook);
            } else if (connector instanceof CraftingStoreConnector craftingStoreConnector) {
                craftingStoreConnector.applySettings(settings.connector("craftingstore"));
                craftingStoreConnector.applyWebhookSettings(webhook);
            }
            connector.reload();
        });
    }

    public Settings settings() {
        return settings;
    }

    public Optional<StoreConnector> forPath(String path) {
        return connectors.values().stream().filter(connector -> {
            for (String candidate : connector.webhookPaths()) {
                if (candidate.equalsIgnoreCase(path)) {
                    return true;
                }
            }
            return false;
        }).findFirst();
    }

    public List<String> allPaths() {
        return connectors.values().stream().flatMap(c -> c.webhookPaths().stream()).toList();
    }

    public Optional<CentralCartConnector> centralCart() {
        return connector("centralcart").filter(CentralCartConnector.class::isInstance)
                .map(CentralCartConnector.class::cast);
    }

    public Optional<TebexConnector> tebex() {
        return connector("tebex").filter(TebexConnector.class::isInstance).map(TebexConnector.class::cast);
    }

    public Optional<CraftingStoreConnector> craftingStore() {
        return connector("craftingstore").filter(CraftingStoreConnector.class::isInstance)
                .map(CraftingStoreConnector.class::cast);
    }

    /* ------------------------------------------------------- extension API */

    @Override
    public boolean registerConnector(StoreConnector connector) {
        if (connector == null || connector.key() == null || connector.key().isBlank()) {
            return false;
        }
        String key = connector.key().toLowerCase(Locale.ROOT);
        if (connectors.containsKey(key)) {
            log.warn("A connector with key '{}' is already registered; extension registration refused.", key);
            return false;
        }
        connectors.put(key, connector);
        log.info("Registered external store connector '{}' at {}", key, connector.webhookPaths());
        return true;
    }

    @Override
    public boolean unregisterConnector(String key) {
        if (key == null) {
            return false;
        }
        String normalized = key.toLowerCase(Locale.ROOT);
        if (List.of("tebex", "centralcart", "craftingstore").contains(normalized)) {
            return false;
        }
        return connectors.remove(normalized) != null;
    }

    @Override
    public Optional<StoreConnector> connector(String key) {
        return key == null ? Optional.empty() : Optional.ofNullable(connectors.get(key.toLowerCase(Locale.ROOT)));
    }

    @Override
    public Collection<StoreConnector> connectors() {
        return List.copyOf(connectors.values());
    }

    @Override
    public boolean registerRewardType(RewardType type) {
        if (type == null || type.type() == null || type.type().isBlank()) {
            return false;
        }
        return rewardTypes.putIfAbsent(type.type().toUpperCase(Locale.ROOT), type) == null;
    }

    @Override
    public Optional<RewardType> rewardType(String type) {
        return type == null ? Optional.empty()
                : Optional.ofNullable(rewardTypes.get(type.toUpperCase(Locale.ROOT)));
    }

    @Override
    public Collection<RewardType> rewardTypes() {
        return List.copyOf(rewardTypes.values());
    }
}
