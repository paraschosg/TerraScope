package com.terrascope.demo;

import com.terrascope.model.system.DiskUsage;
import com.terrascope.model.system.SystemField;
import com.terrascope.model.system.SystemGroup;
import com.terrascope.model.system.SystemLoad;
import com.terrascope.model.system.SystemReport;
import com.terrascope.model.system.SystemSection;
import com.terrascope.model.system.SystemSection.Kind;
import com.terrascope.model.system.SystemSummary;
import com.terrascope.model.system.SystemUnits;
import com.terrascope.service.SystemInfoService;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

/**
 * The sample computer: "DESK-PC", the machine at {@value SampleNetwork#THIS_COMPUTER} in the sample
 * network, a ThinkPad with Windows 11 Pro. Every identifier is made up. Load wanders gently with
 * sample time. Thread-safe.
 */
final class SampleSystemInfo implements SystemInfoService {

    static final String COMPUTER_NAME = "DESK-PC";
    private static final long GB = 1024L * 1024 * 1024;
    private static final long MEMORY = 32 * GB;
    private static final long USABLE = 34_027_000_000L;
    private static final Duration UP = Duration.ofDays(2).plusHours(6).plusMinutes(18);

    private final SampleTime time;
    private final Instant started;

    SampleSystemInfo(SampleTime time) {
        this.time = Objects.requireNonNull(time);
        this.started = time.now();
    }

    @Override
    public SystemReport report() {
        Instant now = time.now();
        Duration uptime = UP.plus(Duration.between(started, now));
        ZoneId zone = ZoneId.systemDefault();
        List<DiskUsage> disks = List.of(
                new DiskUsage("C:", "Windows", "NTFS", 1_022_870_000_000L, 412_330_000_000L),
                new DiskUsage("D:", "Backup", "exFAT", 2_000_381_000_000L, 1_284_100_000_000L));
        SystemSummary summary = new SystemSummary(COMPUTER_NAME, "Windows 11 Pro", "24H2 (build 26100.2894)",
                "Lenovo ThinkPad T14 Gen 2i", "11th Gen Intel(R) Core(TM) i7-1165G7 @ 2.80GHz", 4, 8, MEMORY, uptime, disks);
        Instant booted = now.minus(uptime);
        List<SystemSection> sections = List.of(
                section(Kind.OPERATING_SYSTEM, group("",
                        f("Edition", "Windows 11 Pro"), f("Version", "24H2"), f("Build", "26100.2894"),
                        f("Kernel version", "10.0.26100"), f("Architecture", "64-bit"),
                        f("Installed", SystemUnits.date(Instant.parse("2025-03-14T09:12:00Z"), zone)),
                        f("Last started", SystemUnits.dateTime(booted, zone)), f("Up for", SystemUnits.duration(uptime)),
                        s("Registered to", "Alex Morgan"), s("Product ID", "00330-80000-00000-AA123"),
                        f("Regional format", "en-GB"), f("Display language", "en-GB"),
                        f("Time zone", "(UTC+00:00) Dublin, Edinburgh, Lisbon, London"),
                        f("Windows folder", "C:\\WINDOWS"))),
                section(Kind.COMPUTER,
                        group("", f("Computer name", COMPUTER_NAME), f("Manufacturer", "LENOVO"),
                                f("Model", "ThinkPad T14 Gen 2i (20W0)"), f("Kind", "Laptop"),
                                f("System type", "x64-based PC"), f("Workgroup", "WORKGROUP"),
                                f("Signed-in user", COMPUTER_NAME + "\\alex"),
                                f("Hypervisor", "Running (Hyper-V or virtualization-based security)"),
                                f("Firmware", "UEFI"), s("System UUID", "3F2A8C10-7D4E-11EF-9B3A-00E04C681AF3")),
                        group("Motherboard", f("Manufacturer", "LENOVO"), f("Product", "20W0003TUK"),
                                f("Version", "SDK0J40697 WIN"), s("Serial number", "L1HF2AB01X7")),
                        group("BIOS", f("Vendor", "LENOVO"), f("Version", "N34ET62W (1.62)"),
                                f("Release date", SystemUnits.date(Instant.parse("2025-11-20T00:00:00Z"), zone)),
                                f("SMBIOS version", "3.3"), s("Serial number", "PF3K9X2Q"))),
                section(Kind.PROCESSOR, group("11th Gen Intel(R) Core(TM) i7-1165G7 @ 2.80GHz",
                        f("Manufacturer", "Intel"), f("Cores", "4"), f("Logical processors", "8"),
                        f("Base speed", "2.8 GHz"), f("L2 cache", "5 MB"), f("L3 cache", "12 MB"),
                        f("Socket", "U3E1"), f("Virtualization", "In use by Windows"),
                        f("Identifier", "Intel64 Family 6 Model 140 Stepping 1"))),
                section(Kind.MEMORY,
                        group("", f("Installed", "32 GB"), f("Usable by Windows", SystemUnits.bytes(USABLE)),
                                f("In use", SystemUnits.bytes(used(now)) + " (" + SystemUnits.percent((double) used(now) / USABLE) + ")"),
                                f("Available", SystemUnits.bytes(USABLE - used(now))),
                                f("Committed", "18.2 GB of 36.6 GB"), f("Slots used", "2 of 2"),
                                f("Type", "DDR4"), f("Speed", "3200 MT/s")),
                        module("ChannelA-DIMM0", "BANK 0"), module("ChannelB-DIMM0", "BANK 2")),
                section(Kind.STORAGE,
                        group("Samsung SSD 980 PRO 1TB", f("Type", "Solid-state drive (SSD)"), f("Connection", "NVMe"),
                                f("Size", "932 GB"), f("Health", "Healthy"), f("Firmware", "5B2QGXA7"),
                                s("Serial number", "S5GXNX0T612345A")),
                        group("WD Elements 2TB", f("Type", "Hard disk (HDD)"), f("Connection", "USB"),
                                f("Size", "1.82 TB"), f("Health", "Healthy"), f("Firmware", "1026"),
                                s("Serial number", "WX12A34B5678")),
                        volume(disks.get(0), "Local disk"), volume(disks.get(1), "Removable drive")),
                section(Kind.GRAPHICS,
                        group("Intel(R) Iris(R) Xe Graphics", f("Graphics processor", "Intel(R) Iris(R) Xe Graphics Family"),
                                f("Video memory", "128 MB"), f("Resolution", "2560 × 1440 at 60 Hz"),
                                f("Driver version", "32.0.101.6078"),
                                f("Driver date", SystemUnits.date(Instant.parse("2025-08-27T00:00:00Z"), zone)),
                                f("Status", "Working")),
                        group("DELL U2723QE", f("Manufacturer code", "DEL"), f("Made in", "2023")),
                        group("Display 2", f("Manufacturer code", "LEN"), f("Made in", "2021"))),
                section(Kind.NETWORK,
                        group(SampleNetwork.WIFI_NAME, f("Device", SampleNetwork.WIFI_DESCRIPTION),
                                f("Manufacturer", "Intel Corporation"), f("Status", "Connected"),
                                f("Link speed", "1.2 Gbit/s"), f("MAC address", SampleNetwork.THIS_MAC),
                                f("IPv4 address", SampleNetwork.THIS_COMPUTER + "/" + SampleNetwork.PREFIX_LENGTH),
                                f("IPv6 address", SampleNetwork.THIS_LINK_LOCAL + "/64, " + SampleNetwork.THIS_UNIQUE_LOCAL + "/64"),
                                f("Default gateway", SampleNetwork.GATEWAY), f("DNS servers", SampleNetwork.PI + ", " + SampleNetwork.GATEWAY),
                                f("Address assigned", "Automatically (DHCP from " + SampleNetwork.GATEWAY + ")"),
                                f("DNS suffix", SampleNetwork.DOMAIN)),
                        group(SampleNetwork.ETHERNET_NAME, f("Device", SampleNetwork.ETHERNET_DESCRIPTION),
                                f("Manufacturer", "Realtek"), f("Status", "Cable unplugged or not connected"),
                                f("MAC address", SampleNetwork.ETHERNET_MAC)),
                        group("Bluetooth Network Connection", f("Device", "Bluetooth Device (Personal Area Network)"),
                                f("Manufacturer", "Microsoft"), f("Status", "Cable unplugged or not connected"),
                                f("MAC address", "A4:34:D9:1F:6B:26"))),
                section(Kind.SECURITY, group("",
                        f("Antivirus", "Microsoft Defender Antivirus — on, up to date"), f("Real-time protection", "On"),
                        f("Virus definitions updated", SystemUnits.dateTime(now.minus(Duration.ofHours(5)), zone)),
                        f("Firewall", "Domain on · Private on · Public on"), f("User Account Control", "On"),
                        f("Secure Boot", "On"))),
                section(Kind.POWER,
                        group("5B10W13930", f("Charge", "86 %"), f("Status", "Plugged in"), f("Chemistry", "Lithium polymer")),
                        group("Power", f("Power plan", "Balanced"))),
                section(Kind.RUNTIME, group("",
                        f("TerraScope version", "0.1.0"), f("Data folder", "C:\\Users\\alex\\.terrascope"),
                        f("Java version", "25.0.4"), f("Java vendor", "Eclipse Adoptium"),
                        f("Java virtual machine", "OpenJDK 64-Bit Server VM"), f("JavaFX version", "25.0.4"),
                        f("Memory TerraScope uses", "212 MB of 7.94 GB allowed"),
                        f("Running for", SystemUnits.duration(Duration.ofMinutes(42).plus(Duration.between(started, now)))),
                        f("Process id", "14820"), f("Operating system as Java sees it", "Windows 11 10.0 amd64"),
                        f("Default locale", "en-GB"))));
        return new SystemReport(now, summary, sections, "");
    }

    @Override
    public SystemLoad load() {
        Instant now = time.now();
        double seconds = now.toEpochMilli() / 1000.0;
        double cpu = 0.17 + 0.09 * Math.sin(seconds / 4.0) + 0.04 * Math.sin(seconds / 1.3);
        return new SystemLoad(now, cpu, used(now), USABLE);
    }

    private static long used(Instant now) {
        double minutes = now.toEpochMilli() / 60_000.0;
        return (long) (13.4e9 + 0.6e9 * Math.sin(minutes / 3.0));
    }

    private static SystemGroup module(String slot, String bank) {
        return group(slot, f("Capacity", "16 GB"), f("Type", "DDR4"), f("Speed", "3200 MT/s"),
                f("Manufacturer", "Samsung"), f("Part number", "M471A2K43EB1-CWE"), f("Form factor", "SODIMM"),
                f("Bank", bank));
    }

    private static SystemGroup volume(DiskUsage disk, String kind) {
        return group(disk.displayName(), f("Kind", kind), f("File system", disk.fileSystem()),
                f("Size", SystemUnits.bytes(disk.totalBytes())),
                f("Used", SystemUnits.bytes(disk.usedBytes()) + " (" + SystemUnits.percent(disk.usedFraction()) + ")"),
                f("Free", SystemUnits.bytes(disk.freeBytes())));
    }

    private static SystemSection section(Kind kind, SystemGroup... groups) {
        return new SystemSection(kind, List.of(groups));
    }

    private static SystemGroup group(String heading, SystemField... fields) {
        return new SystemGroup(heading, List.of(fields));
    }

    private static SystemField f(String label, String value) {
        return SystemField.of(label, value);
    }

    private static SystemField s(String label, String value) {
        return SystemField.secret(label, value);
    }
}
