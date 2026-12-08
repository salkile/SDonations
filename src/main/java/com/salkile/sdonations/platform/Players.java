package com.salkile.sdonations.platform;

import com.salkile.sdonations.skin.ProfileSkinSource;
import com.salkile.sdonations.util.SdLog;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.profile.PlayerProfile;
import org.bukkit.profile.PlayerTextures;

import java.net.URL;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Player resolution isolated from the rest of the plugin so the core stays testable.
 *
 * <p>Resolution order: explicit UUID, then exact online name (case-insensitive), then the server's
 * offline cache. No blocking HTTP lookup is ever performed: if the player is unknown, the purchase is
 * still recorded and rewards are deferred.</p>
 */
public final class Players {

    private final SdLog log;

    public Players(SdLog log) {
        this.log = log;
    }

    public Optional<Player> online(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        Player exact = Bukkit.getPlayerExact(name);
        if (exact != null) {
            return Optional.of(exact);
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getName() != null && player.getName().equalsIgnoreCase(name)) {
                return Optional.of(player);
            }
        }
        return Optional.empty();
    }

    /**
     * Resolves a UUID for the given name/uuid pair without blocking.
     *
     * @return a completed future; empty when the player has never been seen on this server
     */
    public CompletableFuture<Optional<UUID>> resolve(String name, String uuid) {
        if (uuid != null && !uuid.isBlank()) {
            try {
                UUID parsed = UUID.fromString(uuid.trim());
                return CompletableFuture.completedFuture(Optional.of(parsed));
            } catch (IllegalArgumentException e) {
                log.debug("Ignoring malformed UUID '{}' reported by a store", uuid);
            }
        }
        if (name == null || name.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        Optional<Player> online = online(name);
        if (online.isPresent()) {
            return CompletableFuture.completedFuture(Optional.of(online.get().getUniqueId()));
        }
        try {
            OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
            if (cached != null) {
                return CompletableFuture.completedFuture(Optional.of(cached.getUniqueId()));
            }
        } catch (RuntimeException e) {
            log.debug("Offline lookup for {} failed: {}", name, e.getMessage());
        }
        return CompletableFuture.completedFuture(Optional.empty());
    }

    /** Skin texture URL for an online player, if the server already has the profile data. */
    public Optional<URL> skinUrl(UUID uuid) {
        return skinTexture(uuid).map(ProfileSkinSource.TextureReference::url);
    }

    /**
     * Skin texture plus the slim/classic model flag of an online player.
     *
     * <p>Reads Bukkit's profile cache, which is <b>not thread safe</b>: it must be called from the server
     * thread. The plugin's skin source therefore hops to the main thread instead of calling this from an
     * I/O worker (that was the reason faces silently fell back to the placeholder).</p>
     */
    public Optional<ProfileSkinSource.TextureReference> skinTexture(UUID uuid) {
        try {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                return Optional.empty();
            }
            PlayerProfile profile = player.getPlayerProfile();
            PlayerTextures textures = profile.getTextures();
            URL url = textures.getSkin();
            if (url == null) {
                return Optional.empty();
            }
            boolean slim = textures.getSkinModel() == PlayerTextures.SkinModel.SLIM;
            return Optional.of(new ProfileSkinSource.TextureReference(url, slim));
        } catch (RuntimeException e) {
            log.debug("Skin texture unavailable for {}: {}", uuid, e.getMessage());
            return Optional.empty();
        }
    }

    /** Runs a task on the server thread; safe to call from any thread. */
    public void sync(Runnable runnable) {
        Bukkit.getScheduler().runTask(org.bukkit.Bukkit.getPluginManager().getPlugin("SDonations"), runnable);
    }
}
