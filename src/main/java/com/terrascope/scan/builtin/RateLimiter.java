package com.terrascope.scan.builtin;

import java.util.function.LongSupplier;

/**
 * Lets at most a given number of callers pass per second, evenly spread: permits become available
 * in slices of ten milliseconds, and no more than one slice's worth (at least one permit) is ever
 * saved up, so a pause is not followed by a burst. Thread-safe; callers wait their turn.
 */
public final class RateLimiter {

    /** Waits until a moment of the clock given to the limiter. */
    @FunctionalInterface
    public interface Sleeper {

        void sleepNanos(long nanos) throws InterruptedException;
    }

    private static final long SLICE_NANOS = 10_000_000L;
    private static final long SHORTEST_WAIT_NANOS = 100_000L;

    private final boolean unlimited;
    private final double permitsPerSlice;
    private final double mostSaved;
    private final LongSupplier nanoClock;
    private final Sleeper sleeper;
    private long sliceStart;
    private double available;

    /** @param permitsPerSecond 0 or less for no limit */
    public RateLimiter(int permitsPerSecond) {
        this(permitsPerSecond, System::nanoTime, RateLimiter::sleep);
    }

    /** @param nanoClock monotonic time in nanoseconds; {@code sleeper} must wait on the same clock */
    public RateLimiter(int permitsPerSecond, LongSupplier nanoClock, Sleeper sleeper) {
        this.unlimited = permitsPerSecond <= 0;
        this.permitsPerSlice = permitsPerSecond / 100.0;
        this.mostSaved = Math.max(1.0, permitsPerSlice);
        this.nanoClock = nanoClock;
        this.sleeper = sleeper;
        this.sliceStart = nanoClock.getAsLong();
        this.available = mostSaved;
    }

    /** Returns when the caller may go ahead. */
    public void acquire() throws InterruptedException {
        if (unlimited) {
            return;
        }
        while (true) {
            long wait = takeOrWaitNanos();
            if (wait == 0) {
                return;
            }
            sleeper.sleepNanos(wait);
        }
    }

    private synchronized long takeOrWaitNanos() {
        long elapsedSlices = (nanoClock.getAsLong() - sliceStart) / SLICE_NANOS;
        if (elapsedSlices > 0) {
            sliceStart += elapsedSlices * SLICE_NANOS;
            available = Math.min(mostSaved, available + elapsedSlices * permitsPerSlice);
        }
        if (available >= 1.0) {
            available -= 1.0;
            return 0;
        }
        return Math.max(SHORTEST_WAIT_NANOS, (long) ((1.0 - available) / permitsPerSlice * SLICE_NANOS));
    }

    private static void sleep(long nanos) throws InterruptedException {
        Thread.sleep(nanos / 1_000_000, (int) (nanos % 1_000_000));
    }
}
