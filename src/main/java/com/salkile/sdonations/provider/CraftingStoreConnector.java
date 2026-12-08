package com.salkile.sdonations.provider;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.ProviderId;
import com.salkile.sdonations.api.model.PurchaseEvent;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.provider.ConnectorResult;
import com.salkile.sdonations.api.provider.WebhookRequest;
import com.salkile.sdonations.api.provider.WebhookResponse;
import com.salkile.sdonations.config.ConnectorSettings;
import com.salkile.sdonations.config.WebhookSettings;
import com.salkile.sdonations.util.Json;
import com.salkile.sdonations.util.SdLog;
import com.google.gson.JsonObject;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * CraftingStore connector.
 *
 * <p>CraftingStore does not send a fixed payload: the administrator defines the JSON template in the
 * store dashboard using {@code {placeholder}} tokens. The connector therefore reads a documented set
 * of field names, and accepts the common nesting variants:</p>
 *
 * <pre>{@code
 * {"transaction_id":"{transaction_id}","in_game_name":"{in_game_name}","uuid":"{uuid}",
 *  "price":"{price}","payment_name":"{payment_name}","timestamp":"{timestamp}","gateway":"{gateway}"}
 * }</pre>
 *
 * <p>Authentication uses the documented {@code X-Signature} header: HMAC-SHA256 of the raw body with
 * the store's webhook secret. CraftingStore only fires webhooks for completed real payments, so no
 * refund/chargeback events exist here; refunds must be handled through the admin command or the API.
 * The connector does accept an optional {@code type} field ({@code paid}/{@code refunded}) for
 * deployments that route those states through the same endpoint.</p>
 */
public final class CraftingStoreConnector extends AbstractConnector {

    public CraftingStoreConnector(SdLog log, ConnectorSettings settings) {
        super(log, settings);
    }

    @Override
    public String key() {
        return ProviderId.CRAFTINGSTORE.key();
    }

    @Override
    public String displayName() {
        return "CraftingStore";
    }

    @Override
    protected String defaultPath() {
        return "/sdonations/webhook/craftingstore";
    }

    private volatile WebhookSettings webhookSettings;

    public void applyWebhookSettings(WebhookSettings webhookSettings) {
        this.webhookSettings = webhookSettings;
    }

    @Override
    public ConnectorResult handle(WebhookRequest request) {
        return handle(request, webhookSettings);
    }

    public ConnectorResult handle(WebhookRequest request, WebhookSettings webhookSettings) {
        if (configurationProblem().isPresent()) {
            return ConnectorResult.rejected(WebhookResponse.notFound());
        }
        ConnectorSettings config = settings();
        String signature = request.header("X-Signature")
                .or(() -> request.header("x-signature"))
                .orElse(null);
        if (!verifyHmac(config.secret(), request.body(), signature)) {
            return unauthorized("invalid X-Signature");
        }
        if (webhookSettings != null && webhookSettings.requireCraftingStoreIp()
                && !webhookSettings.craftingStoreSenderIps().contains(request.remoteAddress())) {
            log.warn("CraftingStore: webhook rejected from unrecognised address {}", request.remoteAddress());
            return ConnectorResult.rejected(WebhookResponse.notFound());
        }
        JsonObject payload = Json.parseObject(request.bodyAsString()).orElse(null);
        if (payload == null) {
            return badRequest("body is not a JSON object");
        }
        JsonObject data = unwrap(payload);

        String transactionId = first(data, "transaction_id", "transactionId", "id", "payment", "transaction_id");
        if (transactionId == null) {
            return badRequest("payload without transaction_id — check the CraftingStore payload template");
        }
        String playerName = first(data, "in_game_name", "username", "player", "name", "player", "player_name");
        if (playerName == null) {
            return badRequest("payload without in_game_name — check the CraftingStore payload template");
        }
        String uuid = first(data, "uuid", "player", "uuid");
        BigDecimal amount = Json.money(data, "price")
                .or(() -> Json.money(data, "payment", "price"))
                .or(() -> Json.money(data, "amount"))
                .orElse(BigDecimal.ZERO);
        String currency = first(data, "currency");
        if (currency == null) {
            currency = Json.string(data, "payment", "currency").orElse("");
        }
        Instant occurredAt = Json.instant(data, "timestamp")
                .or(() -> Json.instant(data, "created_at"))
                .orElse(Instant.now());

        List<Product> products = new ArrayList<>();
        for (JsonObject pack : Json.objectArray(data, "packages")) {
            String id = Json.string(pack, "id").or(() -> Json.string(pack, "package_id")).orElse(null);
            if (id == null) {
                continue;
            }
            products.add(new Product(id, Json.string(pack, "name").orElse("Package " + id),
                    (int) Json.integer(pack, "quantity").orElse(1L).longValue(),
                    Json.decimal(pack, "price").orElse(null)));
        }
        if (products.isEmpty()) {
            String combined = first(data, "payment_name", "packages_names", "package_name", "packages");
            if (combined != null) {
                // The default template only carries the combined name; split it into pseudo products
                // so per-product rules can still match by name.
                for (String part : combined.split(",")) {
                    String name = part.trim();
                    if (!name.isEmpty()) {
                        products.add(new Product(name.toLowerCase(Locale.ROOT).replace(' ', '_'), name, 1, null));
                    }
                }
            }
        }
        if (products.isEmpty()) {
            products.add(new Product("craftingstore-order", "CraftingStore order " + transactionId, 1, amount));
        }

        String type = first(data, "type", "status");
        TransactionKind kind = TransactionKind.PURCHASE;
        if (type != null) {
            String normalized = type.toLowerCase(Locale.ROOT);
            if (normalized.contains("refund") || normalized.contains("charge")) {
                kind = TransactionKind.REFUND;
            } else if (normalized.contains("cancel")) {
                kind = TransactionKind.ORDER_CANCELLED;
            }
        }

        PurchaseEvent event = new PurchaseEvent(key(), transactionId, kind, playerName,
                normalizeUuid(uuid), amount, currency, products, occurredAt,
                first(data, "event_id"), null,
                "CraftingStore " + kind.name().toLowerCase(Locale.ROOT) + " " + transactionId);
        return ConnectorResult.of(event);
    }

    /** Accepts both flat payloads and the {@code {"data":{...}}} envelope. */
    private static JsonObject unwrap(JsonObject payload) {
        return Json.object(payload, "data").orElse(payload);
    }

    private static String first(JsonObject object, String... paths) {
        for (String path : paths) {
            String[] segments = path.split("\\.");
            java.util.Optional<String> value = Json.string(object, segments);
            if (value.isPresent()) {
                return value.get();
            }
        }
        return null;
    }

    private static String normalizeUuid(String candidate) {
        if (candidate == null) {
            return null;
        }
        String trimmed = candidate.trim();
        return trimmed.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
                ? trimmed : null;
    }
}
