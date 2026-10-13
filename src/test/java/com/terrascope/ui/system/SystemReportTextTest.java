package com.terrascope.ui.system;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.terrascope.model.system.DiskUsage;
import com.terrascope.model.system.SystemField;
import com.terrascope.model.system.SystemGroup;
import com.terrascope.model.system.SystemReport;
import com.terrascope.model.system.SystemSection;
import com.terrascope.model.system.SystemSummary;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SystemReportTextTest {

    private static SystemReport report(String limitation) {
        SystemSummary summary = new SystemSummary("DESK/PC 1", "Windows 11 Pro", "24H2", "", "Intel Core i7", 4, 8,
                32L << 30, Duration.ofHours(5), List.of(new DiskUsage("C:", "Windows", "NTFS", 1000, 400)));
        List<SystemSection> sections = List.of(new SystemSection(SystemSection.Kind.COMPUTER, List.of(
                new SystemGroup("", List.of(SystemField.of("Computer name", "DESK/PC 1"),
                        SystemField.secret("System UUID", "1234-ABCD"))),
                new SystemGroup("BIOS", List.of(SystemField.of("Version", "1.62"))))));
        return new SystemReport(Instant.parse("2026-09-30T08:41:00Z"), summary, sections, limitation);
    }

    @Test
    void textHidesIdentifiersUnlessShown() {
        String hidden = SystemReportText.text(report(""), false, ZoneOffset.UTC);
        assertEquals("""
                TerraScope system report
                Computer: DESK/PC 1
                Read: 30 Sep 2026, 08:41

                == Computer ==
                Computer name: DESK/PC 1
                System UUID: (hidden)
                -- BIOS --
                Version: 1.62
                """, hidden);
        assertTrue(SystemReportText.text(report(""), true, ZoneOffset.UTC).contains("System UUID: 1234-ABCD"));
        assertTrue(SystemReportText.text(report("WMI was slow."), false, ZoneOffset.UTC).contains("Note: WMI was slow."));
    }

    @Test
    void jsonCarriesSummaryAndSections() {
        JsonObject json = JsonParser.parseString(SystemReportText.json(report(""), false)).getAsJsonObject();
        assertEquals("terrascope-system-report", json.get("format").getAsString());
        assertTrue(json.get("identifiersHidden").getAsBoolean());
        assertFalse(json.has("limitation"));
        assertEquals(34359738368L, json.getAsJsonObject("summary").get("memoryTotalBytes").getAsLong());
        assertEquals(18000, json.getAsJsonObject("summary").get("uptimeSeconds").getAsLong());
        JsonObject uuid = json.getAsJsonArray("sections").get(0).getAsJsonObject().getAsJsonArray("groups").get(0)
                .getAsJsonObject().getAsJsonArray("fields").get(1).getAsJsonObject();
        assertEquals("(hidden)", uuid.get("value").getAsString());
        assertTrue(uuid.get("identifier").getAsBoolean());
        assertFalse(SystemReportText.json(report(""), false).contains("1234-ABCD"));
        assertTrue(SystemReportText.json(report(""), true).contains("1234-ABCD"));
    }

    @Test
    void fileNamesAreSafe() {
        assertEquals("system-DESK_PC_1-2026-09-30", SystemReportText.fileName(report(""), ZoneOffset.UTC));
    }

    @Test
    void processorNamesShorten() {
        assertEquals("Intel Core i7-1165G7", SystemWords.shortProcessor("11th Gen Intel(R) Core(TM) i7-1165G7 @ 2.80GHz"));
        assertEquals("AMD Ryzen 7 7700X", SystemWords.shortProcessor("AMD Ryzen 7 7700X 8-Core Processor"));
        assertEquals("AMD Ryzen 7 7840U", SystemWords.shortProcessor("AMD Ryzen 7 7840U w/ Radeon 780M Graphics"));
        assertEquals("Core i7-1165G7", SystemWords.processorModel("11th Gen Intel(R) Core(TM) i7-1165G7 @ 2.80GHz"));
        assertEquals("Intel · 4 cores · 8 threads",
                SystemWords.processorLine("11th Gen Intel(R) Core(TM) i7-1165G7 @ 2.80GHz", 4, 8));
        assertEquals("8 threads", SystemWords.coresAndThreads(0, 8));
        assertEquals("", SystemWords.shortProcessor(null));
    }
}
