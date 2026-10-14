package com.terrascope.model.ids;

import java.util.List;
import java.util.Objects;

/**
 * A file of detection rules: TerraScope's own, or one the user imported (for example Emerging
 * Threats Open).
 *
 * @param id       stable identity; "builtin" for TerraScope's rules
 * @param name     what the user sees, e.g. "TerraScope rules" or the file name
 * @param builtIn  true for TerraScope's own rules (cannot be removed)
 * @param enabled  whether its rules are used
 * @param rules    rules TerraScope can run
 * @param skipped  rules it cannot run faithfully, with why (the first {@link #SKIPPED_SHOWN})
 * @param skippedCount every rule it skipped
 */
public record RuleSet(String id, String name, boolean builtIn, boolean enabled, int rules, List<Skipped> skipped,
                      int skippedCount) {

    public static final int SKIPPED_SHOWN = 200;

    /** A rule left out: its line, its sid when it has one, and the reason. */
    public record Skipped(int line, long sid, String reason) {
        public Skipped {
            reason = Objects.requireNonNullElse(reason, "");
        }
    }

    public RuleSet {
        Objects.requireNonNull(id, "id");
        name = Objects.requireNonNullElse(name, id);
        skipped = List.copyOf(skipped);
    }

    public RuleSet withEnabled(boolean on) {
        return new RuleSet(id, name, builtIn, on, rules, skipped, skippedCount);
    }
}
