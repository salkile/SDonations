package com.salkile.sdonations.api.extension;

import com.salkile.sdonations.api.provider.StoreConnector;

import java.util.Collection;
import java.util.Optional;

/**
 * Entry point for third-party extensions.
 *
 * <pre>{@code
 * ServicesManager services = Bukkit.getServicesManager();
 * ExtensionRegistry registry = services.load(ExtensionRegistry.class);
 * registry.registerConnector(new MyStoreConnector());
 * }</pre>
 *
 * <p>The registry is also registered as a Bukkit service, so plugins never need to reflect into
 * SDonations internals.</p>
 */
public interface ExtensionRegistry {

    /**
     * Registers a connector. The connector becomes reachable at its declared webhook paths.
     *
     * @return {@code false} when a connector with the same key already exists
     */
    boolean registerConnector(StoreConnector connector);

    /** Unregisters a connector previously registered by an extension. */
    boolean unregisterConnector(String key);

    Optional<StoreConnector> connector(String key);

    Collection<StoreConnector> connectors();

    /** Registers a custom reward integration capable of handling {@code type} reward rules. */
    boolean registerRewardType(RewardType type);

    Optional<RewardType> rewardType(String type);

    Collection<RewardType> rewardTypes();
}
