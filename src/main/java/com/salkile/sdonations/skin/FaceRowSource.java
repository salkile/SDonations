package com.salkile.sdonations.skin;

import net.kyori.adventure.text.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Optional extension of {@link com.salkile.sdonations.api.skin.SkinRenderer} that exposes the face as
 * individual rows.
 *
 * <p>Chat needs the rows separately so the text can be laid out beside the face line by line. Splicing a
 * multi-line component into the middle of a sentence (the old approach) is what produced misaligned
 * announcements, so the announcement layer composes a two-column block instead.</p>
 *
 * <p>This is internal: it is not part of the published API jar, so third-party renderers can stay with
 * the three methods of the public interface.</p>
 */
public interface FaceRowSource {

    /**
     * Renders the face as one component per row, top to bottom.
     *
     * @return a future that never fails; an unavailable skin yields the configured placeholder rows
     */
    CompletableFuture<List<Component>> renderRows(String playerName, String playerUuid);
}
