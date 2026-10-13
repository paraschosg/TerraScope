package com.terrascope.model.system;

import java.util.Objects;

/**
 * One fact about this computer, e.g. "Cores" = "8".
 *
 * @param label     what the value is, in words
 * @param value     the value as a user reads it, units included; never blank
 * @param sensitive true for identifiers that single out this machine (serial numbers, the system
 *                  UUID, the Windows product id): the screen hides them until asked
 */
public record SystemField(String label, String value, boolean sensitive) {

    public SystemField {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(value, "value");
    }

    public static SystemField of(String label, String value) {
        return new SystemField(label, value, false);
    }

    public static SystemField secret(String label, String value) {
        return new SystemField(label, value, true);
    }
}
