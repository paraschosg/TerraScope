package com.terrascope.scan.net;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/** Runs read-only scripts in Windows PowerShell 5.1 and reads what {@code ConvertTo-Json} printed. */
final class PowerShell {

    private PowerShell() {
    }

    /** The script is passed as one argument; nothing of it is interpreted by a command shell. */
    static List<String> command(String script) {
        return List.of(CommandRunner.system32("WindowsPowerShell\\v1.0\\powershell.exe"),
                "-NoLogo", "-NoProfile", "-NonInteractive", "-Command", script);
    }

    /**
     * The objects of a list printed by {@code ConvertTo-Json}. PowerShell 5.1 prints a bare object
     * for a list of one and nothing at all for an empty list.
     *
     * @throws JsonParseException when the text is not JSON
     */
    static List<JsonObject> rows(String json) {
        List<JsonObject> rows = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return rows;
        }
        JsonElement root = JsonParser.parseString(json.trim());
        if (root.isJsonObject()) {
            rows.add(root.getAsJsonObject());
        } else if (root.isJsonArray()) {
            for (JsonElement element : root.getAsJsonArray()) {
                if (element.isJsonObject()) {
                    rows.add(element.getAsJsonObject());
                }
            }
        }
        return rows;
    }

    /** The text of a field, or null when it is missing or not a simple value. */
    static String text(JsonObject row, String field) {
        JsonElement value = row.get(field);
        return value == null || !value.isJsonPrimitive() ? null : value.getAsString();
    }

    /** The whole number of a field, or {@code fallback} when it is missing or not a number. */
    static int number(JsonObject row, String field, int fallback) {
        JsonElement value = row.get(field);
        boolean isNumber = value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber();
        return isNumber ? value.getAsInt() : fallback;
    }
}
