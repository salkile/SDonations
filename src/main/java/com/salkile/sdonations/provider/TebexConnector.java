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
import com.salkile.sdonations.util.Crypto;
import com.salkile.sdonations.util.Json;
import com.salkile.sdonations.util.SdLog;
import com.google.gson.JsonObject;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Tebex webhook connector.
 *
 * <p>Implements the documented behaviour from
 * <a href="https://docs.tebex.io/developers/webhooks/overview">Tebex webhook docs</a>:</p>
 * <ul>
 *   <li>signature: {@code X-Signature = HMAC-SHA256(secret, SHA256(rawBody))}, hex encoded;</li>
 *   <li>sender IP allow list ({@code 18.209.80.3}, {@code 54.87.231.232});</li>
 *   <li>{@code validation.webhook} must be answered with {@code {"id": "<webhook id>"}} and 200 OK;</li>
 *   <li>payment events carry {@code subject.transaction_id}; recurring events carry
 *       {@code subject.reference} plus nested payment subjects.</li>
 * </ul>
 *
 * <p>Idempotency: a one-off payment is keyed by its {@code transaction_id}. A renewal is a distinct
 * transaction by nature, so the renewal id (the recurring reference plus the renewal timestamp) is
 * used instead — a replayed renewal webhook therefore does not deliver rewards twice, while the
 * renewal itself still does.</p>
 */
public final class TebexConnector extends AbstractConnector {

    public TebexConnector(SdLog log, ConnectorSettings settings) {
        super(log, settings);
    }

    @Override
    public String key() {
        return ProviderId.TEBEX.key();
    }

    @Override
    public String displayName() {
        return "Tebex";
    }

    @Override
    protected String defaultPath() {
        return "/sdonations/webhook/tebex";
    }

    @Override
    public List<String> webhookPaths() {
        List<String> paths = new ArrayList<>(super.webhookPaths());
        return List.copyOf(paths);
    }

    /** Webhook settings are pushed by the connector manager on every reload. */
    public void applyWebhookSettings(WebhookSettings webhookSettings) {
        this.webhookSettings = webhookSettings;
    }

    private volatile WebhookSettings webhookSettings;

    @Override
    public ConnectorResult handle(WebhookRequest request) {
        return handle(request, webhookSettings);
    }

    /** The HTTP layer passes the effective webhook settings so IP filtering can be applied. */
    public ConnectorResult handle(WebhookRequest request, WebhookSettings webhookSettings) {
        Optional<String> problem = configurationProblem();
        if (problem.isPresent()) {
            return ConnectorResult.rejected(WebhookResponse.notFound());
        }
        ConnectorSettings config = settings();

        String signature = request.header("X-Signature").orElse(null);
        if (!verifySignature(config.secret(), request.body(), signature)) {
            return unauthorized("invalid X-Signature");
        }
        if (!senderAllowed(request.remoteAddress(), webhookSettings)) {
            log.warn("Tebex: webhook rejected from non-Tebex address {}", request.remoteAddress());
            return ConnectorResult.rejected(WebhookResponse.notFound());
        }
        JsonObject payload = Json.parseObject(request.bodyAsString()).orElse(null);
        if (payload == null) {
            return badRequest("body is not a JSON object");
        }
        String type = Json.string(payload, "type").orElse("");
        String webhookId = Json.string(payload, "id").orElse("");
        log.debug("Tebex webhook type={} id={}", type, webhookId);

        if ("validation.webhook".equalsIgnoreCase(type)) {
            String id = webhookId.isBlank() ? "" : webhookId;
            return new ConnectorResult(List.of(), WebhookResponse.ok("{\"id\":\"" + id + "\"}"));
        }

        JsonObject subject = Json.object(payload, "subject").orElse(new JsonObject());
        return switch (type.toLowerCase(java.util.Locale.ROOT)) {
            case "payment.completed" -> payment(subject, webhookId, TransactionKind.PURCHASE);
            case "payment.refunded" -> reversal(subject, webhookId, TransactionKind.REFUND);
            case "payment.dispute.lost" -> reversal(subject, webhookId, TransactionKind.CHARGEBACK);
            case "payment.dispute.opened", "payment.dispute.closed", "payment.dispute.won" ->
                    ConnectorResult.ignored("dispute event does not change deliveries: " + type);
            case "payment.declined" -> ConnectorResult.ignored("declined payment: no rewards to deliver");
            case "recurring-payment.started" -> recurringPayment(subject, webhookId, TransactionKind.SUBSCRIPTION_STARTED);
            case "recurring-payment.renewed" -> recurringPayment(subject, webhookId, TransactionKind.SUBSCRIPTION_RENEWED);
            case "recurring-payment.ended" -> recurringReversal(subject, webhookId, TransactionKind.SUBSCRIPTION_ENDED);
            case "recurring-payment.cancellation.requested" ->
                    recurringCancellation(subject, webhookId, TransactionKind.SUBSCRIPTION_CANCELLATION_REQUESTED);
            case "recurring-payment.cancellation.aborted" ->
                    recurringCancellation(subject, webhookId, TransactionKind.SUBSCRIPTION_CANCELLATION_ABORTED);
            default -> {
                log.debug("Tebex: ignoring unsupported webhook type '{}'", type);
                yield ConnectorResult.ignored("unsupported event type: " + type);
            }
        };
    }

    private boolean verifySignature(String secret, byte[] rawBody, String signature) {
        if (secret == null || secret.isBlank() || signature == null || signature.isBlank()) {
            return false;
        }
        String bodyHash = Crypto.sha256Hex(rawBody);
        String expected = Crypto.hmacSha256Hex(secret, bodyHash);
        return Crypto.constantTimeEquals(expected, signature);
    }

    private boolean senderAllowed(String remoteAddress, WebhookSettings webhookSettings) {
        if (webhookSettings == null || !webhookSettings.requireTebexIp()) {
            return true;
        }
        if (remoteAddress == null) {
            return false;
        }
        return webhookSettings.tebexSenderIps().contains(remoteAddress.trim());
    }

    private ConnectorResult payment(JsonObject subject, String webhookId, TransactionKind kind) {
        String transactionId = Json.string(subject, "transaction_id").orElse(null);
        if (transactionId == null) {
            return badRequest("payment subject without transaction_id");
        }
        int statusId = (int) Json.integer(subject, "status", "id").orElse(1L).longValue();
        // Documented status ids: 1 Complete, 2 Refund, 3 Chargeback, 18 Declined, 19 Pending, 21 Refund pending.
        if (statusId == 2 || statusId == 21) {
            return reversal(subject, webhookId, TransactionKind.REFUND);
        }
        if (statusId == 3) {
            return reversal(subject, webhookId, TransactionKind.CHARGEBACK);
        }
        if (statusId == 18) {
            return ConnectorResult.ignored("payment status Declined");
        }
        if (statusId == 19) {
            return ConnectorResult.ignored("payment status Pending Checkout");
        }

        String playerName = Json.string(subject, "customer", "username", "username")
                .or(() -> Json.string(subject, "customer", "first_name"))
                .orElse(null);
        if (playerName == null) {
            return badRequest("payment subject without a customer username");
        }
        String playerUuid = normalizeUuid(Json.string(subject, "customer", "username", "id").orElse(null));

        BigDecimal amount = Json.decimal(subject, "price_paid", "amount")
                .or(() -> Json.decimal(subject, "price", "amount"))
                .orElse(BigDecimal.ZERO);
        String currency = Json.string(subject, "price_paid", "currency")
                .or(() -> Json.string(subject, "price", "currency"))
                .orElse("GBP");
        Instant occurredAt = Json.instant(subject, "created_at")
                .or(() -> Json.instant(subject, "settled_at"))
                .orElse(Instant.now());

        List<Product> products = new ArrayList<>();
        for (JsonObject product : Json.objectArray(subject, "products")) {
            String id = Json.string(product, "id").orElse(null);
            if (id == null) {
                continue;
            }
            String name = Json.string(product, "name").orElse("Package " + id);
            int quantity = (int) Json.integer(product, "quantity").orElse(1L).longValue();
            BigDecimal price = Json.decimal(product, "paid_price", "amount")
                    .or(() -> Json.decimal(product, "base_price", "amount"))
                    .orElse(null);
            products.add(new Product(id, name, Math.max(1, quantity), price));
        }
        if (products.isEmpty()) {
            return badRequest("payment subject without products");
        }

        PurchaseEvent event = new PurchaseEvent(key(), transactionId, kind, playerName, playerUuid, amount,
                currency, products, occurredAt, webhookId,
                Json.string(subject, "recurring_payment_reference").orElse(null),
                "Tebex " + kind.name().toLowerCase(java.util.Locale.ROOT) + " " + transactionId);
        return ConnectorResult.of(event);
    }

    private ConnectorResult recurringPayment(JsonObject subject, String webhookId, TransactionKind kind) {
        String reference = Json.string(subject, "reference").orElse(null);
        if (reference == null) {
            return badRequest("recurring payment subject without reference");
        }
        JsonObject payment = Json.object(subject, "last_payment")
                .or(() -> Json.object(subject, "initial_payment"))
                .orElse(null);
        if (payment == null) {
            // Renewal without a payment body: nothing was charged, so nothing to deliver.
            return ConnectorResult.ignored("recurring payment without payment subject");
        }
        // Renewals are distinct charges: key them by reference + the charge timestamp so a repeated
        // webhook is deduplicated while the next renewal is still processed.
        String chargeId = Json.string(payment, "transaction_id").orElse(reference);
        String renewalStamp = Json.string(payment, "created_at").orElse("");
        String transactionId = kind == TransactionKind.SUBSCRIPTION_RENEWED
                ? reference + ":" + renewalStamp + ":" + chargeId
                : reference + ":" + chargeId;

        JsonObject enriched = payment.deepCopy();
        jsonPut(enriched, "recurring_payment_reference", reference);
        ConnectorResult base = payment(enriched, webhookId, kind);
        if (!base.hasEvents()) {
            return base;
        }
        PurchaseEvent original = base.events().getFirst();
        PurchaseEvent event = new PurchaseEvent(original.provider(), transactionId, kind, original.playerName(),
                original.playerUuid(), original.amount(), original.currency(), original.products(),
                original.occurredAt(), webhookId, reference,
                "Tebex recurring " + reference + " (" + kind.name().toLowerCase(java.util.Locale.ROOT) + ")");
        return ConnectorResult.of(List.of(event));
    }

    private ConnectorResult recurringReversal(JsonObject subject, String webhookId, TransactionKind kind) {
        String reference = Json.string(subject, "reference").orElse(null);
        if (reference == null) {
            return badRequest("recurring payment subject without reference");
        }
        JsonObject payment = Json.object(subject, "last_payment")
                .or(() -> Json.object(subject, "initial_payment"))
                .orElse(new JsonObject());
        String transactionId = reference + ":" + Json.string(payment, "transaction_id").orElse("ended");
        String playerName = Json.string(payment, "customer", "username", "username").orElse(null);
        String playerUuid = normalizeUuid(Json.string(payment, "customer", "username", "id").orElse(null));
        BigDecimal amount = Json.decimal(payment, "price", "amount").orElse(BigDecimal.ZERO);
        String currency = Json.string(payment, "price", "currency").orElse("");
        List<Product> products = new ArrayList<>();
        for (JsonObject product : Json.objectArray(payment, "products")) {
            String id = Json.string(product, "id").orElse(null);
            if (id != null) {
                products.add(new Product(id, Json.string(product, "name").orElse("Package " + id),
                        (int) Json.integer(product, "quantity").orElse(1L).longValue(), null));
            }
        }
        Instant occurredAt = Json.instant(subject, "cancelled_at")
                .or(() -> Json.instant(subject, "created_at")).orElse(Instant.now());
        PurchaseEvent event = new PurchaseEvent(key(), transactionId, kind, playerName, playerUuid, amount,
                currency, products, occurredAt, webhookId, reference,
                "Tebex recurring ended " + reference);
        return ConnectorResult.of(event);
    }

    private ConnectorResult recurringCancellation(JsonObject subject, String webhookId, TransactionKind kind) {
        String reference = Json.string(subject, "reference").orElse(null);
        if (reference == null) {
            return badRequest("recurring payment subject without reference");
        }
        JsonObject payment = Json.object(subject, "last_payment").orElse(new JsonObject());
        String playerName = Json.string(payment, "customer", "username", "username").orElse(null);
        String playerUuid = normalizeUuid(Json.string(payment, "customer", "username", "id").orElse(null));
        PurchaseEvent event = new PurchaseEvent(key(), reference + ":cancellation", kind, playerName, playerUuid,
                BigDecimal.ZERO, Json.string(payment, "price", "currency").orElse(""), List.of(),
                Instant.now(), webhookId, reference, "Tebex recurring cancellation " + reference);
        return ConnectorResult.of(event);
    }

    private ConnectorResult reversal(JsonObject subject, String webhookId, TransactionKind kind) {
        String transactionId = Json.string(subject, "transaction_id").orElse(null);
        if (transactionId == null) {
            return badRequest("reversal subject without transaction_id");
        }
        String playerName = Json.string(subject, "customer", "username", "username")
                .or(() -> Json.string(subject, "customer", "first_name")).orElse(null);
        String playerUuid = normalizeUuid(Json.string(subject, "customer", "username", "id").orElse(null));
        List<Product> products = new ArrayList<>();
        for (JsonObject product : Json.objectArray(subject, "products")) {
            String id = Json.string(product, "id").orElse(null);
            if (id != null) {
                products.add(new Product(id, Json.string(product, "name").orElse("Package " + id),
                        (int) Json.integer(product, "quantity").orElse(1L).longValue(), null));
            }
        }
        BigDecimal amount = Json.decimal(subject, "price_paid", "amount")
                .or(() -> Json.decimal(subject, "price", "amount")).orElse(BigDecimal.ZERO);
        PurchaseEvent event = new PurchaseEvent(key(), transactionId, kind, playerName, playerUuid, amount,
                Json.string(subject, "price_paid", "currency").orElse(""), products,
                Json.instant(subject, "created_at").orElse(Instant.now()), webhookId, null,
                "Tebex " + kind.name().toLowerCase(java.util.Locale.ROOT) + " " + transactionId);
        return ConnectorResult.of(event);
    }

    private static void jsonPut(JsonObject object, String key, String value) {
        if (value != null) {
            object.addProperty(key, value);
        }
    }

    /** Tebex reports the store-side customer id, not a Minecraft UUID; keep only real UUIDs. */
    private static String normalizeUuid(String candidate) {
        if (candidate == null) {
            return null;
        }
        String trimmed = candidate.trim();
        return trimmed.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
                ? trimmed : null;
    }
}
