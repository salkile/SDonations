package com.salkile.sdonations.config;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.model.TransactionStatus;
import com.salkile.sdonations.reward.RewardSelector;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RewardSelectorTest {

    private static RewardRule rule(String id, List<String> ids, List<String> providers, String minAmount) {
        return new RewardRule(id, true, ids, List.of(), providers, new BigDecimal(minAmount), List.of(
                new RewardOperation(id + "-1", "CONSOLE", "say hi", 0, "QUEUE")),
                RevocationSettings.disabled());
    }

    private static Settings settings(List<RewardRule> rules) {
        return new Settings("en", false, "Server", new StorageSettings("sqlite", "db", 5000, 0),
                new ProcessingSettings(100, 2, 100, 1, 3, 10, 60, 300, true, 30),
                new WebhookSettings(true, "0.0.0.0", 8089, 1000, 300, List.of(), List.of("1.1.1.1"), true,
                        List.of(), false),
                Map.of(), new DiscordSettings(false, "", "", "", "", "", "#fff", 1000, 3, 10, 1, true, "", "", "", false),
                new SkinSettings(true, "auto", 60, 5, 1000, List.of("x"), true, 2),
                new AnnouncementSettings(true, "c", "", "", 10, 60, 10, "", "", 1f, 1f, "", "", true,
                        new AnnouncementSettings.Filters(true, List.of(), List.of(), List.of(), List.of(),
                                List.of(), List.of()), Map.of(), "left", 2, false, false),
                rules, true, false, Map.of(), List.of());
    }

    private static Transaction transaction(String provider, String productId, String amount) {
        return new Transaction(1L, provider, "tx", TransactionKind.PURCHASE, TransactionStatus.COMPLETED,
                "Notch", null, new BigDecimal(amount), "BRL", List.of(new Product(productId, "VIP Gold", 1, null)),
                Instant.now(), Instant.now(), null, null);
    }

    @Test
    void matchesByProductIdCaseInsensitively() {
        Settings settings = settings(List.of(rule("vip", List.of("VIP_GOLD"), List.of(), "0")));
        assertEquals(1, RewardSelector.select(transaction("tebex", "vip_gold", "10"), settings).size());
        assertEquals(0, RewardSelector.select(transaction("tebex", "other", "10"), settings).size());
    }

    @Test
    void emptyFiltersMatchEverything() {
        Settings settings = settings(List.of(rule("all", List.of(), List.of(), "0")));
        assertEquals(1, RewardSelector.select(transaction("craftingstore", "anything", "0"), settings).size());
    }

    @Test
    void providerAndAmountFiltersApply() {
        Settings settings = settings(List.of(rule("tebex-big", List.of(), List.of("tebex"), "50")));
        assertEquals(0, RewardSelector.select(transaction("tebex", "vip", "10"), settings).size());
        assertEquals(1, RewardSelector.select(transaction("tebex", "vip", "80"), settings).size());
        assertEquals(0, RewardSelector.select(transaction("centralcart", "vip", "80"), settings).size());
    }

    @Test
    void everyMatchingRuleContributes() {
        Settings settings = settings(List.of(rule("all", List.of(), List.of(), "0"),
                rule("vip", List.of("*"), List.of(), "0")));
        assertEquals(2, RewardSelector.select(transaction("tebex", "vip_gold", "1"), settings).size());
    }

    @Test
    void revocationRespectsEventSemantics() {
        RevocationSettings revocation = new RevocationSettings(true, true, true, true, false, List.of(
                new RewardOperation("remove", "CONSOLE", "lp user {player} parent remove vip", 0, "RUN")),
                true, true);
        assertTrue(revocation.appliesTo(TransactionKind.REFUND));
        assertTrue(revocation.appliesTo(TransactionKind.CHARGEBACK));
        assertTrue(revocation.appliesTo(TransactionKind.SUBSCRIPTION_ENDED));
        assertFalse(revocation.appliesTo(TransactionKind.SUBSCRIPTION_CANCELLATION_REQUESTED),
                "a cancellation request must not revoke a paid period");
        assertFalse(revocation.appliesTo(TransactionKind.PURCHASE));
    }
}
