package com.terrascope.service;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanResult;

/**
 * Live view of a scan job. Called on background threads, never concurrently for one job, in
 * order. Implementations must return quickly and hop to the JavaFX thread themselves.
 */
public interface ScanListener {

    /** At most about ten times per second. */
    default void onProgress(ScanProgress progress) {
    }

    /**
     * A host became known or more is known about it. Snapshots of the same host share the same
     * {@link Host#address()}; a later snapshot replaces the earlier one.
     */
    default void onHost(Host host) {
    }

    /** A line for the scan log: engine messages, skipped targets, warnings. */
    default void onLog(String line) {
    }

    /**
     * Always the last call, exactly once, for every outcome. Check {@link ScanResult#state()}:
     * a cancelled or failed job still carries what was found.
     */
    default void onFinished(ScanResult result) {
    }
}
