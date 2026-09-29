package com.terrascope.model.insights;

import java.time.Duration;

public enum Period {
    LAST_7_DAYS("Last 7 days", Duration.ofDays(7)),
    LAST_30_DAYS("Last 30 days", Duration.ofDays(30)),
    ALL_TIME("All time", null);

    private final String label;
    private final Duration length;

    Period(String label, Duration length) {
        this.label = label;
        this.length = length;
    }

    public String label() {
        return label;
    }

    /** Null for {@link #ALL_TIME}. */
    public Duration length() {
        return length;
    }
}
