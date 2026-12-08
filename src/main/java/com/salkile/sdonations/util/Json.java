package com.salkile.sdonations.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Small, defensive JSON helper around Gson.
 *
 * <p>Provider payloads are untrusted input: every accessor returns an empty value instead of
 * throwing, and numeric conversion tolerates the string-encoded numbers some stores emit.</p>
 */
public final class Json {

    private static final Gson PRETTY = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Gson COMPACT = new GsonBuilder().disableHtmlEscaping().create();

    private Json() {
    }

    public static Optional<JsonObject> parseObject(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonElement element = JsonParser.parseString(raw);
            return element.isJsonObject() ? Optional.of(element.getAsJsonObject()) : Optional.empty();
        } catch (JsonSyntaxException | IllegalStateException e) {
            return Optional.empty();
        }
    }

    public static String pretty(JsonElement element) {
        return element == null ? "null" : PRETTY.toJson(element);
    }

    public static String compact(JsonElement element) {
        return element == null ? "null" : COMPACT.toJson(element);
    }

    public static Optional<String> string(JsonObject object, String... path) {
        JsonElement element = walk(object, path);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return Optional.empty();
        }
        String value = element.getAsString();
        return value.isBlank() ? Optional.empty() : Optional.of(value);
    }

    public static String stringOr(JsonObject object, String fallback, String... path) {
        return string(object, path).orElse(fallback);
    }

    public static Optional<BigDecimal> decimal(JsonObject object, String... path) {
        JsonElement element = walk(object, path);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new BigDecimal(element.getAsString().replace(",", ".").trim()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /**
     * Reads a monetary value that may arrive as a formatted string (CraftingStore's {@code {price}}
     * is often "R$ 24,90"). Handles both decimal separators and thousands separators.
     */
    public static Optional<BigDecimal> money(JsonObject object, String... path) {
        Optional<String> raw = string(object, path);
        if (raw.isPresent()) {
            Optional<BigDecimal> parsed = parseMoney(raw.get());
            if (parsed.isPresent()) {
                return parsed;
            }
        }
        return decimal(object, path);
    }

    public static Optional<BigDecimal> parseMoney(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String cleaned = raw.trim().replaceAll("[^0-9.,\\-]", "");
        if (cleaned.isEmpty() || cleaned.equals("-")) {
            return Optional.empty();
        }
        int lastComma = cleaned.lastIndexOf(',');
        int lastDot = cleaned.lastIndexOf('.');
        String normalized;
        if (lastComma >= 0 && lastDot >= 0) {
            if (lastComma > lastDot) {
                normalized = cleaned.replace(".", "").replace(',', '.');
            } else {
                normalized = cleaned.replace(",", "");
            }
        } else if (lastComma >= 0) {
            String decimals = cleaned.substring(lastComma + 1);
            boolean looksDecimal = decimals.length() == 2 && cleaned.indexOf(',') == lastComma;
            normalized = looksDecimal ? cleaned.replace(',', '.') : cleaned.replace(",", "");
        } else {
            normalized = cleaned;
        }
        try {
            return Optional.of(new BigDecimal(normalized));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    public static Optional<Long> integer(JsonObject object, String... path) {
        JsonElement element = walk(object, path);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new BigDecimal(element.getAsString().trim()).longValue());
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    public static Optional<JsonObject> object(JsonObject object, String... path) {
        JsonElement element = walk(object, path);
        return element != null && element.isJsonObject() ? Optional.of(element.getAsJsonObject()) : Optional.empty();
    }

    public static List<JsonObject> objectArray(JsonObject object, String... path) {
        JsonElement element = walk(object, path);
        if (element == null || !element.isJsonArray()) {
            return List.of();
        }
        JsonArray array = element.getAsJsonArray();
        List<JsonObject> result = new ArrayList<>(array.size());
        for (JsonElement child : array) {
            if (child.isJsonObject()) {
                result.add(child.getAsJsonObject());
            }
        }
        return result;
    }

    public static Optional<Instant> instant(JsonObject object, String... path) {
        return string(object, path).flatMap(Json::parseInstant);
    }

    public static Optional<Instant> parseInstant(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String value = raw.trim();
        try {
            return Optional.of(Instant.parse(value));
        } catch (DateTimeParseException ignored) {
            // fall through
        }
        try {
            return Optional.of(OffsetDateTime.parse(value).toInstant());
        } catch (DateTimeParseException ignored) {
            // fall through
        }
        // Unix seconds (CraftingStore {timestamp})
        try {
            long epoch = Long.parseLong(value);
            if (epoch > 100_000_000_000L) {
                return Optional.of(Instant.ofEpochMilli(epoch));
            }
            return Optional.of(Instant.ofEpochSecond(epoch));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    public static JsonElement walk(JsonObject object, String... path) {
        if (object == null || path.length == 0) {
            return null;
        }
        JsonElement current = object;
        for (String segment : path) {
            if (current == null || !current.isJsonObject()) {
                return null;
            }
            current = current.getAsJsonObject().get(segment);
        }
        return current;
    }
}
