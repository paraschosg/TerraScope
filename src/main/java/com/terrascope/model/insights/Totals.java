package com.terrascope.model.insights;

/**
 * Headline numbers of an account for a period. Sizes are bytes.
 *
 * @param scans          scans started in the period
 * @param devices        devices seen in the period
 * @param newDevices     of those, first seen in the period
 * @param openPorts      open ports of those devices as of the latest scan of each
 * @param newlyOpenPorts ports first found open in the period on devices that were first seen
 *                       before it
 * @param findings       distinct findings (code, host, port) among the scans of the period
 */
public record Totals(
        long scans,
        long devices,
        long newDevices,
        long openPorts,
        long newlyOpenPorts,
        long findings,
        long captureSessions,
        long packets,
        long bytes,
        long terminalSessions,
        long terminalCommands) {

    public static Totals none() {
        return new Totals(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
