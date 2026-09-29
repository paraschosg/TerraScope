package com.terrascope.model.scan;

import java.util.Locale;

/**
 * State of a port. The first three are what a connect scan decides by itself; the others exist so
 * that nmap results map one to one.
 */
public enum PortState {
    /** The handshake completed. */
    OPEN("open"),
    /** The target refused the connection. */
    CLOSED("closed"),
    /** No answer within the timeout, or an unreachable message came back. */
    FILTERED("filtered"),
    UNFILTERED("unfiltered"),
    OPEN_FILTERED("open|filtered"),
    CLOSED_FILTERED("closed|filtered"),
    /** The probe could not be performed (local problem, cancelled). Says nothing about the target. */
    UNKNOWN("unknown");

    private final String label;

    PortState(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static PortState fromNmap(String text) {
        if (text == null) {
            return UNKNOWN;
        }
        String wanted = text.toLowerCase(Locale.ROOT);
        for (PortState state : values()) {
            if (state.label.equals(wanted)) {
                return state;
            }
        }
        return UNKNOWN;
    }
}
