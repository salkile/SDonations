package com.salkile.sdonations.reward;

/**
 * Normalizes a configured command payload into a dispatchable console command.
 *
 * <p>Only configurations produce payloads; this class exists to keep the rules explicit and testable:
 * a leading slash is optional, and any line break is removed so a substituted placeholder can never
 * inject a second command.</p>
 */
public final class Sanitizer {

    private Sanitizer() {
    }

    public static String sanitize(String payload) {
        if (payload == null) {
            return "";
        }
        String cleaned = payload.replace("\r", " ").replace("\n", "\t").trim();
        while (cleaned.startsWith("/")) {
            cleaned = cleaned.substring(1);
        }
        return cleaned.trim();
    }
}
