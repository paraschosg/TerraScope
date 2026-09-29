package com.terrascope.model.scan;

/** Ordered from least to most serious. */
public enum Severity {
    INFO("Info"), LOW("Low"), MEDIUM("Medium"), HIGH("High");

    private final String label;

    Severity(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
