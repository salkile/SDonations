package com.salkile.sdonations.reward;

import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.config.RewardRule;
import com.salkile.sdonations.config.Settings;
import com.salkile.sdonations.util.Text;

import java.math.BigDecimal;
import java.util.List;

/**
 * Selects the reward rules that apply to a transaction.
 *
 * <p>Matching is case-insensitive for product ids, product names and provider keys, and supports
 * {@code *} wildcards in product patterns. An empty product filter means "every product".</p>
 */
public final class RewardSelector {

    private RewardSelector() {
    }

    public static List<RewardRule> select(Transaction transaction, Settings settings) {
        List<RewardRule> matching = new java.util.ArrayList<>();
        BigDecimal amount = transaction.amount() == null ? BigDecimal.ZERO : transaction.amount();
        for (RewardRule rule : settings.rewardRules()) {
            if (!rule.enabled()) {
                continue;
            }
            if (rule.minAmount() != null && amount.compareTo(rule.minAmount()) < 0) {
                continue;
            }
            if (!rule.providers().isEmpty() && !Text.matchesAny(transaction.provider(), rule.providers())) {
                continue;
            }
            if (!matchesProduct(transaction, rule)) {
                continue;
            }
            matching.add(rule);
        }
        return List.copyOf(matching);
    }

    private static boolean matchesProduct(Transaction transaction, RewardRule rule) {
        boolean idFilterEmpty = rule.productIds().isEmpty();
        boolean nameFilterEmpty = rule.productNames().isEmpty();
        if (idFilterEmpty && nameFilterEmpty) {
            return true;
        }
        for (var product : transaction.products()) {
            if (!idFilterEmpty) {
                for (String pattern : rule.productIds()) {
                    if ("*".equals(pattern.trim()) || Text.matchesIgnoreCase(product.id(), pattern)) {
                        return true;
                    }
                }
            }
            if (!nameFilterEmpty) {
                if (Text.matchesAny(product.name(), rule.productNames())) {
                    return true;
                }
            }
        }
        return false;
    }
}
