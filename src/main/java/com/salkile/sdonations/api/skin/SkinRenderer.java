package com.salkile.sdonations.api.skin;

import net.kyori.adventure.text.Component;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Renders a Minecraft player face as colored chat components (no resource pack required).
 *
 * <p>Available as a Bukkit service. All lookups are asynchronous and cached; the returned future
 * never completes exceptionally — an unreachable skin yields the configured fallback.</p>
 */
public interface SkinRenderer {

    /**
     * Renders the face of the given player.
     *
     * @param playerName in-game name
     * @param playerUuid UUID as string, may be {@code null} (then resolved from the name)
     * @return a 8x8 face component, or the fallback when the skin cannot be retrieved
     */
    CompletableFuture<Component> renderFace(String playerName, String playerUuid);

    /** Last known face for a player, if it is cached right now. Never performs I/O. */
    Optional<Component> cachedFace(String playerName, String playerUuid);

    /** Drops cached skin data for a player (used when a player changes skin). */
    void invalidate(String playerUuid);
}
