package com.terrascope.service;

import com.terrascope.model.web.SpiderProgress;

import java.util.concurrent.CompletableFuture;

/** A running or finished spider. Thread-safe. */
public interface SpiderJob {

    /** Unique across runs of the app and across accounts: a random UUID. */
    String id();

    /** The latest progress snapshot. */
    SpiderProgress progress();

    boolean running();

    /**
     * Asks the spider to stop. Returns immediately; the spider halts within about a second. No
     * further request is made once stop is requested. Idempotent.
     */
    void stop();

    /** Completes when the spider has stopped, with its final progress, for every outcome. */
    CompletableFuture<SpiderProgress> result();
}
