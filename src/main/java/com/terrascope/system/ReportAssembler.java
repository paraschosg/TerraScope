package com.terrascope.system;

import com.google.gson.JsonObject;
import com.terrascope.model.system.DiskUsage;
import com.terrascope.model.system.SystemGroup;
import com.terrascope.model.system.SystemReport;
import com.terrascope.model.system.SystemSection;
import com.terrascope.model.system.SystemSection.Kind;
import com.terrascope.model.system.SystemSummary;
import com.terrascope.model.system.SystemUnits;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Turns what {@link CimScript} printed and what the JVM knows into a {@link SystemReport}. Pure:
 * no I/O, so tests feed it recorded JSON. Codes Windows reports as numbers (memory type, bus
 * type, connection status …) become words here.
 */
final class ReportAssembler {

    /** Windows reports "unknown" link speeds and run times as huge numbers. */
    private static final long MAX_LINK_SPEED = 1_000_000_000_000L;
    private static final long MAX_MINUTES_LEFT = 7 * 24 * 60;

    private final JsonObject cim;
    private final JvmFacts jvm;
    private final Instant now;
    private final ZoneId zone;
    private final Optional<Duration> uptime;

    private ReportAssembler(JsonObject cim, JvmFacts jvm, Instant now, ZoneId zone, Optional<Duration> uptime) {
        this.cim = cim == null ? new JsonObject() : cim;
        this.jvm = jvm;
        this.now = now;
        this.zone = zone;
        this.uptime = uptime;
    }

    /**
     * @param cim        the script's object; null when it could not be read
     * @param uptime     from {@code GetTickCount64}; empty to use the boot time CIM reported
     * @param limitation what could not be read, or empty
     */
    static SystemReport assemble(JsonObject cim, JvmFacts jvm, Instant now, ZoneId zone, Optional<Duration> uptime,
                                 String limitation) {
        return new ReportAssembler(cim, jvm, now, zone, uptime).report(limitation);
    }

    private SystemReport report(String limitation) {
        List<SystemSection> sections = new ArrayList<>();
        add(sections, Kind.OPERATING_SYSTEM, operatingSystem());
        add(sections, Kind.COMPUTER, computer());
        add(sections, Kind.PROCESSOR, processors());
        add(sections, Kind.MEMORY, memory());
        add(sections, Kind.STORAGE, storage());
        add(sections, Kind.GRAPHICS, graphics());
        add(sections, Kind.NETWORK, network());
        add(sections, Kind.SECURITY, security());
        add(sections, Kind.POWER, power());
        add(sections, Kind.RUNTIME, List.of(new SystemGroup("", jvm.runtime())));
        return new SystemReport(now, summary(), sections, limitation);
    }

    private static void add(List<SystemSection> sections, Kind kind, List<SystemGroup> groups) {
        List<SystemGroup> filled = groups.stream().filter(g -> !g.fields().isEmpty()).toList();
        if (!filled.isEmpty()) {
            sections.add(new SystemSection(kind, filled));
        }
    }

    // Summary -----------------------------------------------------------------------------------

    private SystemSummary summary() {
        JsonObject os = Json.object(cim, "os");
        JsonObject computer = Json.object(cim, "computer");
        List<JsonObject> processors = Json.objects(cim, "processors");
        String name = first(Json.text(computer, "name"), jvm.computerName());
        String system = first(windowsName(Json.text(os, "caption")), jvm.osName());
        String processor = processors.isEmpty() ? "" : processorName(processors.getFirst());
        int cores = (int) processors.stream().mapToLong(p -> Math.max(0, Json.number(p, "cores"))).sum();
        long logicalSum = processors.stream().mapToLong(p -> Math.max(0, Json.number(p, "logical"))).sum();
        int logical = logicalSum > 0 ? (int) logicalSum : jvm.logicalProcessors();
        return new SystemSummary(name, system, osVersion(os), model(computer), processor, cores, logical,
                installedMemory(), uptime().orElse(Duration.ZERO), disks());
    }

    private Optional<Duration> uptime() {
        if (uptime.isPresent()) {
            return uptime;
        }
        return Json.instant(Json.object(cim, "os"), "booted").map(booted -> Duration.between(booted, now));
    }

    private long installedMemory() {
        long modules = Json.objects(cim, "memory").stream().mapToLong(m -> Math.max(0, Json.number(m, "capacity"))).sum();
        if (modules > 0) {
            return modules;
        }
        long total = Json.number(Json.object(cim, "computer"), "totalMemory");
        return total > 0 ? total : jvm.memoryTotalBytes();
    }

    private List<DiskUsage> disks() {
        List<DiskUsage> disks = new ArrayList<>();
        for (JsonObject volume : Json.objects(cim, "volumes")) {
            long type = Json.number(volume, "type");
            long size = Json.number(volume, "size");
            if ((type == 2 || type == 3) && size > 0) {
                disks.add(new DiskUsage(Json.text(volume, "drive"), Json.text(volume, "label"),
                        Json.text(volume, "fileSystem"), size, Math.max(0, Json.number(volume, "free"))));
            }
        }
        if (disks.isEmpty()) {
            disks.addAll(jvm.disks());
        }
        disks.sort(Comparator.comparing(DiskUsage::name));
        return disks;
    }

    // Sections ----------------------------------------------------------------------------------

    private List<SystemGroup> operatingSystem() {
        JsonObject os = Json.object(cim, "os");
        Fields fields = new Fields()
                .add("Edition", first(windowsName(Json.text(os, "caption")), jvm.osName()))
                .add("Version", Json.text(os, "displayVersion"))
                .add("Build", build(os))
                .add("Kernel version", first(Json.text(os, "version"), jvm.osVersion()))
                .add("Architecture", first(Json.text(os, "architecture"), jvm.osArch()))
                .add("Installed", Json.instant(os, "installed").map(this::date).orElse(""))
                .add("Last started", Json.instant(os, "booted").map(this::dateTime).orElse(""))
                .add("Up for", uptime().map(SystemUnits::duration).orElse(""))
                .secret("Registered to", Json.text(os, "registeredUser"))
                .add("Organisation", Json.text(os, "organization"))
                .secret("Product ID", Json.text(os, "productId"))
                .add("Regional format", Json.text(os, "locale"))
                .add("Display language", Json.text(os, "uiLanguage"))
                .add("Time zone", first(Json.text(os, "timeZone"), zone.getId()))
                .add("Windows folder", Json.text(os, "windowsDirectory"));
        return List.of(fields.group(""));
    }

    private List<SystemGroup> computer() {
        JsonObject c = Json.object(cim, "computer");
        List<SystemGroup> groups = new ArrayList<>();
        boolean domain = Json.flag(c, "partOfDomain").orElse(false);
        new Fields()
                .add("Computer name", first(Json.text(c, "name"), jvm.computerName()))
                .add("Manufacturer", Json.text(c, "manufacturer"))
                .add("Model", Json.text(c, "model"))
                .add("Kind", pcSystemType(Json.number(c, "pcSystemType")))
                .add("System type", Json.text(c, "systemType"))
                .add(domain ? "Domain" : "Workgroup", domain ? Json.text(c, "domain")
                        : first(Json.text(c, "workgroup"), Json.text(c, "domain")))
                .add("Signed-in user", first(Json.text(c, "userName"), jvm.userName()))
                .add("Hypervisor", Json.flag(c, "hypervisor").map(on -> on ? "Running (Hyper-V or virtualization-based security)"
                        : "Not running").orElse(""))
                .add("Firmware", firmware(Json.text(c, "firmware")))
                .secret("System UUID", Json.text(c, "uuid"))
                .addTo(groups, "");
        new Fields()
                .add("Manufacturer", Json.text(c, "boardMaker"))
                .add("Product", Json.text(c, "boardProduct"))
                .add("Version", Json.text(c, "boardVersion"))
                .secret("Serial number", Json.text(c, "boardSerial"))
                .addTo(groups, "Motherboard");
        new Fields()
                .add("Vendor", Json.text(c, "biosVendor"))
                .add("Version", Json.text(c, "biosVersion"))
                .add("Release date", Json.instant(c, "biosDate").map(this::date).orElse(""))
                .add("SMBIOS version", Json.text(c, "smbios").equals(".") ? "" : Json.text(c, "smbios"))
                .secret("Serial number", Json.text(c, "biosSerial"))
                .addTo(groups, "BIOS");
        return groups;
    }

    private List<SystemGroup> processors() {
        List<SystemGroup> groups = new ArrayList<>();
        boolean hypervisor = Json.flag(Json.object(cim, "computer"), "hypervisor").orElse(false);
        for (JsonObject p : Json.objects(cim, "processors")) {
            long cores = Json.number(p, "cores");
            long logical = Json.number(p, "logical");
            long l2 = Json.number(p, "l2Kb");
            long l3 = Json.number(p, "l3Kb");
            Optional<Boolean> virtualization = Json.flag(p, "virtualization");
            new Fields()
                    .add("Manufacturer", maker(Json.text(p, "manufacturer")))
                    .add("Cores", cores > 0 ? Long.toString(cores) : "")
                    .add("Logical processors", logical > 0 ? Long.toString(logical) : "")
                    .add("Base speed", Json.number(p, "maxMhz") > 0 ? SystemUnits.megahertz(Json.number(p, "maxMhz")) : "")
                    .add("L2 cache", l2 > 0 ? SystemUnits.bytes(l2 * 1024) : "")
                    .add("L3 cache", l3 > 0 ? SystemUnits.bytes(l3 * 1024) : "")
                    .add("Socket", Json.text(p, "socket"))
                    .add("Virtualization", hypervisor ? "In use by Windows"
                            : virtualization.map(on -> on ? "Enabled in firmware" : "Disabled in firmware").orElse(""))
                    .add("Identifier", Json.text(p, "description"))
                    .addTo(groups, processorName(p));
        }
        if (groups.isEmpty()) {
            new Fields()
                    .add("Logical processors", Integer.toString(jvm.logicalProcessors()))
                    .add("Architecture", jvm.osArch())
                    .addTo(groups, "");
        }
        return groups;
    }

    private List<SystemGroup> memory() {
        JsonObject os = Json.object(cim, "os");
        JsonObject computer = Json.object(cim, "computer");
        List<JsonObject> modules = Json.objects(cim, "memory");
        long visible = Json.number(os, "memoryVisibleKb") * 1024;
        long free = Json.number(os, "memoryFreeKb") * 1024;
        if (visible <= 0) {
            visible = jvm.memoryTotalBytes();
            free = jvm.memoryFreeBytes();
        }
        long virtualTotal = Json.number(os, "virtualTotalKb") * 1024;
        long virtualFree = Json.number(os, "virtualFreeKb") * 1024;
        long slots = Json.number(computer, "memorySlots");
        List<SystemGroup> groups = new ArrayList<>();
        Fields overview = new Fields()
                .add("Installed", SystemUnits.bytes(installedMemory()))
                .add("Usable by Windows", visible > 0 ? SystemUnits.bytes(visible) : "")
                .add("In use", visible > 0 && free >= 0 ? SystemUnits.bytes(visible - free) + " ("
                        + SystemUnits.percent((double) (visible - free) / visible) + ")" : "")
                .add("Available", free >= 0 && visible > 0 ? SystemUnits.bytes(free) : "")
                .add("Committed", virtualTotal > 0 && virtualFree >= 0
                        ? SystemUnits.bytes(virtualTotal - virtualFree) + " of " + SystemUnits.bytes(virtualTotal) : "");
        if (!modules.isEmpty()) {
            overview.add("Slots used", slots >= modules.size() ? modules.size() + " of " + slots : Integer.toString(modules.size()));
            JsonObject first = modules.getFirst();
            overview.add("Type", memoryType(Json.number(first, "type")));
            long speed = Math.max(Json.number(first, "configuredSpeed"), Json.number(first, "speed"));
            overview.add("Speed", speed > 0 ? speed + " MT/s" : "");
        }
        overview.addTo(groups, "");
        for (JsonObject m : modules) {
            long capacity = Json.number(m, "capacity");
            long speed = Json.number(m, "speed");
            new Fields()
                    .add("Capacity", capacity > 0 ? SystemUnits.bytes(capacity) : "")
                    .add("Type", memoryType(Json.number(m, "type")))
                    .add("Speed", speed > 0 ? speed + " MT/s" : "")
                    .add("Manufacturer", Json.text(m, "manufacturer"))
                    .add("Part number", Json.text(m, "partNumber"))
                    .add("Form factor", formFactor(Json.number(m, "formFactor")))
                    .add("Bank", Json.text(m, "bank"))
                    .addTo(groups, first(Json.text(m, "slot"), Json.text(m, "bank"), "Memory module"));
        }
        return groups;
    }

    private List<SystemGroup> storage() {
        List<SystemGroup> groups = new ArrayList<>();
        List<JsonObject> physical = Json.objects(cim, "physicalDisks");
        if (!physical.isEmpty()) {
            for (JsonObject d : physical) {
                long size = Json.number(d, "size");
                new Fields()
                        .add("Type", mediaType(Json.number(d, "media")))
                        .add("Connection", busType(Json.number(d, "bus")))
                        .add("Size", size > 0 ? SystemUnits.bytes(size) : "")
                        .add("Health", health(Json.number(d, "health")))
                        .add("Firmware", Json.text(d, "firmware"))
                        .secret("Serial number", Json.text(d, "serial").replaceAll("\\.$", ""))
                        .addTo(groups, first(Json.text(d, "name"), "Disk"));
            }
        } else {
            for (JsonObject d : Json.objects(cim, "diskDrives")) {
                long size = Json.number(d, "size");
                long partitions = Json.number(d, "partitions");
                new Fields()
                        .add("Connection", Json.text(d, "bus"))
                        .add("Media", Json.text(d, "media"))
                        .add("Size", size > 0 ? SystemUnits.bytes(size) : "")
                        .add("Partitions", partitions >= 0 ? Long.toString(partitions) : "")
                        .add("Firmware", Json.text(d, "firmware"))
                        .secret("Serial number", Json.text(d, "serial").replaceAll("\\.$", ""))
                        .addTo(groups, first(Json.text(d, "name"), "Disk"));
            }
        }
        List<JsonObject> volumes = Json.objects(cim, "volumes");
        if (!volumes.isEmpty()) {
            for (JsonObject v : volumes) {
                long size = Json.number(v, "size");
                long free = Json.number(v, "free");
                DiskUsage usage = new DiskUsage(Json.text(v, "drive"), Json.text(v, "label"), "", Math.max(0, size),
                        Math.max(0, free));
                new Fields()
                        .add("Kind", driveType(Json.number(v, "type")))
                        .add("File system", Json.text(v, "fileSystem"))
                        .add("Size", size > 0 ? SystemUnits.bytes(size) : "")
                        .add("Used", size > 0 && free >= 0 ? SystemUnits.bytes(usage.usedBytes()) + " ("
                                + SystemUnits.percent(usage.usedFraction()) + ")" : "")
                        .add("Free", size > 0 && free >= 0 ? SystemUnits.bytes(free) : "")
                        .addTo(groups, usage.displayName());
            }
        } else {
            for (DiskUsage d : jvm.disks()) {
                new Fields()
                        .add("File system", d.fileSystem())
                        .add("Size", SystemUnits.bytes(d.totalBytes()))
                        .add("Used", SystemUnits.bytes(d.usedBytes()) + " (" + SystemUnits.percent(d.usedFraction()) + ")")
                        .add("Free", SystemUnits.bytes(d.freeBytes()))
                        .addTo(groups, d.displayName());
            }
        }
        return groups;
    }

    private List<SystemGroup> graphics() {
        List<SystemGroup> groups = new ArrayList<>();
        for (JsonObject v : Json.objects(cim, "video")) {
            long memory = Json.number(v, "memory");
            long width = Json.number(v, "width");
            long height = Json.number(v, "height");
            long refresh = Json.number(v, "refresh");
            String resolution = width > 0 && height > 0
                    ? width + " × " + height + (refresh > 1 ? " at " + refresh + " Hz" : "") : "";
            new Fields()
                    .add("Graphics processor", Json.text(v, "processor"))
                    .add("Video memory", memory > 0 ? SystemUnits.bytes(memory) : "")
                    .add("Resolution", resolution)
                    .add("Driver version", Json.text(v, "driverVersion"))
                    .add("Driver date", Json.instant(v, "driverDate").map(this::date).orElse(""))
                    .add("Status", "OK".equalsIgnoreCase(Json.text(v, "status")) ? "Working" : Json.text(v, "status"))
                    .addTo(groups, first(Json.text(v, "name"), "Graphics adapter"));
        }
        int index = 0;
        for (JsonObject m : Json.objects(cim, "monitors")) {
            index++;
            long year = Json.number(m, "year");
            String maker = Json.text(m, "maker");
            new Fields()
                    .add("Manufacturer code", maker)
                    .add("Made in", year > 1990 ? Long.toString(year) : "")
                    .addTo(groups, first(Json.text(m, "name"), "Display " + index));
        }
        return groups;
    }

    private List<SystemGroup> network() {
        List<JsonObject> adapters = new ArrayList<>(Json.objects(cim, "adapters"));
        if (adapters.isEmpty()) {
            return jvm.adapters();
        }
        // Connected adapters first, then by name.
        adapters.sort(Comparator.comparing((JsonObject a) -> Json.number(a, "status") != 2)
                .thenComparing(a -> Json.text(a, "name").toLowerCase(Locale.ROOT)));
        List<SystemGroup> groups = new ArrayList<>();
        for (JsonObject a : adapters) {
            long status = Json.number(a, "status");
            long speed = Json.number(a, "speed");
            List<String> addresses = Json.texts(a, "addresses");
            List<String> subnets = Json.texts(a, "subnets");
            List<String> v4 = new ArrayList<>();
            List<String> v6 = new ArrayList<>();
            for (int i = 0; i < addresses.size(); i++) {
                String address = addresses.get(i);
                String subnet = i < subnets.size() ? subnets.get(i) : "";
                boolean ipv6 = address.contains(":");
                String prefix = ipv6 ? subnet : prefixLength(subnet);
                (ipv6 ? v6 : v4).add(prefix.isEmpty() ? address : address + "/" + prefix);
            }
            boolean dhcp = Json.flag(a, "dhcp").orElse(false);
            String dhcpServer = Json.text(a, "dhcpServer");
            new Fields()
                    .add("Device", Json.text(a, "description"))
                    .add("Manufacturer", Json.text(a, "manufacturer"))
                    .add("Status", connectionStatus(status))
                    .add("Link speed", status == 2 && speed > 0 && speed < MAX_LINK_SPEED ? SystemUnits.bitRate(speed) : "")
                    .add("MAC address", Json.text(a, "mac"))
                    .add("IPv4 address", String.join(", ", v4))
                    .add("IPv6 address", String.join(", ", v6))
                    .add("Default gateway", String.join(", ", Json.texts(a, "gateways")))
                    .add("DNS servers", String.join(", ", Json.texts(a, "dns")))
                    .add("Address assigned", v4.isEmpty() && v6.isEmpty() ? ""
                            : dhcp ? "Automatically (DHCP" + (dhcpServer.isEmpty() ? "" : " from " + dhcpServer) + ")" : "Manually")
                    .add("DNS suffix", Json.text(a, "dnsSuffix"))
                    .addTo(groups, first(Json.text(a, "name"), Json.text(a, "description"), "Network adapter"));
        }
        return groups;
    }

    private List<SystemGroup> security() {
        JsonObject s = Json.object(cim, "security");
        Fields fields = new Fields();
        for (JsonObject av : Json.objects(s, "antivirus")) {
            long state = Json.number(av, "state");
            fields.add("Antivirus", Json.text(av, "name") + (state >= 0 ? " — " + antivirusState(state) : ""));
        }
        fields.add("Real-time protection", Json.flag(s, "realTimeProtection").map(ReportAssembler::onOff).orElse(""))
                .add("Virus definitions updated", Json.instant(s, "signaturesUpdated").map(this::dateTime).orElse(""));
        List<String> firewall = new ArrayList<>();
        for (JsonObject profile : Json.objects(s, "firewall")) {
            Optional<Boolean> on = Json.flag(profile, "enabled");
            if (on.isPresent()) {
                firewall.add(Json.text(profile, "name") + " " + (on.get() ? "on" : "off"));
            }
        }
        fields.add("Firewall", String.join(" · ", firewall))
                .add("User Account Control", Json.flag(s, "uac").map(ReportAssembler::onOff).orElse(""))
                .add("Secure Boot", Json.flag(s, "secureBoot").map(ReportAssembler::onOff)
                        .orElse(Json.object(cim, "security").has("secureBoot") ? "Not supported" : ""));
        return List.of(fields.group(""));
    }

    private List<SystemGroup> power() {
        List<SystemGroup> groups = new ArrayList<>();
        for (JsonObject b : Json.objects(cim, "batteries")) {
            long charge = Json.number(b, "charge");
            long minutes = Json.number(b, "minutesLeft");
            long status = Json.number(b, "status");
            boolean discharging = status == 1 || status == 4 || status == 5;
            new Fields()
                    .add("Charge", charge >= 0 ? charge + " %" : "")
                    .add("Status", batteryStatus(status))
                    .add("Time left", discharging && minutes > 0 && minutes < MAX_MINUTES_LEFT
                            ? SystemUnits.duration(Duration.ofMinutes(minutes)) : "")
                    .add("Chemistry", chemistry(Json.number(b, "chemistry")))
                    .addTo(groups, first(Json.text(b, "name"), "Battery"));
        }
        new Fields().add("Power plan", Json.text(cim, "powerPlan")).addTo(groups, groups.isEmpty() ? "" : "Power");
        return groups;
    }

    // Words -------------------------------------------------------------------------------------

    private String date(Instant at) {
        return SystemUnits.date(at, zone);
    }

    private String dateTime(Instant at) {
        return SystemUnits.dateTime(at, zone);
    }

    private static String first(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.strip();
            }
        }
        return "";
    }

    /** "Microsoft Windows 11 Pro" → "Windows 11 Pro". */
    static String windowsName(String caption) {
        return caption.replaceFirst("^Microsoft\\s+", "").strip();
    }

    private static String osVersion(JsonObject os) {
        String display = Json.text(os, "displayVersion");
        String build = build(os);
        if (display.isEmpty()) {
            return build.isEmpty() ? "" : "Build " + build;
        }
        return build.isEmpty() ? display : display + " (build " + build + ")";
    }

    private static String build(JsonObject os) {
        String build = Json.text(os, "build");
        long ubr = Json.number(os, "ubr");
        return build.isEmpty() ? "" : ubr >= 0 ? build + "." + ubr : build;
    }

    /** "Dell Inc." + "XPS 15 9530" → "Dell Inc. XPS 15 9530"; a model that already names the maker stays as it is. */
    private static String model(JsonObject computer) {
        String maker = Json.text(computer, "manufacturer");
        String model = Json.text(computer, "model");
        if (model.isEmpty()) {
            return maker;
        }
        String firstWord = maker.split("[\\s,.]+")[0];
        return maker.isEmpty() || model.toLowerCase(Locale.ROOT).startsWith(firstWord.toLowerCase(Locale.ROOT))
                ? model : maker + " " + model;
    }

    private static String processorName(JsonObject processor) {
        return first(Json.text(processor, "name"), Json.text(processor, "description"), "Processor");
    }

    private static String maker(String vendorId) {
        return switch (vendorId) {
            case "GenuineIntel" -> "Intel";
            case "AuthenticAMD" -> "AMD";
            default -> vendorId;
        };
    }

    private static String firmware(String type) {
        return switch (type.toUpperCase(Locale.ROOT)) {
            case "UEFI" -> "UEFI";
            case "LEGACY" -> "Legacy BIOS";
            default -> type;
        };
    }

    static String pcSystemType(long code) {
        return switch ((int) code) {
            case 1 -> "Desktop";
            case 2 -> "Laptop";
            case 3 -> "Workstation";
            case 4, 5, 7 -> "Server";
            case 6 -> "Appliance";
            case 8 -> "Tablet";
            default -> "";
        };
    }

    static String memoryType(long code) {
        return switch ((int) code) {
            case 20 -> "DDR";
            case 21 -> "DDR2";
            case 24 -> "DDR3";
            case 26 -> "DDR4";
            case 27 -> "LPDDR";
            case 28 -> "LPDDR2";
            case 29 -> "LPDDR3";
            case 30 -> "LPDDR4";
            case 34 -> "DDR5";
            case 35 -> "LPDDR5";
            default -> "";
        };
    }

    private static String formFactor(long code) {
        return switch ((int) code) {
            case 8 -> "DIMM";
            case 12 -> "SODIMM";
            case 13 -> "SRIMM";
            default -> "";
        };
    }

    static String mediaType(long code) {
        return switch ((int) code) {
            case 3 -> "Hard disk (HDD)";
            case 4 -> "Solid-state drive (SSD)";
            case 5 -> "Storage-class memory";
            default -> "";
        };
    }

    static String busType(long code) {
        return switch ((int) code) {
            case 1 -> "SCSI";
            case 2 -> "ATAPI";
            case 3 -> "ATA";
            case 4 -> "FireWire";
            case 6 -> "Fibre Channel";
            case 7 -> "USB";
            case 8 -> "RAID controller";
            case 9 -> "iSCSI";
            case 10 -> "SAS";
            case 11 -> "SATA";
            case 12 -> "SD card";
            case 13 -> "MMC";
            case 15 -> "Virtual disk file";
            case 16 -> "Storage Spaces";
            case 17 -> "NVMe";
            default -> "";
        };
    }

    private static String health(long code) {
        return switch ((int) code) {
            case 0 -> "Healthy";
            case 1 -> "Warning";
            case 2 -> "Unhealthy";
            default -> "";
        };
    }

    static String driveType(long code) {
        return switch ((int) code) {
            case 2 -> "Removable drive";
            case 3 -> "Local disk";
            case 4 -> "Network drive";
            case 5 -> "CD/DVD drive";
            case 6 -> "RAM disk";
            default -> "";
        };
    }

    static String connectionStatus(long code) {
        return switch ((int) code) {
            case 0 -> "Disconnected";
            case 1 -> "Connecting";
            case 2 -> "Connected";
            case 3 -> "Disconnecting";
            case 4 -> "Hardware not present";
            case 5 -> "Disabled";
            case 6 -> "Hardware problem";
            case 7 -> "Cable unplugged or not connected";
            case 8 -> "Authenticating";
            case 9 -> "Authenticated";
            case 10 -> "Authentication failed";
            case 11 -> "Invalid address";
            case 12 -> "Credentials required";
            default -> "";
        };
    }

    /** 255.255.255.0 → "24"; anything else (already a prefix, or unreadable) as it is. */
    static String prefixLength(String mask) {
        String[] parts = mask.split("\\.");
        if (parts.length != 4) {
            return mask;
        }
        int bits = 0;
        try {
            for (String part : parts) {
                bits += Integer.bitCount(Integer.parseInt(part) & 0xFF);
            }
        } catch (NumberFormatException e) {
            return mask;
        }
        return Integer.toString(bits);
    }

    /** Security Center's productState: bits 12-15 say on/off, bits 4-7 whether definitions are current. */
    static String antivirusState(long state) {
        long running = (state >> 12) & 0xF;
        boolean current = ((state >> 4) & 0xF) == 0;
        String on = switch ((int) running) {
            case 1 -> "on";
            case 2 -> "snoozed";
            case 3 -> "expired";
            default -> "off";
        };
        return on + (running == 1 ? current ? ", up to date" : ", out of date" : "");
    }

    static String batteryStatus(long code) {
        return switch ((int) code) {
            case 1 -> "On battery";
            case 2 -> "Plugged in";
            case 3 -> "Fully charged";
            case 4 -> "Low";
            case 5 -> "Critical";
            case 6, 7, 8, 9 -> "Charging";
            case 11 -> "Partially charged";
            default -> "";
        };
    }

    private static String chemistry(long code) {
        return switch ((int) code) {
            case 3 -> "Lead acid";
            case 4 -> "Nickel cadmium";
            case 5 -> "Nickel metal hydride";
            case 6 -> "Lithium-ion";
            case 7 -> "Zinc air";
            case 8 -> "Lithium polymer";
            default -> "";
        };
    }

    private static String onOff(boolean on) {
        return on ? "On" : "Off";
    }
}
