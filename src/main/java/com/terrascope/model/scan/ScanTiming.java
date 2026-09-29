package com.terrascope.model.scan;

/** How hard a scan pushes. Engines translate this to concurrency, rate and timeouts. */
public enum ScanTiming {
    POLITE("Polite", "Slow and gentle. Best for home networks and fragile devices."),
    NORMAL("Normal", "Balanced speed and load."),
    FAST("Fast", "Quick, noisier, may miss slow hosts.");

    private final String label;
    private final String description;

    ScanTiming(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }
}
