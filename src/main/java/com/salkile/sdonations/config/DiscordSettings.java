package com.salkile.sdonations.config;

/**
 * Discord delivery configuration.
 *
 * <p>{@link #webhookUrl()} is never logged. {@link #isUsable()} requires both an enabled flag and a
 * syntactically plausible URL, so a bad value results in a warning instead of repeat failures.</p>
 */
public record DiscordSettings(
        boolean enabled,
        String webhookUrl,
        String username,
        String avatarUrl,
        String storeUrl,
        String storeLabel,
        String color,
        int timeoutMs,
        int maxAttempts,
        int queueCapacity,
        int workers,
        boolean includePlayerHead,
        String titleTemplate,
        String descriptionTemplate,
        String footerTemplate,
        boolean mentionEveryone
) {
    public boolean isUsable() {
        return enabled && webhookUrl != null && (webhookUrl.startsWith("https://discord.com/api/webhooks/")
                || webhookUrl.startsWith("https://discordapp.com/api/webhooks/")
                || webhookUrl.startsWith("https://ptb.discord.com/api/webhooks/")
                || webhookUrl.startsWith("https://canary.discord.com/api/webhooks/"));
    }
}
