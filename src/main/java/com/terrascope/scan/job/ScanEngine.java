package com.terrascope.scan.job;

import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.service.ScanException;

/** Something that can run a prepared scan. Thread-safe; runs one job at a time. */
public interface ScanEngine {

    ScanEngineKind kind();

    /** For {@code ScanResult.engineVersion}, e.g. "TerraScope 0.1.0" or "Nmap 7.99". */
    String version();

    /**
     * Runs the scan to its end on the calling thread and reports through {@code run}. Returns
     * early, without throwing, when the job was asked to stop; what was found until then has
     * been reported.
     *
     * @throws ScanException        when the scan failed; what was found until then has been reported
     * @throws InterruptedException when the thread was interrupted, which is how a job stops an engine
     */
    void run(ScanRun run) throws ScanException, InterruptedException;
}
