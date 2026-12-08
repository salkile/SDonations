package com.salkile.sdonations.config;

import java.math.BigDecimal;
import java.util.List;

/**
 * A reward rule selected by product id, product name, provider and minimum amount.
 *
 * <p>Rules are evaluated in priority order; every matching rule contributes its operations, so an
 * administrator can layer a "global" rule on top of a product-specific one.</p>
 */
public record RewardRule(
        String id,
        boolean enabled,
        List<String> productIds,
        List<String> productNames,
        List<String> providers,
        BigDecimal minAmount,
        List<RewardOperation> operations,
        RevocationSettings revocation
) {
    public RewardRule {
        productIds = productIds == null ? List.of() : List.copyOf(productIds);
        productNames = productNames == null ? List.of() : List.copyOf(productNames);
        providers = providers == null ? List.of() : List.copyOf(providers);
        operations = operations == null ? List.of() : List.copyOf(operations);
        revocation = revocation == null ? RevocationSettings.disabled() : revocation;
    }

    public boolean matchesAnyProduct() {
        return productIds.isEmpty() || productIds.contains("*");
    }
}
