package com.salkile.sdonations.util;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.Transaction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Placeholder expansion shared by rewards, chat announcements and Discord embeds.
 *
 * <p>Both {@code {name}} and {@code %name%} forms are accepted so administrators can copy snippets
 * from other plugins without rewriting them.</p>
 */
public final class Placeholders {

    private Placeholders() {
    }

    public static Map<String, String> forTransaction(Transaction transaction, String serverName) {
        Map<String, String> map = new LinkedHashMap<>();
        Product first = transaction.products().isEmpty() ? null : transaction.products().getFirst();
        List<String> ids = transaction.products().stream().map(Product::id).toList();
        List<String> names = transaction.products().stream().map(Product::name).toList();
        int quantity = transaction.products().stream().mapToInt(Product::quantity).sum();

        map.put("player", nullSafe(transaction.playerName()));
        map.put("player_name", nullSafe(transaction.playerName()));
        map.put("uuid", nullSafe(transaction.playerUuid()));
        map.put("product", transaction.productNames());
        map.put("product_name", transaction.productNames());
        map.put("product_id", first == null ? "" : first.id());
        map.put("product_ids", String.join(",", ids));
        map.put("products", String.join(", ", names));
        map.put("quantity", Integer.toString(Math.max(1, quantity)));
        BigDecimal amount = transaction.amount() == null ? BigDecimal.ZERO : transaction.amount();
        map.put("amount", amount.setScale(2, RoundingMode.HALF_UP).toPlainString());
        map.put("amount_raw", amount.stripTrailingZeros().toPlainString());
        map.put("currency", nullSafe(transaction.currency()));
        map.put("provider", nullSafe(transaction.provider()));
        map.put("provider_name", providerDisplayName(transaction.provider()));
        map.put("transaction_id", nullSafe(transaction.transactionId()));
        map.put("status", transaction.status().name());
        map.put("kind", transaction.kind().name());
        map.put("server", nullSafe(serverName));
        map.put("date", Clock.date(transaction.createdAt()));
        map.put("time", Clock.time(transaction.createdAt()));
        map.put("timestamp", transaction.createdAt() == null ? "" : transaction.createdAt().toString());
        map.put("head", "{head}"); // replaced by the announcement pipeline
        return map;
    }

    public static String providerDisplayName(String provider) {
        if (provider == null) {
            return "";
        }
        return switch (provider.toLowerCase(Locale.ROOT)) {
            case "centralcart" -> "CentralCart";
            case "tebex" -> "Tebex";
            case "craftingstore" -> "CraftingStore";
            case "manual" -> "Manual";
            default -> provider;
        };
    }

    public static String apply(String template, Map<String, String> placeholders) {
        if (template == null || template.isEmpty() || placeholders.isEmpty()) {
            return template == null ? "" : template;
        }
        String result = template;
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            String value = entry.getValue() == null ? "" : entry.getValue();
            result = result.replace("{" + entry.getKey() + "}", value)
                    .replace("%" + entry.getKey() + "%", value);
        }
        return result;
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }
}
