package com.terrascope.model.scan;

import java.time.Duration;
import java.util.List;

/**
 * What a request would do, computed before anything is sent.
 *
 * @param hostCount         addresses the targets expand to
 * @param portCount         ports per host
 * @param publicTargets     targets outside private, loopback and link-local address space; a scan
 *                          that has any needs {@link ScanRequest#publicTargetsConfirmed()}
 * @param estimatedDuration rough upper estimate, or null when it cannot be estimated
 * @param warnings          things the user should know ("OS detection needs administrator rights")
 * @param commandLine       for the nmap engine the exact argument list that will run; else empty
 */
public record ScanPlan(
        long hostCount,
        int portCount,
        List<String> publicTargets,
        Duration estimatedDuration,
        List<String> warnings,
        List<String> commandLine) {

    public ScanPlan {
        publicTargets = List.copyOf(publicTargets);
        warnings = List.copyOf(warnings);
        commandLine = List.copyOf(commandLine);
    }

    public long probeCount() {
        return hostCount * Math.max(1, portCount);
    }

    public boolean needsPublicConfirmation() {
        return !publicTargets.isEmpty();
    }
}
