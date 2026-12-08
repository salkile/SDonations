package com.salkile.sdonations.provider;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.ProviderId;
import com.salkile.sdonations.api.model.PurchaseEvent;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.provider.ConnectorResult;
import com.salkile.sdonations.api.provider.WebhookRequest;
import com.salkile.sdonations.config.ConnectorSettings;
import com.salkile.sdonations.config.WebhookSettings;
import com.salkile.sdonations.util.Crypto;
import com.salkile.sdonations.util.Json;
import com.salkile.sdonations.util.SdLog;
import com.google.gson.JsonObject;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * CentralCart webhook connector.
 *
 * <p>Follows the documented contract at
 * <a href="https://docs.centralcart.com/api-reference/webhooks">docs.centralcart.com</a>:</p>
 * <ul>
 *   <li>payload envelope: {@code {id, event, date, data}};</li>
 *   <li>{@code x-centralcart-signature = HMAC-SHA256(secret, timestamp + "." + rawBody)} (hex);</li>
 *   <li>{@code x-centralcart-timestamp} is replayed inside a configurable tolerance window;</li>
 *   <li>order events: {@code ORDER_APPROVED}, {@code ORDER_REFUNDED}, {@code ORDER_CHARGEDBACK},
 *       {@code ORDER_REJECTED}, {@code ORDER_ABANDONED}, {@code ORDER_CREATED}, {@code ORDER_UPDATED};</li>
 *   <li>order fields: {@code internal_id}, {@code client_identifier}, {@code price},
 *       {@code currency}, {@code packages[]}, {@code created_at}.</li>
 * </ul>
 *
 * <p>The signature must be computed over the body exactly as received, so the raw bytes are used
 * and never a re-serialized object.</p>
 */
public final class CentralCartConnector extends AbstractConnector {

    private volatile int signatureToleranceSeconds = 300;

    public CentralCartConnector(SdLog log, ConnectorSettings settings) {
        super(log, settings);
    }

    public void applyWebhookSettings(WebhookSettings webhookSettings) {
        if (webhookSettings != null) {
            this.signatureToleranceSeconds = webhookSettings.signatureToleranceSec();
        }
    }

    @Override
    public String key() {
        return ProviderId.CENTRALCART.key();
    }

    @Override
    public String displayName() {
        return "CentralCart";
    }

    @Override
    protected String defaultPath() {
        return "/sdonations/webhook/centralcart";
    }

    @Override
    public ConnectorResult handle(WebhookRequest request) {
        if (configurationProblem().isPresent()) {
            return ConnectorResult.rejected(com.salkile.sdonations.api.provider.WebhookResponse.notFound());
        }
        ConnectorSettings config = settings();
        String timestamp = request.header("x-centralcart-timestamp").orElse(null);
        String signature = request.header("x-centralcart-signature").orElse(null);
        if (timestamp == null || timestamp.isBlank()) {
            return unauthorized("missing x-centralcart-timestamp");
        }
        if (!withinTolerance(timestamp)) {
            return unauthorized("stale webhook timestamp");
        }
        String signedPayload = timestamp + "." + request.bodyAsString();
        String expected = Crypto.hmacSha256Hex(config.secret(), signedPayload);
        if (!Crypto.constantTimeEquals(expected, signature)) {
            return unauthorized("invalid x-centralcart-signature");
        }
        JsonObject payload = Json.parseObject(request.bodyAsString()).orElse(null);
        if (payload == null) {
            return badRequest("body is not a JSON object");
        }
        String eventName = Json.string(payload, "event").orElse("").toUpperCase(Locale.ROOT);
        String eventId = Json.string(payload, "id").orElse(null);
        JsonObject data = Json.object(payload, "data").orElse(new JsonObject());
        log.debug("CentralCart event={} id={}", eventName, eventId);

        return switch (eventName) {
            case "ORDER_APPROVED" -> order(data, eventId, TransactionKind.PURCHASE);
            case "ORDER_REFUNDED" -> order(data, eventId, TransactionKind.REFUND);
            case "ORDER_CHARGEDBACK" -> order(data, eventId, TransactionKind.CHARGEBACK);
            case "ORDER_REJECTED", "ORDER_ABANDONED" -> order(data, eventId, TransactionKind.ORDER_CANCELLED);
            case "ORDER_CREATED", "ORDER_UPDATED" -> {
                // ORDER_UPDATED also fires for APPROVED/REFUNDED transitions, which arrive as their
                // own events. Acting on the update as well would deliver rewards twice.
                yield ConnectorResult.ignored("informational order event: " + eventName);
            }
            default -> {
                log.debug("CentralCart: ignoring non-order event '{}'", eventName);
                yield ConnectorResult.ignored("unsupported event: " + eventName);
            }
        };
    }

    private ConnectorResult order(JsonObject order, String eventId, TransactionKind kind) {
        String transactionId = Json.string(order, "internal_id").orElse(null);
        if (transactionId == null) {
            return badRequest("order payload without internal_id");
        }
        String playerName = Json.string(order, "client_identifier").orElse(null);
        if (playerName == null) {
            return badRequest("order payload without client_identifier");
        }
        BigDecimal amount = Json.decimal(order, "price").orElse(BigDecimal.ZERO);
        String currency = Json.string(order, "currency").orElse("BRL");
        Instant occurredAt = Json.instant(order, "created_at")
                .or(() -> Json.instant(order, "paid_at"))
                .orElse(Instant.now());
        List<Product> products = new ArrayList<>();
        for (JsonObject pack : Json.objectArray(order, "packages")) {
            String packageId = Json.string(pack, "package_id").or(() -> Json.string(pack, "id")).orElse(null);
            if (packageId == null) {
                continue;
            }
            String name = Json.string(pack, "name").orElse("Package " + packageId);
            int quantity = Json.integer(pack, "quantity").orElse(1L).intValue();
            BigDecimal price = Json.decimal(pack, "price").orElse(null);
            products.add(new Product(packageId, name, Math.max(1, quantity), price));
        }
        if (products.isEmpty() && (kind == TransactionKind.PURCHASE)) {
            return badRequest("approved order without packages");
        }
        PurchaseEvent event = new PurchaseEvent(key(), transactionId, kind, playerName, null, amount, currency,
                products, occurredAt, eventId, null,
                "CentralCart " + kind.name().toLowerCase(Locale.ROOT) + " " + transactionId);
        return ConnectorResult.of(event);
    }

    private boolean withinTolerance(String rawTimestamp) {
        if (signatureToleranceSeconds <= 0) {
            return true;
        }
        try {
            long seconds = Long.parseLong(rawTimestamp.trim());
            long epoch = seconds > 100_000_000_000L ? seconds / 1000 : seconds;
            Duration age = Duration.between(Instant.ofEpochSecond(epoch), Instant.now()).abs();
            return age.getSeconds() <= signatureToleranceSeconds;
        } catch (NumberFormatException e) {
            // Some deployments send an ISO timestamp instead of a unix one.
            Optional<Instant> parsed = Json.parseInstant(rawTimestamp);
            if (parsed.isEmpty()) {
                return false;
            }
            return Duration.between(parsed.get(), Instant.now()).abs().getSeconds() <= signatureToleranceSeconds;
        }
    }
}
