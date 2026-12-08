package com.salkile.sdonations.api;

import com.salkile.sdonations.api.announce.AnnouncementService;
import com.salkile.sdonations.api.extension.ExtensionRegistry;
import com.salkile.sdonations.api.skin.SkinRenderer;

/**
 * Marker for the public API artefact. Look services up through the Bukkit services manager:
 *
 * <pre>{@code
 * SDonationsApi api = Bukkit.getServicesManager().load(SDonationsApi.class);
 * }</pre>
 */
public interface SDonationsApi {

    String version();

    ExtensionRegistry extensions();

    TransactionService transactions();

    AnnouncementService announcements();

    SkinRenderer skins();
}
