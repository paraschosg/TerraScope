package com.terrascope.model.system;

import java.util.List;
import java.util.Objects;

/**
 * One part of the system report, e.g. "Processor" or "Network adapters".
 *
 * @param kind   which part
 * @param groups in reading order; never empty in a report (sections without facts are left out)
 */
public record SystemSection(Kind kind, List<SystemGroup> groups) {

    /** The parts of a report, in the order the screen lists them. */
    public enum Kind {
        OPERATING_SYSTEM("Operating system"),
        COMPUTER("Computer"),
        PROCESSOR("Processor"),
        MEMORY("Memory"),
        STORAGE("Storage"),
        GRAPHICS("Graphics"),
        NETWORK("Network adapters"),
        SECURITY("Security"),
        POWER("Battery & power"),
        RUNTIME("TerraScope & Java");

        private final String title;

        Kind(String title) {
            this.title = title;
        }

        public String title() {
            return title;
        }
    }

    public SystemSection {
        Objects.requireNonNull(kind, "kind");
        groups = List.copyOf(Objects.requireNonNull(groups, "groups"));
    }

    public String title() {
        return kind.title();
    }

    /** Every field of every group. */
    public int fieldCount() {
        return groups.stream().mapToInt(g -> g.fields().size()).sum();
    }
}
