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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class CentralCartConnectorTest {

    private static final String SECRET = "cc-secret";

    private static CentralCartConnector connector() {
        ConnectorSettings settings = new ConnectorSettings("centralcart", true, SECRET, null, Map.of());
        CentralCartConnector connector = new CentralCartConnector(new SdLog(Logger.getLogger("test")), settings);
        connector.applyWebhookSettings(new WebhookSettings(true, "0.0.0.0", 8089, 262144, 300, List.of(),
                List.of(), false, List.of(), false));
        return connector;
    }

    /** Documented scheme: HMAC-SHA256(secret, timestamp + "." + rawBody). */
    private static String sign(String timestamp, String body) {
        return Crypto.hmacSha256Hex(SECRET, timestamp + "." + body);
    }

    private static WebhookRequest request(String body, String timestamp, String signature) {
        return new WebhookRequest("POST", "/sdonations/webhook/centralcart",
                Map.of("x-centralcart-signature", List.of(signature == null ? "" : signature),
                        "x-centralcart-timestamp", List.of(timestamp)), body.getBytes(StandardCharsets.UTF_8), "127.0.0.1");
    }

    private static final String ORDER = """
            {"id":"evt-1","event":"ORDER_APPROVED","date":"2026-02-20T15:30:00.000Z",
             "data":{"internal_id":"1b2fe2a9697a0ac07ebd933309b4f9a8d1120c06","client_identifier":"Notch",
             "price":49.9,"currency":"BRL","created_at":"2026-02-20T15:29:00.000-03:00","status":"APPROVED",
             "packages":[{"id":1,"package_id":17,"name":"VIP Ouro","price":49.9,"quantity":1}]}}""";

    @Test
    void acceptsCorrectlySignedOrder() {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        ConnectorResult result = connector().handle(request(ORDER, ts, sign(ts, ORDER)));
        assertTrue(result.hasEvents());
        PurchaseEvent event = result.events().getFirst();
        assertEquals("centralcart", event.provider());
        assertEquals("1b2fe2a9697a0ac07ebd933309b4f9a8d1120c06", event.transactionId());
        assertEquals("Notch", event.playerName());
        assertEquals(TransactionKind.PURCHASE, event.kind());
        assertEquals("BRL", event.currency());
        assertEquals("17", event.products().getFirst().id());
    }

    @Test
    void rejectsTamperedBody() {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String tampered = ORDER.replace("49.9", "0.9");
        ConnectorResult result = connector().handle(request(tampered, ts, sign(ts, ORDER)));
        assertFalse(result.hasEvents());
        assertEquals(401, result.response().status());
    }

    @Test
    void rejectsReplayedTimestamp() {
        String stale = String.valueOf(Instant.now().minusSeconds(3600).getEpochSecond());
        ConnectorResult result = connector().handle(request(ORDER, stale, sign(stale, ORDER)));
        assertFalse(result.hasEvents());
        assertEquals(401, result.response().status());
    }

    @Test
    void rejectsMissingTimestamp() {
        WebhookRequest request = new WebhookRequest("POST", "/sdonations/webhook/centralcart",
                Map.of("x-centralcart-signature", List.of(sign("1", ORDER))), ORDER.getBytes(StandardCharsets.UTF_8), "127.0.0.1");
        assertEquals(401, connector().handle(request).response().status());
    }

    @Test
    void mapsRefundAndChargeback() {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        ConnectorResult refund = connector().handle(request(ORDER.replace("ORDER_APPROVED", "ORDER_REFUNDED"), ts,
                sign(ts, ORDER.replace("ORDER_APPROVED", "ORDER_REFUNDED"))));
        assertEquals(TransactionKind.REFUND, refund.events().getFirst().kind());

        String chargebackBody = ORDER.replace("ORDER_APPROVED", "ORDER_CHARGEDBACK");
        ConnectorResult chargeback = connector().handle(request(chargebackBody, ts, sign(ts, chargebackBody)));
        assertEquals(TransactionKind.CHARGEBACK, chargeback.events().getFirst().kind());
    }

    @Test
    void ignoresOrderUpdatedToAvoidDoubleDelivery() {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String updated = ORDER.replace("ORDER_APPROVED", "ORDER_UPDATED");
        ConnectorResult result = connector().handle(request(updated, ts, sign(ts, updated)));
        assertFalse(result.hasEvents());
        assertEquals(200, result.response().status());
    }

    @Test
    void rejectsOrderWithoutPackages() {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String body = ORDER.replace("\"packages\":[{\"id\":1,\"package_id\":17,\"name\":\"VIP Ouro\",\"price\":49.9,\"quantity\":1}]",
                "\"packages\":[]");
        ConnectorResult result = connector().handle(request(body, ts, sign(ts, body)));
        assertFalse(result.hasEvents());
        assertEquals(400, result.response().status());
    }
}
