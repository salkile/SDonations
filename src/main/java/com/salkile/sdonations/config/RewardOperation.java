package com.salkile.sdonations.config;

/**
 * One executable step of a reward rule.
 *
 * @param id             stable identifier, used for delivery history and manual retry
 * @param type           {@code CONSOLE}, {@code MESSAGE} or a type registered by an extension
 * @param payload        command line (without leading slash) or message text
 * @param delaySeconds   deferral applied to the reward
 * @param offlinePolicy  {@code QUEUE} (deliver when the player joins) or {@code RUN} (console command
 *                       runs anyway, e.g. something that grants an offline-able rank)
 */
public record RewardOperation(String id, String type, String payload, int delaySeconds, String offlinePolicy) {

    public boolean isDelayed() {
        return delaySeconds > 0;
    }

    public boolean queuesForOfflinePlayer() {
        return !"RUN".equalsIgnoreCase(offlinePolicy);
    }
}
