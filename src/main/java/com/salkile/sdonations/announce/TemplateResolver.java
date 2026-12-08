package com.salkile.sdonations.announce;

import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.config.AnnouncementSettings;
import com.salkile.sdonations.util.Text;

import java.util.Optional;

/**
 * Picks the template for a transaction: a {@code templates.<key>} override wins over the global one.
 *
 * <p>An override matches either a provider key or a product id/name. Matching is case-insensitive and
 * supports {@code *} wildcards, mirroring the filter syntax.</p>
 */
public final class TemplateResolver {

    private TemplateResolver() {
    }

    public static Resolved resolve(Transaction transaction, AnnouncementSettings settings) {
        String chat = settings.chatTemplate();
        String title = settings.titleTemplate();
        String subtitle = settings.subtitleTemplate();
        String actionBar = settings.actionBarTemplate();
        String sound = settings.sound();
        String matched = null;

        for (var entry : settings.templates().values()) {
            String match = entry.match();
            if (match == null || match.isBlank()) {
                continue;
            }
            boolean matches = Text.matchesIgnoreCase(transaction.provider(), match)
                    || transaction.products().stream().anyMatch(product ->
                    Text.matchesIgnoreCase(product.id(), match) || Text.matchesIgnoreCase(product.name(), match));
            if (!matches) {
                continue;
            }
            if (entry.chat() != null && !entry.chat().isBlank()) {
                chat = entry.chat();
            }
            if (entry.title() != null && !entry.title().isBlank()) {
                title = entry.title();
            }
            if (entry.actionBar() != null && !entry.actionBar().isBlank()) {
                actionBar = entry.actionBar();
            }
            if (entry.sound() != null && !entry.sound().isBlank()) {
                sound = entry.sound();
            }
            matched = match;
            break;
        }
        return new Resolved(chat, title, subtitle, actionBar, sound, Optional.ofNullable(matched));
    }

    /** The effective templates for one announcement. */
    public record Resolved(String chat, String title, String subtitle, String actionBar, String sound,
                           Optional<String> matched) {
    }
}
