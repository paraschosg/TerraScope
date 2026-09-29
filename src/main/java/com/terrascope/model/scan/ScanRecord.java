package com.terrascope.model.scan;

import java.time.Duration;
import java.time.Instant;

/** One line of the scan history. The full result is loaded separately. */
public record ScanRecord(
        long id,
        String jobId,
        Instant startedAt,
        Duration duration,
        String targets,
        String profileName,
        ScanEngineKind engine,
        ScanState state,
        int hostsUp,
        int openPorts,
        int findings) {
}
