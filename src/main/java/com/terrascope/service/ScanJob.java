package com.terrascope.service;

import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;

import java.util.concurrent.CompletableFuture;

/** A running or finished scan. Thread-safe. */
public interface ScanJob {

    /** Unique across runs of the app and across accounts: a random UUID. */
    String id();

    ScanRequest request();

    ScanState state();

    /** The latest progress snapshot. */
    ScanProgress progress();

    /** Asks the job to stop. Returns immediately; the job finishes as CANCELLED shortly after. Idempotent. */
    void cancel();

    /** Completes normally for every outcome, with the same result the listener receives. */
    CompletableFuture<ScanResult> result();
}
