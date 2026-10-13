package com.terrascope.model.system;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Everything TerraScope could read about this computer at one moment. Read-only facts; nothing
 * of it is stored by TerraScope.
 *
 * @param takenAt    when it was read
 * @param summary    the headline facts
 * @param sections   in {@link SystemSection.Kind} order; a kind appears at most once
 * @param limitation one sentence when part of the report could not be read (for example because
 *                   Windows Management Instrumentation did not answer); empty when complete
 */
public record SystemReport(Instant takenAt, SystemSummary summary, List<SystemSection> sections, String limitation) {

    public SystemReport {
        Objects.requireNonNull(takenAt, "takenAt");
        Objects.requireNonNull(summary, "summary");
        sections = List.copyOf(Objects.requireNonNull(sections, "sections"));
        limitation = limitation == null ? "" : limitation;
    }

    public Optional<SystemSection> section(SystemSection.Kind kind) {
        return sections.stream().filter(s -> s.kind() == kind).findFirst();
    }

    public boolean complete() {
        return limitation.isEmpty();
    }

    /** Every field of every section. */
    public int fieldCount() {
        return sections.stream().mapToInt(SystemSection::fieldCount).sum();
    }
}
