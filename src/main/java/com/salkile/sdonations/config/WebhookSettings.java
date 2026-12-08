package com.salkile.sdonations.config;

import java.util.List;

/**
 * HTTP listener configuration.
 *
 * @param bindAddress          interface to bind, {@code 0.0.0.0} for all
 * @param port                 listen port
 * @param maxBodyBytes         hard request-size limit
 * @param signatureToleranceSec replay window for timestamped signatures (CentralCart)
 * @param trustedProxies       CIDRs whose {@code X-Forwarded-For} is honoured
 * @param requireTebexIp       enforce the documented Tebex sender IPs
 * @param requireCraftingStoreIp enforce the documented CraftingStore sender IPs when known
 */
public record WebhookSettings(
        boolean enabled,
        String bindAddress,
        int port,
        int maxBodyBytes,
        int signatureToleranceSec,
        List<String> trustedProxies,
        List<String> tebexSenderIps,
        boolean requireTebexIp,
        List<String> craftingStoreSenderIps,
        boolean requireCraftingStoreIp
) {
}
