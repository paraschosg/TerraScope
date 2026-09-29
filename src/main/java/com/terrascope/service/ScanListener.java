package com.terrascope.service;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanResult;

/**
 * Live view of a scan job. Called on background threads, never concurrently for one job, in
 * order. Implementations must return quickly and hop to the JavaFX thread themselves. No method
 * is called before {@code ScanService.start} has returned the job.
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

    /** Something that limits how far the result can be trusted, in words for the user. Also sent to {@link #onLog}. */
    default void onWarning(String message) {
    }

    /**
     * The job failed. Called once, immediately before {@link #onFinished}, only when the result's
     * state is FAILED. The kind is NEEDS_ADMINISTRATOR when an option needs rights this user does
     * not have, otherwise ENGINE_UNAVAILABLE or ENGINE_FAILED. {@code ScanResult.error()} equals
     * the problem's message.
     */
    default void onFailed(ScanException problem) {
    }

    /**
     * Always the last call, exactly once, for every outcome. Check {@link ScanResult#state()}:
     * a cancelled or failed job still carries what was found.
     */
    default void onFinished(ScanResult result) {
    }
}
