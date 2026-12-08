package com.example.extension;

import com.salkile.sdonations.api.SDonationsApi;
import com.salkile.sdonations.api.extension.ExtensionRegistry;
import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.PurchaseEvent;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.provider.ConnectorResult;
import com.salkile.sdonations.api.provider.StoreConnector;
import com.salkile.sdonations.api.provider.WebhookRequest;
import com.salkile.sdonations.api.provider.WebhookResponse;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Example SDonations extension.
 *
 * <p>It registers a fourth store connector ("Example Store") through the public API only — no
 * SDonations internals are touched, and the connector automatically benefits from validation,
 * persistence, deduplication, reward rules, announcements and Discord delivery.</p>
 */
public final class ExampleExtension extends JavaPlugin implements Listener {

    /** Loaded from config.yml of this extension; never hardcode a real secret. */
    private String webhookSecret = "";

    @Override
    public void onEnable() {
        saveDefaultConfig();
        webhookSecret = getConfig().getString("webhook-secret", "");
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    @EventHandler
    public void onServerLoad(ServerLoadEvent event) {
        // SDonations must be enabled before its services exist.
        ExtensionRegistry registry = Bukkit.getServicesManager().load(ExtensionRegistry.class);
        SDonationsApi api = Bukkit.getServicesManager().load(SDonationsApi.class);
        if (registry == null || api == null) {
            getLogger().warning("SDonations is not installed; the example connector is not registered.");
            return;
        }
        registry.registerConnector(new ExampleStoreConnector());
        getLogger().info("Registered the example connector with SDonations " + api.version());
    }

    /** A minimal but complete connector. */
    private final class ExampleStoreConnector implements StoreConnector {

        @Override
        public String key() {
            return "examplestore";
        }

        @Override
        public String displayName() {
            return "Example Store";
        }

        @Override
        public List<String> webhookPaths() {
            return List.of("/examplestore/webhook");
        }

        @Override
        public boolean isReady() {
            return !webhookSecret.isBlank();
        }

        @Override
        public Optional<String> configurationProblem() {
            return isReady() ? Optional.empty() : Optional.of("webhook-secret missing in the extension config");
        }

        @Override
        public ConnectorResult handle(WebhookRequest request) {
            if (!isReady()) {
                return ConnectorResult.rejected(WebhookResponse.notFound());
            }
            String provided = request.header("X-Example-Signature").orElse("");
            String expected = hmac(request.body());
            if (provided.isBlank() || !constantTimeEquals(expected, provided)) {
                return ConnectorResult.rejected(WebhookResponse.unauthorized("invalid signature"));
            }

            // A tiny hand-rolled parser keeps the example dependency-free; a real connector should use
            // a JSON library. Layout: id=...&player=...&product=...&amount=...&currency=...
            Map<String, String> fields = parseQuery(request.bodyAsString());
            String id = fields.get("id");
            String player = fields.get("player");
            if (id == null || player == null) {
                return ConnectorResult.rejected(WebhookResponse.badRequest("id and player are required"));
            }
            BigDecimal amount = fields.containsKey("amount")
                    ? new BigDecimal(fields.get("amount")) : BigDecimal.ZERO;
            PurchaseEvent purchase = new PurchaseEvent(
                    key(),
                    id,
                    TransactionKind.PURCHASE,
                    player,
                    null,
                    amount,
                    fields.getOrDefault("currency", "USD").toUpperCase(Locale.ROOT),
                    List.of(Product.of(fields.getOrDefault("product", "unknown"),
                            fields.getOrDefault("product_name", "Example product"))),
                    Instant.now(),
                    null,
                    null,
                    "example store purchase");
            return ConnectorResult.of(purchase);
        }

        private String hmac(byte[] body) {
            try {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
                return HexFormat.of().formatHex(mac.doFinal(body));
            } catch (Exception e) {
                throw new IllegalStateException("HmacSHA256 unavailable", e);
            }
        }

        private boolean constantTimeEquals(String expected, String provided) {
            byte[] a = expected.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
            byte[] b = provided.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
            return java.security.MessageDigest.isEqual(a, b);
        }

        private Map<String, String> parseQuery(String body) {
            Map<String, String> result = new java.util.LinkedHashMap<>();
            for (String pair : body.split("&")) {
                int separator = pair.indexOf('=');
                if (separator > 0) {
                    result.put(pair.substring(0, separator), pair.substring(separator + 1));
                }
            }
            return result;
        }
    }

}
