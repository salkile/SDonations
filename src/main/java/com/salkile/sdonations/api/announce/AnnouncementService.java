package com.salkile.sdonations.api.announce;

import com.salkile.sdonations.api.model.Transaction;

/**
 * Programmatic access to Minecraft purchase announcements.
 *
 * <p>Extensions that add their own broadcast targets can reuse placeholder expansion and skin
 * rendering through this interface.</p>
 */
public interface AnnouncementService {

    /** Broadcasts the configured announcement for a completed transaction. */
    void announce(Transaction transaction);

    /** Broadcasts a custom MiniMessage template with the transaction placeholders applied. */
    void announceCustom(Transaction transaction, String miniMessageTemplate);
}
