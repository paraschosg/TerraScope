package com.terrascope.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class RateLimiterTest {

    @Test
    void spacesOutAcquisitionsToTheConfiguredRate() {
        RateLimiter limiter = new RateLimiter(20); // 20/s => 50 ms apart
        long start = System.nanoTime();
        for (int i = 0; i < 6; i++) {
            assertTrue(limiter.acquire());
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        // six permits means five gaps of ~50 ms; allow slack for scheduling
        assertTrue(elapsedMs >= 180, "rate limiter should enforce a minimum spacing, was " + elapsedMs + "ms");
    }
}
