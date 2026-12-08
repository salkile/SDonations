package com.salkile.sdonations.reward;

import com.salkile.sdonations.platform.Players;
import com.salkile.sdonations.util.SdLog;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dispatches reward commands on the server thread.
 *
 * <p>Commands are always executed synchronously on the main thread (Bukkit requires it) while the
 * caller keeps working asynchronously. A watchdog fails the future if the command does not return,
 * so a single hanging command cannot stall a transaction forever.</p>
 */
public final class BukkitCommandRunner implements RewardCommandRunner {

    private final Plugin plugin;
    private final Players players;
    private final SdLog log;
    private final int timeoutSeconds;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    public BukkitCommandRunner(Plugin plugin, Players players, SdLog log, int timeoutSeconds) {
        this.plugin = plugin;
        this.players = players;
        this.log = log;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Override
    public CompletableFuture<Void> runConsole(String command) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        if (command == null || command.isBlank()) {
            future.complete(null);
            return future;
        }
        AtomicBoolean finished = new AtomicBoolean();
        Runnable invocation = () -> {
            if (!finished.compareAndSet(false, true)) {
                return;
            }
            try {
                log.debug("Dispatching reward command: {}", command);
                boolean dispatched = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
                if (!dispatched) {
                    future.completeExceptionally(new IllegalStateException(
                            "unknown command: " + command.split(" ")[0]));
                } else {
                    future.complete(null);
                }
            } catch (RuntimeException e) {
                future.completeExceptionally(e);
            }
        };
        if (Bukkit.isPrimaryThread()) {
            invocation.run();
        } else {
            try {
                Bukkit.getScheduler().runTask(plugin, invocation);
            } catch (RuntimeException e) {
                future.completeExceptionally(e);
            }
        }
        if (timeoutSeconds > 0) {
            Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
                if (future.isDone()) {
                    return;
                }
                if (finished.compareAndSet(false, true)) {
                    future.completeExceptionally(new IllegalStateException(
                            "command did not run within " + timeoutSeconds + "s (server may be overloaded)"));
                }
            }, timeoutSeconds * 20L);
        }
        return future;
    }

    @Override
    public CompletableFuture<Boolean> messagePlayer(String playerName, String miniMessageText) {
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        Optional<Player> player = players.online(playerName);
        if (player.isEmpty()) {
            future.complete(false);
            return future;
        }
        var component = miniMessage.deserialize(miniMessageText == null ? "" : miniMessageText);
        Runnable send = () -> {
            Player online = player.get();
            if (!online.isOnline()) {
                future.complete(false);
                return;
            }
            online.sendMessage(component);
            future.complete(true);
        };
        if (Bukkit.isPrimaryThread()) {
            send.run();
        } else {
            try {
                Bukkit.getScheduler().runTask(plugin, send);
            } catch (RuntimeException e) {
                future.complete(false);
            }
        }
        return future;
    }
}
