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

class CraftingStoreConnectorTest {

    private static final String SECRET = "cs-secret";

    private static CraftingStoreConnector connector() {
        ConnectorSettings settings = new ConnectorSettings("craftingstore", true, SECRET, null, Map.of());
        return new CraftingStoreConnector(new SdLog(Logger.getLogger("test")), settings);
    }

    private static WebhookRequest request(String body, String signature) {
        return new WebhookRequest("POST", "/sdonations/webhook/craftingstore",
                Map.of("X-Signature", List.of(signature == null ? "" : signature)),
                body.getBytes(StandardCharsets.UTF_8), "127.0.0.1");
    }

    private static String sign(String body) {
        return Crypto.hmacSha256Hex(SECRET.getBytes(StandardCharsets.UTF_8), body.getBytes(StandardCharsets.UTF_8));
    }

    private static final String PAYLOAD = """
            {"transaction_id":"CS-7788","in_game_name":"Notch","uuid":"069a79f4-44e9-4726-a5be-fca90e38aaf5",
             "price":"R$ 24,90","payment_name":"VIP Ouro, Kit Ouro","currency":"BRL","timestamp":"1767225600",
             "gateway":"paypal"}""";

    @Test
    void acceptsSignedPayloadAndSplitsCombinedProductNames() {
        ConnectorResult result = connector().handle(request(PAYLOAD, sign(PAYLOAD)), null);
        assertTrue(result.hasEvents());
        PurchaseEvent event = result.events().getFirst();
        assertEquals("craftingstore", event.provider());
        assertEquals("CS-7788", event.transactionId());
        assertEquals("Notch", event.playerName());
        assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5", event.playerUuid());
        assertEquals(TransactionKind.PURCHASE, event.kind());
        assertEquals(2, event.products().size());
        assertEquals("VIP Ouro", event.products().getFirst().name());
        assertEquals(0, event.amount().compareTo(new java.math.BigDecimal("24.90")));
        assertNotNull(event.occurredAt());
    }

    @Test
    void rejectsInvalidSignature() {
        ConnectorResult result = connector().handle(request(PAYLOAD, "nope"), null);
        assertFalse(result.hasEvents());
        assertEquals(401, result.response().status());
    }

    @Test
    void rejectsMissingTransactionId() {
        String body = "{\"in_game_name\":\"Notch\",\"price\":\"10\"}";
        ConnectorResult result = connector().handle(request(body, sign(body)), null);
        assertFalse(result.hasEvents());
        assertEquals(400, result.response().status());
    }

    @Test
    void supportsRefundTypeWhenDeploymentSendsIt() {
        String body = "{\"transaction_id\":\"CS-1\",\"in_game_name\":\"Notch\",\"price\":\"10\",\"currency\":\"BRL\",\"type\":\"refunded\"}";
        ConnectorResult result = connector().handle(request(body, sign(body)), null);
        assertTrue(result.hasEvents());
        assertEquals(TransactionKind.REFUND, result.events().getFirst().kind());
    }

    @Test
    void enforcesSenderAllowListWhenEnabled() {
        WebhookSettings strict = new WebhookSettings(true, "0.0.0.0", 8089, 262144, 300, List.of(),
                List.of(), false, List.of("198.51.100.7"), true);
        ConnectorResult result = connector().handle(request(PAYLOAD, sign(PAYLOAD)), strict);
        assertFalse(result.hasEvents());
    }
}
