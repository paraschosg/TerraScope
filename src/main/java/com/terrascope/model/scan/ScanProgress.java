package com.terrascope.model.scan;

import java.time.Duration;

/**
 * Progress snapshot of a running scan.
 *
 * @param fraction    0..1 of the whole job; never decreases
 * @param probesDone  probes finished in the current phase: addresses while DISCOVERING, host and
 *                    port pairs while SCANNING_PORTS, open ports while DETECTING_SERVICES; 0 in
 *                    other phases
 * @param probesTotal probes of the current phase; 0 when unknown (the nmap engine reports only a
 *                    percentage)
 * @param hostsTotal  addresses the targets expand to, equal to {@link ScanPlan#hostCount()}
 * @param remaining   estimate, or null when unknown
 * @param message     one short line of what is happening now; may be empty
 */
public record ScanProgress(
        ScanPhase phase,
        double fraction,
        long probesDone,
        long probesTotal,
        int hostsUp,
        long hostsTotal,
        int openPorts,
        Duration elapsed,
        Duration remaining,
        String message) {

    public ScanProgress {
        fraction = Math.clamp(fraction, 0.0, 1.0);
        message = message == null ? "" : message;
    }

    public static ScanProgress starting() {
        return new ScanProgress(ScanPhase.PREPARING, 0, 0, 0, 0, 0, 0, Duration.ZERO, null, "");
    }
}
