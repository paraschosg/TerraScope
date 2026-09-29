package com.terrascope.model.scan;

import java.time.Duration;

/**
 * Progress snapshot of a running scan.
 *
 * @param fraction  0..1 of the whole job; never decreases
 * @param remaining estimate, or null when unknown
 * @param message   one short line of what is happening now; may be empty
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
