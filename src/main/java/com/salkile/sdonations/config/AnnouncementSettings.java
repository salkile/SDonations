package com.salkile.sdonations.config;

import java.util.List;
import java.util.Map;

/**
 * Minecraft announcement configuration.
 *
 * @param enabled           master switch
 * @param chatTemplate      MiniMessage block; may contain the header and the footer lines around
 *                          {@code {head}}, so header, main line and celebration line are all configurable
 * @param titleTemplate     optional title (empty disables)
 * @param actionBar         optional action bar (empty disables)
 * @param sound             Bukkit sound key, empty disables
 * @param particle          Bukkit particle key, empty disables
 * @param filters           product/provider filter rules
 * @param templates         product- or provider-specific overrides
 * @param headPosition      {@code left} or {@code right}: where the face sits next to the text
 * @param headGap           spaces between the face and the text column
 * @param blankLineAbove    insert an empty chat line before the announcement (breathing room)
 * @param blankLineBelow    insert an empty chat line after the announcement
 * @param soundTemplateOverrides per-product sound keys, keyed by the same {@code match} as templates
 */
public record AnnouncementSettings(
        boolean enabled,
        String chatTemplate,
        String titleTemplate,
        String subtitleTemplate,
        int titleFadeIn,
        int titleStay,
        int titleFadeOut,
        String actionBarTemplate,
        String sound,
        float soundVolume,
        float soundPitch,
        String particle,
        String permissionVisibility,
        boolean consoleLog,
        Filters filters,
        Map<String, TemplateOverride> templates,
        String headPosition,
        int headGap,
        boolean blankLineAbove,
        boolean blankLineBelow
) {
    public AnnouncementSettings {
        templates = templates == null ? Map.of() : Map.copyOf(templates);
        headPosition = headPosition == null ? "left" : headPosition;
    }

    /** {@code true} when the face must be drawn to the right of the text. */
    public boolean faceOnRight() {
        return "right".equalsIgnoreCase(headPosition);
    }

    /** Filter rules; an empty include list means "everything allowed". */
    public record Filters(
            boolean onlyEnabled,
            List<String> includeProductIds,
            List<String> excludeProductIds,
            List<String> includeProductNames,
            List<String> excludeProductNames,
            List<String> includeProviders,
            List<String> excludeProviders
    ) {
    }

    /** A template override selected by product id, product name or provider. */
    public record TemplateOverride(String match, String chat, String title, String actionBar, String sound) {
        public TemplateOverride(String match, String chat, String title, String actionBar) {
            this(match, chat, title, actionBar, "");
        }
    }
}
