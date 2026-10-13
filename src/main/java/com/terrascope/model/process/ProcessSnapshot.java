package com.terrascope.model.process;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Every process and the whole computer's performance at one moment, with what the analysis found.
 *
 * @param at          when it was taken
 * @param performance the whole computer
 * @param processes   every process TerraScope can see, by pid
 * @param findings    warnings first, then information
 */
public record ProcessSnapshot(Instant at, PerformanceSample performance, List<ProcessInfo> processes,
                              List<ProcessFinding> findings) {

    public ProcessSnapshot {
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(performance, "performance");
        processes = List.copyOf(processes);
        findings = List.copyOf(findings);
    }

    public Optional<ProcessInfo> process(String key) {
        return processes.stream().filter(p -> p.key().equals(key)).findFirst();
    }

    public Optional<ProcessInfo> process(long pid) {
        return processes.stream().filter(p -> p.pid() == pid).findFirst();
    }
}
