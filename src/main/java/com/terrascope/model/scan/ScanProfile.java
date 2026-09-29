package com.terrascope.model.scan;

import java.util.List;

/**
 * A named starting point for a scan.
 *
 * @param ports port specification ("top100", "top1000", "1-65535", "22,80,443"); empty when the
 *              profile does not scan ports
 */
public record ScanProfile(
        String id,
        String name,
        String description,
        boolean discoverHosts,
        boolean scanPorts,
        String ports,
        boolean detectServices,
        boolean detectOs) {

    public static final String PING_SWEEP = "ping-sweep";
    public static final String QUICK = "quick";
    public static final String STANDARD = "standard";
    public static final String DEEP = "deep";
    public static final String CUSTOM = "custom";

    private static final List<ScanProfile> BUILT_IN = List.of(
            new ScanProfile(PING_SWEEP, "Ping sweep", "Find which hosts are up. No ports are scanned.",
                    true, false, "", false, false),
            new ScanProfile(QUICK, "Quick", "The 100 most common ports on every host that is up.",
                    true, true, "top100", false, false),
            new ScanProfile(STANDARD, "Standard", "The 1,000 most common ports, and what runs on them.",
                    true, true, "top1000", true, false),
            new ScanProfile(DEEP, "Deep", "Every port, services and an operating-system guess. Slow.",
                    true, true, "1-65535", true, true),
            new ScanProfile(CUSTOM, "Custom", "Choose everything yourself.",
                    true, true, "top1000", true, false));

    public static List<ScanProfile> builtIn() {
        return BUILT_IN;
    }

    public static ScanProfile byId(String id) {
        return BUILT_IN.stream().filter(profile -> profile.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown profile: " + id));
    }
}
