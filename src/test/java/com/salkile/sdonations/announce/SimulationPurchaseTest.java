package com.salkile.sdonations.announce;

import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.model.TransactionStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The synthetic transaction used by {@code /sd test simulate} must be recognisable as a simulation and
 * must carry exactly the values a real purchase would have, so that placeholders, templates and filters
 * behave identically.
 */
class SimulationPurchaseTest {

    private static final String UUID = "069a79f4-44e9-4726-a5be-fca90e38aaf5";

    @Test
    void buildsTheDocumentedDefaults() {
        Transaction transaction = SimulationPurchase.create("Notch", UUID, null, null, null, null, null, Map.of());
        assertEquals("Notch", transaction.playerName());
        assertEquals(UUID, transaction.playerUuid());
        assertEquals(SimulationPurchase.DEFAULT_PRODUCT_ID, transaction.primaryProductId());
        assertEquals("VIP Supremo", transaction.productNames());
        assertEquals(0, transaction.amount().compareTo(new BigDecimal("49.90")));
        assertEquals("BRL", transaction.currency());
        assertEquals(TransactionKind.PURCHASE, transaction.kind());
        assertEquals(TransactionStatus.COMPLETED, transaction.status());
        assertEquals(1, transaction.products().size());
    }

    @Test
    void isRecognisableAsASimulationAndCannotCollideWithRealData() {
        Transaction first = SimulationPurchase.create("Notch", UUID, null, null, null, null, null, Map.of());
        Transaction second = SimulationPurchase.create("Notch", UUID, null, null, null, null, null, Map.of());
        assertEquals(0L, first.id(), "a synthetic transaction must not look like a stored row");
        assertTrue(first.transactionId().startsWith("simulation-"));
        assertNotEquals(first.transactionId(), second.transactionId());
        assertNotEquals("tebex", first.provider());
        assertEquals("manual", first.provider());
        assertTrue(first.note().toLowerCase().contains("simulation"));
    }

    @Test
    void honoursAnExplicitProductAmountProviderAndCurrency() {
        Transaction transaction = SimulationPurchase.create("Notch", UUID, "vip_gold", "VIP Ouro",
                new BigDecimal("19.90"), "usd", "tebex", Map.of());
        assertEquals("vip_gold", transaction.primaryProductId());
        assertEquals("VIP Ouro", transaction.productNames());
        assertEquals(0, transaction.amount().compareTo(new BigDecimal("19.90")));
        assertEquals("USD", transaction.currency());
        assertEquals("tebex", transaction.provider(), "provider-specific templates and filters must be testable");
    }

    @Test
    void derivesReadableNamesFromIdsAndAliases() {
        assertEquals("Vip Gold", SimulationPurchase.resolveName("vip_gold", null, Map.of()));
        assertEquals("VIP Ouro", SimulationPurchase.resolveName("vip_gold", null, Map.of("vip_gold", "VIP Ouro")));
        assertEquals("Explicit", SimulationPurchase.resolveName("vip_gold", "Explicit", Map.of("vip_gold", "VIP Ouro")));
        assertEquals("VIP Supremo", SimulationPurchase.resolveName("vip_supremo", null, Map.of()));
    }

    @Test
    void producesTheSamePlaceholdersAsARealPurchase() {
        Transaction simulation = SimulationPurchase.create("Notch", UUID, null, null, null, null, null, Map.of());
        Map<String, String> placeholders = com.salkile.sdonations.util.Placeholders
                .forTransaction(simulation, "My Server");
        assertEquals("Notch", placeholders.get("player"));
        assertEquals("VIP Supremo", placeholders.get("product"));
        assertEquals("49.90", placeholders.get("amount"));
        assertEquals("BRL", placeholders.get("currency"));
        assertEquals("My Server", placeholders.get("server"));
        assertNotNull(placeholders.get("date"));
        assertNotNull(placeholders.get("time"));
        assertTrue(placeholders.containsKey("head"), "the skin placeholder must be available to templates");
    }

    @Test
    void passesTheAnnouncementFiltersLikeARealPurchase() {
        var filters = new com.salkile.sdonations.config.AnnouncementSettings.Filters(true,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        var settings = new com.salkile.sdonations.config.AnnouncementSettings(true, "chat", "", "", 10, 60, 10,
                "", "", 1f, 1f, "", "", true, filters, Map.of(), "left", 2, false, false);
        Transaction simulation = SimulationPurchase.create("Notch", UUID, null, null, null, null, null, Map.of());
        assertTrue(AnnouncementFilter.allows(simulation, settings));
    }
}
