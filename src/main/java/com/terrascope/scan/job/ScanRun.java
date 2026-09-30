package com.terrascope.scan.job;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanPhase;

/**
 * What an engine sees of the job it runs: what to scan, whether to stop, and where to report.
 * Thread-safe; engines report from many threads. Reports reach the listener in the order they
 * were made, progress at most about ten times per second.
 */
public interface ScanRun {

    String jobId();

    PreparedScan scan();

    /** True once the job was asked to stop. */
    boolean cancelled();

    /**
     * Registers what ends the engine's work in progress: closing sockets, ending a process. Runs
     * at most once, on another thread, when the job is asked to stop; runs at once when that
     * already happened.
     */
    void onCancel(Runnable action);

    /**
     * Enters a phase.
     *
     * @param fromFraction where the phase starts on the 0..1 scale of the whole job
     * @param toFraction   where it ends
     * @param probesTotal  probes of the phase; 0 when the engine only knows a fraction
     * @param message      one short line of what happens now; may be empty
     */
    void enter(ScanPhase phase, double fromFraction, double toFraction, long probesTotal, String message);

    /** More probes of the current phase finished. */
    void probesDone(long count);

    /** The current phase is this far, 0..1. For engines that do not count probes. */
    void advanceTo(double phaseFraction);

    /** Addresses the job has examined so far. */
    void examined(long addresses);

    /**
     * A host became known or more is known about it. The first snapshot of a host that is up
     * also announces it on the event bus.
     */
    void host(Host snapshot);

    /** A line for the scan log. */
    void log(String line);

    /** Something that limits how far the result can be trusted, in words for the user. */
    void warning(String message);
}
