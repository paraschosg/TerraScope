package com.terrascope.model.scan;

public enum ScanEngineKind {
    /** TerraScope's own engine: connect scans, banner reading. Needs nothing installed. */
    BUILT_IN("Built-in"),
    /** Drives the nmap installed on this computer. */
    NMAP("Nmap");

    private final String label;

    ScanEngineKind(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
