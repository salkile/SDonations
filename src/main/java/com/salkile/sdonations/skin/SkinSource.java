package com.salkile.sdonations.skin;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Where skin textures come from. Implementations must be non-blocking and thread-safe. */
public interface SkinSource {

    /**
     * @param playerName in-game name, may be {@code null}
     * @param uuid       UUID string, may be {@code null}
     * @return future completing with the raw skin, never completing exceptionally
     */
    CompletableFuture<Optional<SkinData>> fetch(String playerName, String uuid);

    String name();
}
