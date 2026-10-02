package com.terrascope.data;

import java.time.Instant;

/**
 * How instants are stored: nanoseconds since the epoch in one INTEGER column, so that they sort
 * and compare in SQL and come back exactly as they were written. Covers the years 1678 to 2261;
 * instants outside that range are stored as the nearest end of it.
 */
public final class EpochNanos {

    private static final long NANOS_PER_SECOND = 1_000_000_000L;
    private static final long FIRST_SECOND = Math.floorDiv(Long.MIN_VALUE, NANOS_PER_SECOND);
    private static final long LAST_SECOND = Math.floorDiv(Long.MAX_VALUE, NANOS_PER_SECOND);

    private EpochNanos() {
    }

    public static long of(Instant instant) {
        long second = instant.getEpochSecond();
        if (second <= FIRST_SECOND) {
            return Long.MIN_VALUE;
        }
        if (second >= LAST_SECOND) {
            return Long.MAX_VALUE;
        }
        return second * NANOS_PER_SECOND + instant.getNano();
    }

    /** Null stays null, for columns that may be empty. */
    public static Long ofNullable(Instant instant) {
        return instant == null ? null : of(instant);
    }

    public static Instant toInstant(long nanos) {
        return Instant.ofEpochSecond(Math.floorDiv(nanos, NANOS_PER_SECOND), Math.floorMod(nanos, NANOS_PER_SECOND));
    }
}
