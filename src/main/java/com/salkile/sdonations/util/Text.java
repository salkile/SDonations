package com.salkile.sdonations.util;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** Text normalization helpers (case-insensitive matching, safe truncation). */
public final class Text {

    private Text() {
    }

    public static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean matchesIgnoreCase(String candidate, String pattern) {
        if (candidate == null || pattern == null) {
            return false;
        }
        String normalizedPattern = pattern.trim();
        if (normalizedPattern.isEmpty()) {
            return false;
        }
        if (normalizedPattern.indexOf('*') >= 0) {
            String regex = normalizedPattern.toLowerCase(Locale.ROOT)
                    .replace(".", "\\.")
                    .replace("*", ".*");
            return candidate.toLowerCase(Locale.ROOT).matches(regex);
        }
        return candidate.trim().equalsIgnoreCase(normalizedPattern);
    }

    public static boolean matchesAny(String candidate, List<String> patterns) {
        if (patterns == null || patterns.isEmpty()) {
            return false;
        }
        for (String pattern : patterns) {
            if (matchesIgnoreCase(candidate, pattern)) {
                return true;
            }
        }
        return false;
    }

    public static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, Math.max(0, max - 1)) + "…";
    }

    /**
     * Strips a MiniMessage-ish template down to plain text for places that cannot render it
     * (Discord fallback, logs).
     */
    public static String stripTags(String template) {
        if (template == null) {
            return "";
        }
        return template.replaceAll("<[^<>]{1,64}>", "").replaceAll("\\s{2,}", " ").trim();
    }

    public static String joinNonBlank(List<String> values, String delimiter) {
        return values.stream().filter(v -> v != null && !v.isBlank()).collect(Collectors.joining(delimiter));
    }
}
