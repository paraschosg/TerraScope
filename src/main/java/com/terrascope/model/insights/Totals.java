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
 * @param wifiSurveys    recorded Wi-Fi surveys taken in the period
 * @param wifiNetworks   distinct Wi-Fi networks heard in those surveys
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
        long terminalCommands,
        long wifiSurveys,
        long wifiNetworks) {

    /** Without Wi-Fi surveys. */
    public Totals(long scans, long devices, long newDevices, long openPorts, long newlyOpenPorts, long findings,
                  long captureSessions, long packets, long bytes, long terminalSessions, long terminalCommands) {
        this(scans, devices, newDevices, openPorts, newlyOpenPorts, findings, captureSessions, packets, bytes,
                terminalSessions, terminalCommands, 0, 0);
    }

    public static Totals none() {
        return new Totals(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
