package com.salkile.sdonations.util;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.model.TransactionStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CryptoAndPlaceholdersTest {

    @Test
    void tebexSignatureMatchesDocumentedFormula() {
        String body = "{\"id\":\"x\"}";
        String bodyHash = Crypto.sha256Hex(body.getBytes(StandardCharsets.UTF_8));
        assertEquals(Crypto.hmacSha256Hex("secret", bodyHash),
                Crypto.hmacSha256Hex("secret".getBytes(StandardCharsets.UTF_8), bodyHash.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void constantTimeCompareIsCaseInsensitiveAndSpaceTolerant() {
        assertTrue(Crypto.constantTimeEquals("ABCDEF", " abcdef "));
        assertFalse(Crypto.constantTimeEquals("abcdef", "abcde0"));
        assertFalse(Crypto.constantTimeEquals(null, "x"));
    }

    @Test
    void masksSecrets() {
        assertEquals("<unset>", Crypto.mask(""));
        assertEquals("********", Crypto.mask("short"));
        String masked = Crypto.mask("0d45982a10e3a072d0c1261c55dd9918");
        assertFalse(masked.contains("10e3a072"));
    }

    @Test
    void placeholdersCoverDocumentedSet() {
        Transaction transaction = new Transaction(1L, "tebex", "tbx-1", TransactionKind.PURCHASE,
                TransactionStatus.COMPLETED, "Notch", "uuid-1", new BigDecimal("12.5"), "BRL",
                List.of(new Product("vip", "VIP Gold", 2, null)), Instant.parse("2026-01-02T03:04:05Z"),
                Instant.now(), "evt", null);
        Map<String, String> placeholders = Placeholders.forTransaction(transaction, "My Server");
        assertEquals("Notch", placeholders.get("player"));
        assertEquals("VIP Gold", placeholders.get("product"));
        assertEquals("vip", placeholders.get("product_id"));
        assertEquals("12.50", placeholders.get("amount"));
        assertEquals("BRL", placeholders.get("currency"));
        assertEquals("tebex", placeholders.get("provider"));
        assertEquals("tbx-1", placeholders.get("transaction_id"));
        assertEquals("My Server", placeholders.get("server"));
        assertEquals("2", placeholders.get("quantity"));
        assertEquals("02/01/2026", placeholders.get("date"));

        assertEquals("give Notch vip", Placeholders.apply("give {player} {product_id}", placeholders));
        assertEquals("give Notch vip", Placeholders.apply("give %player% %product_id%", placeholders));
    }

    @Test
    void retryPolicyBacksOffAndCaps() {
        RetryPolicy policy = RetryPolicy.of(4, 10, 60);
        assertEquals(0, policy.delayBefore(1).toSeconds());
        assertEquals(10, policy.delayBefore(2).toSeconds());
        assertEquals(20, policy.delayBefore(3).toSeconds());
        assertEquals(40, policy.delayBefore(4).toSeconds());
        assertTrue(policy.canRetry(3));
        assertFalse(policy.canRetry(4));
    }

    @Test
    void caseInsensitiveWildcardMatching() {
        assertTrue(Text.matchesIgnoreCase("VIP Gold", "vip*"));
        assertTrue(Text.matchesIgnoreCase("vip_gold", "VIP_GOLD"));
        assertFalse(Text.matchesIgnoreCase("vip_gold", "vip_silver"));
        assertTrue(Text.matchesAny("Tebex", List.of("paypal", "tebex")));
    }

    @Test
    void parsesFormattedMoneyStrings() {
        assertEquals(new BigDecimal("24.90"), Json.parseMoney("R$ 24,90").orElseThrow());
        assertEquals(new BigDecimal("1234.56"), Json.parseMoney("R$ 1.234,56").orElseThrow());
        assertEquals(new BigDecimal("1234.56"), Json.parseMoney("$1,234.56").orElseThrow());
        assertEquals(new BigDecimal("10"), Json.parseMoney("BRL 10").orElseThrow());
        assertTrue(Json.parseMoney("free").isEmpty());
    }

    @Test
    void jsonReadsDefensiveValues() {
        var object = Json.parseObject("{\"a\":{\"b\":\"12.50\"},\"c\":[{\"d\":1}]}").orElseThrow();
        assertEquals(new BigDecimal("12.50"), Json.decimal(object, "a", "b").orElseThrow());
        assertTrue(Json.string(object, "missing", "path").isEmpty());
        assertEquals(1, Json.objectArray(object, "c").size());
        assertTrue(Json.parseObject("not json").isEmpty());
    }
}
