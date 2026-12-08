package com.salkile.sdonations.reward;

import java.util.concurrent.CompletableFuture;

/**
 * Executes console commands on the server thread.
 *
 * <p>Only configuration-supplied payloads ever reach this class: webhook content is used strictly as
 * placeholder values, never as the command itself.</p>
 */
public interface RewardCommandRunner {

    /**
     * Runs a command (without the leading slash) as the console.
     *
     * @return future completing when the command was dispatched
     */
    CompletableFuture<Void> runConsole(String command);

    /** Sends a MiniMessage message to an online player, if present. */
    CompletableFuture<Boolean> messagePlayer(String playerName, String miniMessage);
}
