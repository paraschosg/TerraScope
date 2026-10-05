package com.terrascope.web;

/**
 * A simple steady-rate limiter: {@link #acquire()} blocks so that permits are handed out no faster
 * than the configured requests per second, across all caller threads. Keeps the spider polite.
 */
final class RateLimiter {

    private final long intervalNanos;
    private long nextAllowed;

    RateLimiter(double requestsPerSecond) {
        double rps = requestsPerSecond <= 0 ? 1 : requestsPerSecond;
        this.intervalNanos = (long) (1_000_000_000L / rps);
        this.nextAllowed = System.nanoTime();
    }

    /** Blocks until the next request is allowed. Returns false if interrupted. */
    boolean acquire() {
        long waitNanos;
        synchronized (this) {
            long now = System.nanoTime();
            if (now < nextAllowed) {
                waitNanos = nextAllowed - now;
                nextAllowed += intervalNanos;
            } else {
                nextAllowed = now + intervalNanos;
                waitNanos = 0;
            }
        }
        if (waitNanos > 0) {
            try {
                Thread.sleep(waitNanos / 1_000_000L, (int) (waitNanos % 1_000_000L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }
}
