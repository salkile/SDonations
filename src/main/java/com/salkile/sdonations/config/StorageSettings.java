package com.salkile.sdonations.config;

/**
 * Storage configuration.
 *
 * <p>Only SQLite is implemented in 1.0.0. The {@code type} key exists so that a future release can
 * add MySQL/MariaDB without a configuration migration; unsupported values are rejected loudly at
 * load time instead of silently falling back.</p>
 */
public record StorageSettings(String type, String fileName, int busyTimeoutMs, int historyRetentionDays) {

    public boolean isSqlite() {
        return "sqlite".equalsIgnoreCase(type);
    }
}
