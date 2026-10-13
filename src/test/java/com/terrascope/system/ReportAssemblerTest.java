package com.terrascope.system;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.terrascope.model.system.DiskUsage;
import com.terrascope.model.system.SystemField;
import com.terrascope.model.system.SystemGroup;
import com.terrascope.model.system.SystemReport;
import com.terrascope.model.system.SystemSection;
import com.terrascope.model.system.SystemSection.Kind;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportAssemblerTest {

    static final Instant NOW = Instant.parse("2026-09-30T08:41:00Z");

    static JvmFacts jvm() {
        return new JvmFacts("JVM-NAME", "sam", "Windows 11", "10.0", "amd64", 12, 16L << 30, 6L << 30,
                List.of(new DiskUsage("C:", "", "NTFS", 500_000_000_000L, 100_000_000_000L)),
                List.of(new SystemGroup("Ethernet", List.of(SystemField.of("IPv4 address", "10.0.0.9/24")))),
                List.of(SystemField.of("TerraScope version", "0.1.0"), SystemField.of("Java version", "25.0.4")));
    }

    static JsonObject fixture() throws IOException {
        try (InputStream in = Objects.requireNonNull(ReportAssemblerTest.class.getResourceAsStream("cim-desktop.json"))) {
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static SystemReport desktop() throws IOException {
        return ReportAssembler.assemble(fixture(), jvm(), NOW, ZoneOffset.UTC, Optional.of(Duration.ofHours(30)), "");
    }

    private static List<SystemField> fields(SystemReport report, Kind kind, String heading) {
        return report.section(kind).orElseThrow().groups().stream()
                .filter(g -> g.heading().equals(heading)).findFirst().orElseThrow().fields();
    }

    private static Optional<SystemField> field(SystemReport report, Kind kind, String heading, String label) {
        return fields(report, kind, heading).stream().filter(f -> f.label().equals(label)).findFirst();
    }

    private static String value(SystemReport report, Kind kind, String heading, String label) {
        return field(report, kind, heading, label).orElseThrow(() -> new AssertionError(label + " missing")).value();
    }

    @Test
    void theSummaryReadsTheHeadlines() throws IOException {
        SystemReport report = desktop();
        var s = report.summary();
        assertEquals("TOWER-01", s.computerName());
        assertEquals("Windows 11 Pro", s.operatingSystem());
        assertEquals("24H2 (build 26100.2894)", s.osVersion());
        assertEquals("", s.model(), "firmware placeholders read as missing");
        assertEquals("AMD Ryzen 7 7700X 8-Core Processor", s.processor());
        assertEquals(8, s.cores());
        assertEquals(16, s.logicalProcessors());
        assertEquals(32L << 30, s.memoryTotalBytes(), "installed memory is the sum of the modules");
        assertEquals(Duration.ofHours(30), s.uptime());
        assertEquals(List.of("C:", "D:"), s.disks().stream().map(DiskUsage::name).toList(),
                "local disks only, by drive; no CD drive, no network drive");
        assertTrue(report.complete());
    }

    @Test
    void sectionsComeInOrderAndEmptyOnesAreLeftOut() throws IOException {
        List<Kind> kinds = desktop().sections().stream().map(SystemSection::kind).toList();
        assertEquals(List.of(Kind.OPERATING_SYSTEM, Kind.COMPUTER, Kind.PROCESSOR, Kind.MEMORY, Kind.STORAGE,
                Kind.GRAPHICS, Kind.NETWORK, Kind.SECURITY, Kind.POWER, Kind.RUNTIME), kinds);
    }

    @Test
    void identifiersAreMarkedSensitive() throws IOException {
        SystemReport report = desktop();
        assertTrue(field(report, Kind.OPERATING_SYSTEM, "", "Product ID").orElseThrow().sensitive());
        assertTrue(field(report, Kind.OPERATING_SYSTEM, "", "Registered to").orElseThrow().sensitive());
        assertTrue(field(report, Kind.COMPUTER, "", "System UUID").orElseThrow().sensitive());
        assertTrue(field(report, Kind.COMPUTER, "Motherboard", "Serial number").orElseThrow().sensitive());
        assertTrue(field(report, Kind.STORAGE, "WD_BLACK SN850X 2000GB", "Serial number").orElseThrow().sensitive());
        assertFalse(field(report, Kind.COMPUTER, "", "Computer name").orElseThrow().sensitive());
        assertEquals("E823_8FA6_BF53_0001_001B_448B_4A1C_2F9E",
                value(report, Kind.STORAGE, "WD_BLACK SN850X 2000GB", "Serial number"), "trailing dot removed");
        assertTrue(field(report, Kind.COMPUTER, "BIOS", "Serial number").isEmpty(),
                "\"System Serial Number\" is a placeholder, not a serial");
    }

    @Test
    void operatingSystemAndComputer() throws IOException {
        SystemReport report = desktop();
        assertEquals("26100.2894", value(report, Kind.OPERATING_SYSTEM, "", "Build"));
        assertEquals("14 Mar 2025", value(report, Kind.OPERATING_SYSTEM, "", "Installed"));
        assertEquals("28 Sep 2026, 02:23", value(report, Kind.OPERATING_SYSTEM, "", "Last started"));
        assertEquals("1 day 6 hours", value(report, Kind.OPERATING_SYSTEM, "", "Up for"));
        assertTrue(field(report, Kind.OPERATING_SYSTEM, "", "Organisation").isEmpty());
        assertEquals("Desktop", value(report, Kind.COMPUTER, "", "Kind"));
        assertEquals("WORKGROUP", value(report, Kind.COMPUTER, "", "Workgroup"));
        assertEquals("Not running", value(report, Kind.COMPUTER, "", "Hypervisor"));
        assertTrue(field(report, Kind.COMPUTER, "", "Manufacturer").isEmpty());
        assertEquals("PRIME B650-PLUS", value(report, Kind.COMPUTER, "Motherboard", "Product"));
        assertEquals("9 May 2025", value(report, Kind.COMPUTER, "BIOS", "Release date"));
    }

    @Test
    void processorAndMemory() throws IOException {
        SystemReport report = desktop();
        String cpu = "AMD Ryzen 7 7700X 8-Core Processor";
        assertEquals("AMD", value(report, Kind.PROCESSOR, cpu, "Manufacturer"));
        assertEquals("4.5 GHz", value(report, Kind.PROCESSOR, cpu, "Base speed"));
        assertEquals("32 MB", value(report, Kind.PROCESSOR, cpu, "L3 cache"));
        assertEquals("Enabled in firmware", value(report, Kind.PROCESSOR, cpu, "Virtualization"));
        assertEquals("32 GB", value(report, Kind.MEMORY, "", "Installed"));
        assertEquals("2 of 4", value(report, Kind.MEMORY, "", "Slots used"));
        assertEquals("DDR5", value(report, Kind.MEMORY, "", "Type"));
        assertEquals("6000 MT/s", value(report, Kind.MEMORY, "", "Speed"));
        assertEquals("31.8 GB", value(report, Kind.MEMORY, "", "Usable by Windows"));
        assertEquals("12.8 GB (40 %)", value(report, Kind.MEMORY, "", "In use"));
        assertEquals("KF560C36-16", value(report, Kind.MEMORY, "DIMM_A2", "Part number"));
        assertEquals("DIMM", value(report, Kind.MEMORY, "DIMM_A2", "Form factor"));
    }

    @Test
    void storageDecodesDiskTypesAndVolumes() throws IOException {
        SystemReport report = desktop();
        assertEquals("Solid-state drive (SSD)", value(report, Kind.STORAGE, "WD_BLACK SN850X 2000GB", "Type"));
        assertEquals("NVMe", value(report, Kind.STORAGE, "WD_BLACK SN850X 2000GB", "Connection"));
        assertEquals("1.82 TB", value(report, Kind.STORAGE, "WD_BLACK SN850X 2000GB", "Size"));
        assertEquals("Hard disk (HDD)", value(report, Kind.STORAGE, "ST4000DM004-2U9104", "Type"));
        assertEquals("SATA", value(report, Kind.STORAGE, "ST4000DM004-2U9104", "Connection"));
        assertEquals("Warning", value(report, Kind.STORAGE, "ST4000DM004-2U9104", "Health"));
        assertEquals("Local disk", value(report, Kind.STORAGE, "D: Data", "Kind"));
        assertEquals("CD/DVD drive", value(report, Kind.STORAGE, "E:", "Kind"));
        assertTrue(field(report, Kind.STORAGE, "E:", "Size").isEmpty(), "an empty drive has no size");
        assertEquals("Network drive", value(report, Kind.STORAGE, "Z: share", "Kind"));
    }

    @Test
    void graphicsAndDisplays() throws IOException {
        SystemReport report = desktop();
        assertEquals("2560 × 1440 at 144 Hz", value(report, Kind.GRAPHICS, "NVIDIA GeForce RTX 4070", "Resolution"));
        assertEquals("12 GB", value(report, Kind.GRAPHICS, "NVIDIA GeForce RTX 4070", "Video memory"));
        assertEquals("Working", value(report, Kind.GRAPHICS, "NVIDIA GeForce RTX 4070", "Status"));
        assertTrue(field(report, Kind.GRAPHICS, "AMD Radeon(TM) Graphics", "Resolution").isEmpty());
        assertEquals("2023", value(report, Kind.GRAPHICS, "DELL U2723QE", "Made in"));
        assertEquals("GSM", value(report, Kind.GRAPHICS, "Display 2", "Manufacturer code"));
    }

    @Test
    void networkAdaptersConnectedFirst() throws IOException {
        SystemReport report = desktop();
        List<String> headings = report.section(Kind.NETWORK).orElseThrow().groups().stream()
                .map(SystemGroup::heading).toList();
        assertEquals(List.of("Ethernet", "Wi-Fi"), headings);
        assertEquals("2.5 Gbit/s", value(report, Kind.NETWORK, "Ethernet", "Link speed"));
        assertEquals("10.0.0.25/24", value(report, Kind.NETWORK, "Ethernet", "IPv4 address"));
        assertEquals("fe80::1c2b:3d4e:5f60:7182/64", value(report, Kind.NETWORK, "Ethernet", "IPv6 address"));
        assertEquals("10.0.0.1, 1.1.1.1", value(report, Kind.NETWORK, "Ethernet", "DNS servers"));
        assertEquals("Automatically (DHCP from 10.0.0.1)", value(report, Kind.NETWORK, "Ethernet", "Address assigned"));
        assertEquals("Cable unplugged or not connected", value(report, Kind.NETWORK, "Wi-Fi", "Status"));
        assertTrue(field(report, Kind.NETWORK, "Wi-Fi", "Link speed").isEmpty(), "no speed while disconnected");
        assertTrue(field(report, Kind.NETWORK, "Wi-Fi", "Address assigned").isEmpty());
    }

    @Test
    void securityAndPower() throws IOException {
        SystemReport report = desktop();
        List<String> antivirus = fields(report, Kind.SECURITY, "").stream()
                .filter(f -> f.label().equals("Antivirus")).map(SystemField::value).toList();
        assertEquals(List.of("Windows Defender — on, up to date", "Old Antivirus — off"), antivirus);
        assertEquals("Domain on · Private on · Public off", value(report, Kind.SECURITY, "", "Firewall"));
        assertEquals("On", value(report, Kind.SECURITY, "", "User Account Control"));
        assertEquals("Not supported", value(report, Kind.SECURITY, "", "Secure Boot"));
        assertEquals("Balanced", value(report, Kind.POWER, "", "Power plan"));
        assertEquals("25.0.4", value(report, Kind.RUNTIME, "", "Java version"));
    }

    @Test
    void withoutWindowsManagementInstrumentationTheJvmFactsStand() {
        SystemReport report = ReportAssembler.assemble(null, jvm(), NOW, ZoneOffset.UTC, Optional.empty(),
                "Windows did not answer.");
        assertFalse(report.complete());
        assertEquals("JVM-NAME", report.summary().computerName());
        assertEquals("Windows 11", report.summary().operatingSystem());
        assertEquals(12, report.summary().logicalProcessors());
        assertEquals(16L << 30, report.summary().memoryTotalBytes());
        assertEquals(Duration.ZERO, report.summary().uptime());
        assertEquals(List.of("C:"), report.summary().disks().stream().map(DiskUsage::name).toList());
        assertEquals("10.0.0.9/24", value(report, Kind.NETWORK, "Ethernet", "IPv4 address"));
        assertEquals("12", value(report, Kind.PROCESSOR, "", "Logical processors"));
        assertTrue(report.section(Kind.GRAPHICS).isEmpty());
        assertTrue(report.section(Kind.SECURITY).isEmpty());
        assertTrue(report.section(Kind.RUNTIME).isPresent());
    }

    @Test
    void powerShell51ListsOfOneAndWrappedListsAreRead() {
        JsonObject cim = JsonParser.parseString("""
                {"processors": {"name": "Intel(R) Core(TM) i5-1135G7 @ 2.40GHz", "cores": 4, "logical": 8},
                 "adapters": {"value": [{"name": "Wi-Fi", "status": 2, "speed": 866700000,
                              "addresses": "192.168.1.20", "subnets": "255.255.255.0"}], "Count": 1},
                 "batteries": [{"name": "Battery", "charge": 41, "status": 1, "minutesLeft": 95, "chemistry": 6}],
                 "os": {"booted": "2026-09-30T06:41:00Z"}}
                """).getAsJsonObject();
        SystemReport report = ReportAssembler.assemble(cim, jvm(), NOW, ZoneOffset.UTC, Optional.empty(), "");
        assertEquals(4, report.summary().cores());
        assertEquals(Duration.ofHours(2), report.summary().uptime(), "uptime from the boot time");
        assertEquals("192.168.1.20/24", value(report, Kind.NETWORK, "Wi-Fi", "IPv4 address"));
        assertEquals("867 Mbit/s", value(report, Kind.NETWORK, "Wi-Fi", "Link speed"));
        assertEquals("1 hour 35 minutes", value(report, Kind.POWER, "Battery", "Time left"));
        assertEquals("On battery", value(report, Kind.POWER, "Battery", "Status"));
        assertEquals("Lithium-ion", value(report, Kind.POWER, "Battery", "Chemistry"));
    }

    @Test
    void codesBecomeWords() {
        assertEquals("20", ReportAssembler.prefixLength("255.255.240.0"));
        assertEquals("64", ReportAssembler.prefixLength("64"));
        assertEquals("on, out of date", ReportAssembler.antivirusState(0x61010));
        assertEquals("snoozed", ReportAssembler.antivirusState(0x62000));
        assertEquals("Laptop", ReportAssembler.pcSystemType(2));
        assertEquals("", ReportAssembler.memoryType(99));
        assertEquals("LPDDR5", ReportAssembler.memoryType(35));
        assertEquals("USB", ReportAssembler.busType(7));
        assertEquals("Charging", ReportAssembler.batteryStatus(6));
        assertEquals("Windows 10 Home", ReportAssembler.windowsName("Microsoft Windows 10 Home"));
    }
}
