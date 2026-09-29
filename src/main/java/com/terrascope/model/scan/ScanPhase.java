package com.terrascope.model.scan;

public enum ScanPhase {
    PREPARING("Preparing"),
    DISCOVERING("Finding hosts"),
    SCANNING_PORTS("Scanning ports"),
    DETECTING_SERVICES("Identifying services"),
    FINISHING("Finishing");

    private final String label;

    ScanPhase(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
