package com.salkile.sdonations.util;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Defensive readers for Bukkit configuration sections. */
public final class Yamls {

    private Yamls() {
    }

    public static String string(ConfigurationSection section, String path, String fallback) {
        if (section == null) {
            return fallback;
        }
        String value = section.getString(path);
        return value == null ? fallback : value;
    }

    public static boolean bool(ConfigurationSection section, String path, boolean fallback) {
        return section == null ? fallback : section.getBoolean(path, fallback);
    }

    public static int integer(ConfigurationSection section, String path, int fallback) {
        return section == null ? fallback : section.getInt(path, fallback);
    }

    public static long longValue(ConfigurationSection section, String path, long fallback) {
        return section == null ? fallback : section.getLong(path, fallback);
    }

    public static double decimal(ConfigurationSection section, String path, double fallback) {
        return section == null ? fallback : section.getDouble(path, fallback);
    }

    public static List<String> stringList(ConfigurationSection section, String path) {
        if (section == null || !section.isList(path)) {
            return List.of();
        }
        List<String> raw = section.getStringList(path);
        List<String> cleaned = new ArrayList<>(raw.size());
        for (String value : raw) {
            if (value != null && !value.isBlank()) {
                cleaned.add(value.trim());
            }
        }
        return List.copyOf(cleaned);
    }

    /** Reads a string list that may also be a single string or a list of sections with {@code id:}. */
    public static List<String> keys(ConfigurationSection parent) {
        if (parent == null) {
            return List.of();
        }
        return List.copyOf(parent.getKeys(false));
    }

    public static List<String> lowerKeys(ConfigurationSection parent) {
        return keys(parent).stream().map(k -> k.toLowerCase(Locale.ROOT)).toList();
    }

    @SuppressWarnings("unused")
    private static YamlConfiguration unused() {
        return null;
    }
}
