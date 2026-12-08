package com.salkile.sdonations.announce;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.model.TransactionStatus;
import com.salkile.sdonations.config.AnnouncementSettings;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AnnouncementFilterTest {

    private static Transaction transaction(String provider, String productId, String productName) {
        return new Transaction(1L, provider, "tx", TransactionKind.PURCHASE, TransactionStatus.COMPLETED,
                "Notch", null, BigDecimal.TEN, "BRL", List.of(new Product(productId, productName, 1, null)),
                Instant.now(), Instant.now(), null, null);
    }

    private static AnnouncementSettings settings(AnnouncementSettings.Filters filters) {
        return new AnnouncementSettings(true, "chat", "", "", 10, 60, 10, "", "", 1f, 1f, "", "", true,
                filters, Map.of(), "left", 2, false, false);
    }

    @Test
    void enabledFiltersWithEmptyListsAllowEverything() {
        var filters = new AnnouncementSettings.Filters(true, List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of());
        assertTrue(AnnouncementFilter.allows(transaction("tebex", "vip", "VIP"), settings(filters)));
    }

    @Test
    void caseInsensitiveProductIdExclusion() {
        var filters = new AnnouncementSettings.Filters(true, List.of(), List.of("VIP_TEST"), List.of(),
                List.of(), List.of(), List.of());
        assertFalse(AnnouncementFilter.allows(transaction("tebex", "vip_test", "VIP test"), settings(filters)));
    }

    @Test
    void providerIncludeListIsHonoured() {
        var filters = new AnnouncementSettings.Filters(true, List.of(), List.of(), List.of(), List.of(),
                List.of("tebex"), List.of());
        assertTrue(AnnouncementFilter.allows(transaction("tebex", "vip", "VIP"), settings(filters)));
        assertFalse(AnnouncementFilter.allows(transaction("craftingstore", "vip", "VIP"), settings(filters)));
    }

    @Test
    void productNameWildcardInclude() {
        var filters = new AnnouncementSettings.Filters(true, List.of(), List.of(), List.of("vip*"),
                List.of(), List.of(), List.of());
        assertTrue(AnnouncementFilter.allows(transaction("tebex", "x", "VIP Gold"), settings(filters)));
        assertFalse(AnnouncementFilter.allows(transaction("tebex", "x", "Coins"), settings(filters)));
    }

    @Test
    void disabledAnnouncementsAreSuppressed() {
        var filters = new AnnouncementSettings.Filters(true, List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of());
        AnnouncementSettings base = settings(filters);
        AnnouncementSettings disabled = new AnnouncementSettings(false, base.chatTemplate(), "", "", 10, 60, 10,
                "", "", 1f, 1f, "", "", true, filters, Map.of(), "left", 2, false, false);
        assertFalse(AnnouncementFilter.allows(transaction("tebex", "vip", "VIP"), disabled));
    }
}
