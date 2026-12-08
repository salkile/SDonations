package com.salkile.sdonations.announce;

import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.config.AnnouncementSettings;
import com.salkile.sdonations.util.Text;

import java.util.List;

/**
 * Decides whether a purchase is announced in Minecraft.
 *
 * <p>The filter is applied here and nowhere else: Discord delivery has its own independent path, so
 * hiding an announcement in game never suppresses the Discord post.</p>
 */
public final class AnnouncementFilter {

    private AnnouncementFilter() {
    }

    public static boolean allows(Transaction transaction, AnnouncementSettings settings) {
        if (!settings.enabled()) {
            return false;
        }
        AnnouncementSettings.Filters filters = settings.filters();
        if (filters == null || !filters.onlyEnabled()) {
            return true;
        }
        List<String> productIds = transaction.products().stream().map(p -> p.id()).toList();
        List<String> productNames = transaction.products().stream().map(p -> p.name()).toList();

        if (!filters.includeProviders().isEmpty()
                && !Text.matchesAny(transaction.provider(), filters.includeProviders())) {
            return false;
        }
        if (Text.matchesAny(transaction.provider(), filters.excludeProviders())) {
            return false;
        }
        if (!filters.includeProductIds().isEmpty() && productIds.stream()
                .noneMatch(id -> Text.matchesAny(id, filters.includeProductIds()))) {
            return false;
        }
        if (productIds.stream().anyMatch(id -> Text.matchesAny(id, filters.excludeProductIds()))) {
            return false;
        }
        if (!filters.includeProductNames().isEmpty() && productNames.stream()
                .noneMatch(name -> Text.matchesAny(name, filters.includeProductNames()))) {
            return false;
        }
        if (productNames.stream().anyMatch(name -> Text.matchesAny(name, filters.excludeProductNames()))) {
            return false;
        }
        return true;
    }
}
