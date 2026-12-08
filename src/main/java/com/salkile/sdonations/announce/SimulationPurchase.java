package com.salkile.sdonations.announce;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.model.TransactionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Builds a purely in-memory transaction used to preview a purchase announcement.
 *
 * <p>The returned object never reaches the transaction pipeline: it is not written to the database, it
 * is not queued, it does not carry a real provider id and no event is fired for it. It only provides the
 * values the presentation layer needs (player, product, amount, currency, provider), so the announcement
 * renders exactly like a real purchase.</p>
 *
 * <p>The local id is {@code 0}, which no stored row can have, and the transaction id is prefixed with
 * {@code simulation-} so it is recognisable in debug output and can never collide with a provider id.</p>
 */
public final class SimulationPurchase {

    /** Product id used when the administrator does not pass one. */
    public static final String DEFAULT_PRODUCT_ID = "vip_supremo";
    /** Display name of the default fictive product. */
    public static final String DEFAULT_PRODUCT_NAME = "VIP Supremo";
    /** Fictive amount shown by the default simulation. */
    public static final BigDecimal DEFAULT_AMOUNT = new BigDecimal("49.90");
    /** Fictive currency shown by the default simulation. */
    public static final String DEFAULT_CURRENCY = "BRL";
    /** Provider key used when the administrator does not pass one. */
    public static final String DEFAULT_PROVIDER = "manual";

    private static final Map<String, String> KNOWN_NAMES = Map.of(
            DEFAULT_PRODUCT_ID, DEFAULT_PRODUCT_NAME
    );

    private SimulationPurchase() {
    }

    /**
     * Creates the synthetic transaction.
     *
     * @param playerName  name of the player who ran the command
     * @param playerUuid  that player's UUID (used by the skin renderer, so the cache is reused)
     * @param productId   product id to preview, e.g. {@code vip_gold}
     * @param productName display name; when blank it is derived from the aliases or the id
     * @param amount      fictive amount
     * @param currency    fictive currency
     * @param provider    provider key used for provider-specific templates and filters
     * @param aliases     configured {@code rewards.yml} product aliases
     */
    public static Transaction create(String playerName, String playerUuid, String productId, String productName,
                                     BigDecimal amount, String currency, String provider,
                                     Map<String, String> aliases) {
        String id = productId == null || productId.isBlank() ? DEFAULT_PRODUCT_ID : productId.trim();
        String name = resolveName(id, productName, aliases);
        BigDecimal value = amount == null ? DEFAULT_AMOUNT : amount;
        String resolvedCurrency = currency == null || currency.isBlank()
                ? DEFAULT_CURRENCY : currency.trim().toUpperCase(Locale.ROOT);
        String resolvedProvider = provider == null || provider.isBlank()
                ? DEFAULT_PROVIDER : provider.trim().toLowerCase(Locale.ROOT);
        Instant now = Instant.now();
        return new Transaction(
                0L,
                resolvedProvider,
                "simulation-" + Long.toHexString(now.toEpochMilli())
                        + "-" + Long.toHexString(System.nanoTime() & 0xFFFFFFL),
                TransactionKind.PURCHASE,
                TransactionStatus.COMPLETED,
                playerName,
                playerUuid,
                value,
                resolvedCurrency,
                List.of(new Product(id, name, 1, value)),
                now,
                now,
                null,
                "simulation: visual preview only, never stored"
        );
    }

    /** Display name for a product id: explicit name, then alias, then a readable form of the id. */
    public static String resolveName(String productId, String explicitName, Map<String, String> aliases) {
        if (explicitName != null && !explicitName.isBlank()) {
            return explicitName.trim();
        }
        if (KNOWN_NAMES.containsKey(productId)) {
            return KNOWN_NAMES.get(productId);
        }
        if (aliases != null) {
            String alias = aliases.get(productId);
            if (alias != null && !alias.isBlank()) {
                return alias;
            }
        }
        return humanize(productId);
    }

    /** {@code vip_gold} becomes {@code Vip Gold}. */
    static String humanize(String productId) {
        if (productId == null || productId.isBlank()) {
            return DEFAULT_PRODUCT_NAME;
        }
        String[] parts = productId.replace('-', '_').split("_");
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (!builder.isEmpty()) {
                builder.append(' ');
            }
            builder.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return builder.isEmpty() ? productId : builder.toString();
    }
}
