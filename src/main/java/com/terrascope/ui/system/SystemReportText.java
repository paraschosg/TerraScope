package com.terrascope.ui.system;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.terrascope.model.system.DiskUsage;
import com.terrascope.model.system.SystemField;
import com.terrascope.model.system.SystemGroup;
import com.terrascope.model.system.SystemReport;
import com.terrascope.model.system.SystemSection;
import com.terrascope.model.system.SystemSummary;
import com.terrascope.model.system.SystemUnits;

import java.time.ZoneId;
import java.util.Locale;

/**
 * The system report as plain text (for the clipboard and .txt files) and as JSON. Identifiers marked
 * sensitive are written as {@value #HIDDEN} unless the user chose to show them. Pure; any thread.
 */
final class SystemReportText {

    static final String HIDDEN = "(hidden)";

    private SystemReportText() {
    }

    /** What a field shows: its value, or {@value #HIDDEN} for a hidden identifier. */
    static String value(SystemField field, boolean showIdentifiers) {
        return field.sensitive() && !showIdentifiers ? HIDDEN : field.value();
    }

    static String text(SystemReport report, boolean showIdentifiers, ZoneId zone) {
        SystemSummary summary = report.summary();
        StringBuilder out = new StringBuilder();
        out.append("TerraScope system report\n");
        line(out, "Computer", summary.computerName());
        line(out, "Read", SystemUnits.dateTime(report.takenAt(), zone));
        if (!report.complete()) {
            line(out, "Note", report.limitation());
        }
        for (SystemSection section : report.sections()) {
            out.append('\n').append("== ").append(section.title()).append(" ==\n");
            for (SystemGroup group : section.groups()) {
                if (!group.heading().isEmpty()) {
                    out.append("-- ").append(group.heading()).append(" --\n");
                }
                for (SystemField field : group.fields()) {
                    line(out, field.label(), value(field, showIdentifiers));
                }
            }
        }
        return out.toString();
    }

    static String json(SystemReport report, boolean showIdentifiers) {
        SystemSummary s = report.summary();
        JsonObject root = new JsonObject();
        root.addProperty("format", "terrascope-system-report");
        root.addProperty("version", 1);
        root.addProperty("takenAt", report.takenAt().toString());
        if (!report.complete()) {
            root.addProperty("limitation", report.limitation());
        }
        root.addProperty("identifiersHidden", !showIdentifiers);
        JsonObject summary = new JsonObject();
        summary.addProperty("computerName", s.computerName());
        summary.addProperty("operatingSystem", s.operatingSystem());
        summary.addProperty("osVersion", s.osVersion());
        summary.addProperty("model", s.model());
        summary.addProperty("processor", s.processor());
        summary.addProperty("cores", s.cores());
        summary.addProperty("logicalProcessors", s.logicalProcessors());
        summary.addProperty("memoryTotalBytes", s.memoryTotalBytes());
        summary.addProperty("uptimeSeconds", s.uptime().toSeconds());
        JsonArray disks = new JsonArray();
        for (DiskUsage d : s.disks()) {
            JsonObject disk = new JsonObject();
            disk.addProperty("name", d.name());
            disk.addProperty("label", d.label());
            disk.addProperty("fileSystem", d.fileSystem());
            disk.addProperty("totalBytes", d.totalBytes());
            disk.addProperty("freeBytes", d.freeBytes());
            disks.add(disk);
        }
        summary.add("disks", disks);
        root.add("summary", summary);
        JsonArray sections = new JsonArray();
        for (SystemSection section : report.sections()) {
            JsonObject sectionJson = new JsonObject();
            sectionJson.addProperty("id", section.kind().name().toLowerCase(Locale.ROOT));
            sectionJson.addProperty("title", section.title());
            JsonArray groups = new JsonArray();
            for (SystemGroup group : section.groups()) {
                JsonObject groupJson = new JsonObject();
                groupJson.addProperty("heading", group.heading());
                JsonArray fields = new JsonArray();
                for (SystemField field : group.fields()) {
                    JsonObject fieldJson = new JsonObject();
                    fieldJson.addProperty("label", field.label());
                    fieldJson.addProperty("value", value(field, showIdentifiers));
                    if (field.sensitive()) {
                        fieldJson.addProperty("identifier", true);
                    }
                    fields.add(fieldJson);
                }
                groupJson.add("fields", fields);
                groups.add(groupJson);
            }
            sectionJson.add("groups", groups);
            sections.add(sectionJson);
        }
        root.add("sections", sections);
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root) + "\n";
    }

    /** "system-DESK-PC-2026-09-30" (no extension); safe as a file name. */
    static String fileName(SystemReport report, ZoneId zone) {
        String computer = report.summary().computerName().replaceAll("[^A-Za-z0-9._-]", "_");
        String date = report.takenAt().atZone(zone).toLocalDate().toString();
        return "system-" + (computer.isEmpty() ? "computer" : computer) + "-" + date;
    }

    private static void line(StringBuilder out, String label, String value) {
        out.append(label).append(": ").append(value).append('\n');
    }
}
