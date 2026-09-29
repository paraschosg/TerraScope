package com.terrascope.model.account;

/** Reading of the password meter. Only FAIR and STRONG passwords are accepted. */
public enum PasswordStrength {
    TOO_SHORT("Too short"), WEAK("Weak"), FAIR("Fair"), STRONG("Strong");

    private final String label;

    PasswordStrength(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean accepted() {
        return this == FAIR || this == STRONG;
    }
}
