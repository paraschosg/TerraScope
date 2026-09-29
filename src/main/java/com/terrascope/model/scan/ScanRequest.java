package com.terrascope.model.scan;

import java.util.List;

/**
 * Everything needed to run a scan.
 *
 * @param targets                 target specification as typed: addresses, names, CIDR blocks,
 *                                ranges, comma separated ("192.168.1.0/24, 10.0.0.5-20, printer.lan")
 * @param ports                   port specification; ignored when {@code scanPorts} is false
 * @param profileId               the profile this request started from (see {@link ScanProfile})
 * @param extraNmapArguments      additional nmap options, one list element per argument; only
 *                                used by the nmap engine and only after passing its allow-list
 * @param publicTargetsConfirmed  the user confirmed scanning targets outside private address space
 */
public record ScanRequest(
        String targets,
        String ports,
        String profileId,
        ScanEngineKind engine,
        boolean discoverHosts,
        boolean scanPorts,
        boolean detectServices,
        boolean detectOs,
        ScanTiming timing,
        List<String> extraNmapArguments,
        boolean publicTargetsConfirmed) {

    public ScanRequest {
        targets = targets == null ? "" : targets.trim();
        ports = ports == null ? "" : ports.trim();
        extraNmapArguments = extraNmapArguments == null ? List.of() : List.copyOf(extraNmapArguments);
    }

    public static ScanRequest of(ScanProfile profile, String targets, ScanEngineKind engine, ScanTiming timing) {
        return new ScanRequest(targets, profile.ports(), profile.id(), engine, profile.discoverHosts(),
                profile.scanPorts(), profile.detectServices(), profile.detectOs(), timing, List.of(), false);
    }

    public ScanRequest withPublicTargetsConfirmed() {
        return new ScanRequest(targets, ports, profileId, engine, discoverHosts, scanPorts, detectServices,
                detectOs, timing, extraNmapArguments, true);
    }
}
