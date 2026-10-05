package com.terrascope.model.web;

/**
 * Politeness and behaviour of a spider run. Defaults are deliberately gentle: a few requests a
 * second, little concurrency. Nothing here can widen the scope — that is {@link ScanScope} alone.
 *
 * @param requestsPerSecond cap on the request rate across the whole run, 0.1..50
 * @param concurrency       how many requests may be in flight at once, 1..8
 * @param respectRobots     fetch and honour {@code robots.txt} disallow rules for the spider
 */
public record SpiderOptions(double requestsPerSecond, int concurrency, boolean respectRobots) {

    public SpiderOptions {
        requestsPerSecond = Math.clamp(requestsPerSecond, 0.1, 50.0);
        concurrency = Math.clamp(concurrency, 1, 8);
    }

    public static SpiderOptions defaults() {
        return new SpiderOptions(5.0, 2, false);
    }
}
