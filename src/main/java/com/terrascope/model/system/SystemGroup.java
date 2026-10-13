package com.terrascope.model.system;

import java.util.List;
import java.util.Objects;

/**
 * Facts that belong together inside a section: one disk, one network adapter, one memory module.
 *
 * @param heading what the group is, e.g. "Samsung SSD 980 PRO 1TB"; empty for the one unnamed
 *                group of a section
 * @param fields  in reading order
 */
public record SystemGroup(String heading, List<SystemField> fields) {

    public SystemGroup {
        heading = heading == null ? "" : heading;
        fields = List.copyOf(Objects.requireNonNull(fields, "fields"));
    }
}
