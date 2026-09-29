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
 * {@code ScanFinished}. The running job is cancelled when the user signs out.
 */
public interface ScanService {

    /** Whether an engine can be used. The built-in engine always can. May block briefly the first time. */
    Availability availability(ScanEngineKind engine);

    List<ScanProfile> profiles();

    /**
     * Validates a request and describes what it would do. Sends nothing to a target. Host names
     * among the targets are looked up with the system resolver (answers cached, at most two
     * seconds per call) so that {@link ScanPlan#publicTargets()} covers them; a name without an
     * answer is an {@code InvalidSpecException(TARGETS)} at the position of the name. Without host
     * names it does not block. Call off the JavaFX thread.
     */
    ScanPlan plan(ScanRequest request) throws InvalidSpecException;

    /**
     * Starts a scan and returns as soon as the job exists. Validates like {@link #plan}, so it may
     * block up to two seconds when a host name is not cached; the job scans the addresses that
     * lookup returned.
     *
     * @throws InvalidSpecException when targets, ports or arguments are invalid
     * @throws ScanException        ENGINE_UNAVAILABLE; NOT_ACKNOWLEDGED when the user has not
     *                              acknowledged the authorised-use notice;
     *                              PUBLIC_TARGETS_NOT_CONFIRMED; ALREADY_RUNNING when another job
     *                              is running (that job is not affected)
     */
    ScanJob start(ScanRequest request, ScanListener listener) throws InvalidSpecException, ScanException;

    /** The job that is running now, if any. One scan runs at a time. */
    Optional<ScanJob> running();
}
