package com.terrascope.model.insights;

/** Headline numbers of an account for a period. Sizes are bytes. */
public record Totals(
        long scans,
        long devices,
        long openPorts,
        long findings,
        long captureSessions,
        long packets,
        long bytes,
        long terminalSessions,
        long terminalCommands) {

    public static Totals none() {
        return new Totals(0, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
