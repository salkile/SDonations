package com.salkile.sdonations.provider;

import com.salkile.sdonations.api.model.PurchaseEvent;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.provider.ConnectorResult;
import com.salkile.sdonations.api.provider.WebhookRequest;
import com.salkile.sdonations.config.ConnectorSettings;
import com.salkile.sdonations.config.WebhookSettings;
import com.salkile.sdonations.util.Crypto;
import com.salkile.sdonations.util.SdLog;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class TebexConnectorTest {

    private static final String SECRET = "tebex-secret";

    private TebexConnector connector() {
        ConnectorSettings settings = new ConnectorSettings("tebex", true, SECRET, null, Map.of());
        TebexConnector connector = new TebexConnector(new SdLog(Logger.getLogger("test")), settings);
        connector.applyWebhookSettings(new WebhookSettings(true, "0.0.0.0", 8089, 262144, 300, List.of(),
                List.of("18.209.80.3", "54.87.231.232"), true, List.of(), false));
        return connector;
    }

    /** Exactly the documented Tebex scheme: HMAC-SHA256(secret, SHA256(body)). */
    private static String signature(String body) {
        return Crypto.hmacSha256Hex(SECRET, Crypto.sha256Hex(body.getBytes(StandardCharsets.UTF_8)));
    }

    private static WebhookRequest request(String body, String signature, String remote) {
        return new WebhookRequest("POST", "/sdonations/webhook/tebex",
                Map.of("X-Signature", List.of(signature == null ? "" : signature)), body.getBytes(StandardCharsets.UTF_8), remote);
    }

    private static final String PAYMENT = """
            {"id":"wh-1","type":"payment.completed","date":"2026-01-01T10:00:00Z","subject":{
              "transaction_id":"tbx-123","status":{"id":1,"description":"Complete"},
              "created_at":"2026-01-01T09:59:00.000000Z",
              "price":{"amount":13.2,"currency":"GBP"},
              "price_paid":{"amount":11.0,"currency":"GBP"},
              "customer":{"first_name":"Test","username":{"id":"1234","username":"Notch"}},
              "products":[{"id":4,"name":"VIP Gold","quantity":2,"paid_price":{"amount":5.5,"currency":"GBP"}}]
            }}""";

    @Test
    void acceptsCorrectlySignedPayment() {
        ConnectorResult result = connector().handle(request(PAYMENT, signature(PAYMENT), "18.209.80.3"));
        assertTrue(result.hasEvents(), "signed payment must be accepted");
        PurchaseEvent event = result.events().getFirst();
        assertEquals("tebex", event.provider());
        assertEquals("tbx-123", event.transactionId());
        assertEquals(TransactionKind.PURCHASE, event.kind());
        assertEquals("Notch", event.playerName());
        assertEquals("GBP", event.currency());
        assertEquals(0, event.amount().compareTo(new java.math.BigDecimal("11.0")));
        assertEquals(1, event.products().size());
        assertEquals("4", event.products().getFirst().id());
        assertEquals(2, event.products().getFirst().quantity());
    }

    @Test
    void rejectsWrongSignature() {
        ConnectorResult result = connector().handle(request(PAYMENT, "deadbeef", "18.209.80.3"));
        assertFalse(result.hasEvents());
        assertEquals(401, result.response().status());
    }

    @Test
    void rejectsMissingSignature() {
        ConnectorResult result = connector().handle(request(PAYMENT, null, "18.209.80.3"));
        assertFalse(result.hasEvents());
        assertEquals(401, result.response().status());
    }

    @Test
    void rejectsUntrustedSenderAddress() {
        ConnectorResult result = connector().handle(request(PAYMENT, signature(PAYMENT), "203.0.113.9"));
        assertFalse(result.hasEvents());
    }

    @Test
    void answersValidationWebhookWithItsId() {
        String body = "{\"id\":\"2c116b11-1110-91e0-b266-b792c8da5f11\",\"type\":\"validation.webhook\","
                + "\"date\":\"2021-08-24T12:21:47+00:00\",\"subject\":{}}";
        ConnectorResult result = connector().handle(request(body, signature(body), "18.209.80.3"));
        assertEquals(200, result.response().status());
        assertTrue(new String(result.response().body(), StandardCharsets.UTF_8)
                .contains("2c116b11-1110-91e0-b266-b792c8da5f11"));
    }

    @Test
    void mapsRefundToReversalKind() {
        String body = PAYMENT.replace("payment.completed", "payment.refunded")
                .replace("\"status\":{\"id\":1", "\"status\":{\"id\":2");
        ConnectorResult result = connector().handle(request(body, signature(body), "18.209.80.3"));
        assertTrue(result.hasEvents());
        assertEquals(TransactionKind.REFUND, result.events().getFirst().kind());
    }

    @Test
    void recurringRenewalGetsItsOwnIdempotencyKey() {
        String body = """
                {"id":"wh-2","type":"recurring-payment.renewed","subject":{
                  "reference":"tbx-r-1","created_at":"2026-02-01T00:00:00Z",
                  "status":{"id":2,"description":"Active"},
                  "last_payment":{"transaction_id":"tbx-999","created_at":"2026-02-01T00:00:00Z",
                    "status":{"id":1,"description":"Complete"},
                    "price":{"amount":5,"currency":"EUR"},"price_paid":{"amount":5,"currency":"EUR"},
                    "customer":{"username":{"id":"999","username":"Notch"}},
                    "products":[{"id":7,"name":"Monthly VIP","quantity":1}]}}}""";
        ConnectorResult result = connector().handle(request(body, signature(body), "18.209.80.3"));
        assertTrue(result.hasEvents());
        PurchaseEvent event = result.events().getFirst();
        assertEquals(TransactionKind.SUBSCRIPTION_RENEWED, event.kind());
        assertNotEquals("tbx-999", event.transactionId(), "renewals must not collide with the original payment");
        assertTrue(event.transactionId().startsWith("tbx-r-1"));
        assertEquals("tbx-r-1", event.subscriptionReference());
    }

    @Test
    void cancellationRequestIsNotARefund() {
        String body = """
                {"id":"wh-3","type":"recurring-payment.cancellation.requested","subject":{
                  "reference":"tbx-r-2","last_payment":{"customer":{"username":{"username":"Notch"}},
                  "price":{"currency":"EUR"}}}}""";
        ConnectorResult result = connector().handle(request(body, signature(body), "18.209.80.3"));
        assertTrue(result.hasEvents());
        assertEquals(TransactionKind.SUBSCRIPTION_CANCELLATION_REQUESTED, result.events().getFirst().kind());
    }

    @Test
    void declinedPaymentDeliversNothing() {
        String body = PAYMENT.replace("payment.completed", "payment.declined")
                .replace("\"status\":{\"id\":1", "\"status\":{\"id\":18");
        ConnectorResult result = connector().handle(request(body, signature(body), "18.209.80.3"));
        assertFalse(result.hasEvents());
        assertEquals(200, result.response().status());
    }

    @Test
    void rejectsWebhookWhenSecretMissing() {
        ConnectorSettings settings = new ConnectorSettings("tebex", true, "", null, Map.of());
        TebexConnector connector = new TebexConnector(new SdLog(Logger.getLogger("test")), settings);
        assertFalse(connector.isReady());
        assertEquals(404, connector.handle(request(PAYMENT, signature(PAYMENT), "18.209.80.3")).response().status());
    }
}
