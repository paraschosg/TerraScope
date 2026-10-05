package com.terrascope.model.web;

/**
 * How sure a passive check is that its finding is real, ordered from least to most. A passive
 * check reads what the server sent; it never confirms a weakness by attacking, so confidence is
 * honest about that.
 */
public enum Confidence {
    LOW("Low"), MEDIUM("Medium"), HIGH("High");

    private final String label;

    Confidence(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
