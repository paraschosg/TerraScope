package com.terrascope.model.scan;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * The outcome of a scan job. A cancelled or failed job still carries what was found until then.
 *
 * @param hosts         hosts that are up (and, for list-style scans, the ones reported down), by address
 * @param hostsScanned  addresses the job examined
 * @param engineVersion e.g. "TerraScope 0.1.0" or "Nmap 7.98"
 * @param error         what went wrong when {@code state} is FAILED, else null
 */
public record ScanResult(
        String jobId,
        ScanRequest request,
        ScanState state,
        Instant startedAt,
        Instant finishedAt,
        List<Host> hosts,
        List<Finding> findings,
        long hostsScanned,
        String engineVersion,
        String error) {

    public ScanResult {
        hosts = List.copyOf(hosts);
        findings = List.copyOf(findings);
    }

    public Duration duration() {
        return Duration.between(startedAt, finishedAt);
    }

    public int hostsUp() {
        return (int) hosts.stream().filter(host -> host.status() == Host.Status.UP).count();
    }

    public int openPorts() {
        return hosts.stream().mapToInt(Host::openPortCount).sum();
    }
}
