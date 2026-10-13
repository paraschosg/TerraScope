package com.terrascope.system;

import com.terrascope.model.system.SystemField;
import com.terrascope.model.system.SystemGroup;

import java.util.ArrayList;
import java.util.List;

/** Collects the fields of one group, leaving out values that are missing. */
final class Fields {

    private final List<SystemField> fields = new ArrayList<>();

    Fields add(String label, String value) {
        if (value != null && !value.isBlank()) {
            fields.add(SystemField.of(label, value.strip()));
        }
        return this;
    }

    /** A machine identifier the screen hides until asked. */
    Fields secret(String label, String value) {
        if (value != null && !value.isBlank()) {
            fields.add(SystemField.secret(label, value.strip()));
        }
        return this;
    }

    boolean isEmpty() {
        return fields.isEmpty();
    }

    SystemGroup group(String heading) {
        return new SystemGroup(heading, fields);
    }

    /** Adds the group to {@code groups} unless it has no fields. */
    void addTo(List<SystemGroup> groups, String heading) {
        if (!fields.isEmpty()) {
            groups.add(group(heading));
        }
    }
}
