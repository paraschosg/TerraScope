package com.terrascope.system;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Lenient reading of what Windows PowerShell 5.1's {@code ConvertTo-Json} prints: a list of one may
 * come as a bare object or as {@code {"value": [...], "Count": n}}, lists may hold nulls, strings
 * may be padded with spaces, and every field may be missing or null.
 */
final class Json {

    /** Values firmware writes when the maker left a field empty; they read as missing. */
    private static final List<String> PLACEHOLDERS = List.of("to be filled by o.e.m.", "system manufacturer",
            "system product name", "system version", "default string", "not applicable", "not specified", "none",
            "o.e.m.", "oem", "default", "unknown", "base board product name", "base board serial number",
            "system serial number", "chassis serial number", "123456789", "0", "00000000");

    private Json() {
    }

    /** The object under {@code key}, or an empty object. */
    static JsonObject object(JsonObject parent, String key) {
        JsonElement value = parent == null ? null : parent.get(key);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    /** The objects of the list under {@code key}; empty when missing. */
    static List<JsonObject> objects(JsonObject parent, String key) {
        List<JsonObject> rows = new ArrayList<>();
        for (JsonElement element : elements(parent == null ? null : parent.get(key))) {
            if (element.isJsonObject()) {
                rows.add(element.getAsJsonObject());
            }
        }
        return rows;
    }

    /** The non-blank strings of the list under {@code key}, trimmed. */
    static List<String> texts(JsonObject parent, String key) {
        List<String> values = new ArrayList<>();
        for (JsonElement element : elements(parent == null ? null : parent.get(key))) {
            if (element.isJsonPrimitive()) {
                String value = element.getAsString().strip();
                if (!value.isEmpty()) {
                    values.add(value);
                }
            }
        }
        return values;
    }

    /** The trimmed text of a simple field; empty when missing, blank or a firmware placeholder. */
    static String text(JsonObject row, String key) {
        JsonElement value = row == null ? null : row.get(key);
        if (value == null || !value.isJsonPrimitive()) {
            return "";
        }
        String text = value.getAsString().strip().replaceAll("\\s{2,}", " ");
        return PLACEHOLDERS.contains(text.toLowerCase(java.util.Locale.ROOT)) ? "" : text;
    }

    /** A whole number; {@code -1} when missing or not a number. */
    static long number(JsonObject row, String key) {
        JsonElement value = row == null ? null : row.get(key);
        if (value == null || !value.isJsonPrimitive()) {
            return -1;
        }
        if (value.getAsJsonPrimitive().isNumber()) {
            return value.getAsLong();
        }
        try {
            return Long.parseLong(value.getAsString().strip());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** True, false, or empty when missing; numbers 0 and 1 count as booleans too. */
    static Optional<Boolean> flag(JsonObject row, String key) {
        JsonElement value = row == null ? null : row.get(key);
        if (value == null || !value.isJsonPrimitive()) {
            return Optional.empty();
        }
        if (value.getAsJsonPrimitive().isBoolean()) {
            return Optional.of(value.getAsBoolean());
        }
        String text = value.getAsString().strip().toLowerCase(java.util.Locale.ROOT);
        return switch (text) {
            case "true", "1" -> Optional.of(true);
            case "false", "0" -> Optional.of(false);
            default -> Optional.empty();
        };
    }

    /** An ISO-8601 instant the script printed; empty when missing or unreadable. */
    static Optional<Instant> instant(JsonObject row, String key) {
        String text = text(row, key);
        if (text.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(text));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static List<JsonElement> elements(JsonElement value) {
        if (value == null || value.isJsonNull()) {
            return List.of();
        }
        if (value.isJsonArray()) {
            List<JsonElement> list = new ArrayList<>();
            for (JsonElement element : (JsonArray) value) {
                if (element != null && !element.isJsonNull()) {
                    list.add(element);
                }
            }
            return list;
        }
        if (value.isJsonObject() && value.getAsJsonObject().has("value") && value.getAsJsonObject().has("Count")) {
            return elements(value.getAsJsonObject().get("value"));
        }
        return List.of(value);
    }
}
