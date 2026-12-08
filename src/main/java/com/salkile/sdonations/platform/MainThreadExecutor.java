package com.salkile.sdonations.platform;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * {@link Executor} that hops onto the Bukkit main thread.
 *
 * <p>Used for the few reads that are not thread safe — notably the player profile and its textures. Code
 * running on an I/O worker can submit a task here and wait briefly for the answer, instead of touching
 * Bukkit state off-thread (which is how a skin lookup ends up returning "no texture" at random).</p>
 */
public final class MainThreadExecutor implements Executor {

    private final Plugin plugin;

    public MainThreadExecutor(Plugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void execute(Runnable command) {
        if (Bukkit.isPrimaryThread()) {
            command.run();
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, command);
        } catch (RejectedExecutionException | IllegalStateException e) {
            // The server is stopping or the plugin is disabled: nothing sensible to do off-thread.
            throw new RejectedExecutionException("main thread unavailable", e);
        }
    }
}
