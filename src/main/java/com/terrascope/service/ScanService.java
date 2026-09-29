package com.terrascope.service;

import com.terrascope.model.Availability;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;

import java.util.List;
import java.util.Optional;

/**
 * Runs scans. Thread-safe. Publishes {@code ScanStarted}, {@code HostDiscovered} and
 * {@code ScanFinished}.
 */
public interface ScanService {

    /** Whether an engine can be used. The built-in engine always can. May block briefly the first time. */
    Availability availability(ScanEngineKind engine);

    List<ScanProfile> profiles();

    /**
     * Validates a request and describes what it would do. Sends nothing. Fast enough to call while
     * the user types (off the JavaFX thread).
     */
    ScanPlan plan(ScanRequest request) throws InvalidSpecException;

    /**
     * Starts a scan and returns at once.
     *
     * @throws InvalidSpecException when targets, ports or arguments are invalid
     * @throws ScanException        when the engine is unavailable, the user has not acknowledged
     *                              the authorised-use notice, or public targets are not confirmed
     */
    ScanJob start(ScanRequest request, ScanListener listener) throws InvalidSpecException, ScanException;

    /** The job that is running now, if any. One scan runs at a time. */
    Optional<ScanJob> running();
}
