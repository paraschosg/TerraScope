package com.terrascope.model.web;

import java.time.Duration;

/**
 * Progress snapshot of a running spider.
 *
 * @param fraction   0..1 estimate of the whole run; never decreases
 * @param fetched    pages fetched so far
 * @param queued     in-scope URLs still waiting to be fetched
 * @param maxPages   the page cap of the scope
 * @param findings   findings reported so far
 * @param elapsed    time since the spider started
 * @param message    one short line of what is happening now; may be empty
 */
public record SpiderProgress(
        double fraction,
        int fetched,
        int queued,
        int maxPages,
        int findings,
        Duration elapsed,
        String message) {

    public SpiderProgress {
        fraction = Math.clamp(fraction, 0.0, 1.0);
        message = message == null ? "" : message;
    }

    public static SpiderProgress starting(int maxPages) {
        return new SpiderProgress(0, 0, 0, maxPages, 0, Duration.ZERO, "");
    }
}
