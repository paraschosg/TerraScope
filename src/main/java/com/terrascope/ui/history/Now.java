package com.terrascope.ui.history;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;

/**
 * The clock the screens of this module read "now" from ("3 min ago", "seen now"). The system
 * clock, except in snapshot shots and tests, which run on sample time. A stand-in until
 * {@code UiContext} carries the shell's clock (see the integration requests). Thread-safe.
 */
public final class Now {

    private static volatile Clock clock = Clock.systemDefaultZone();

    private Now() {
    }

    public static Instant instant() {
        return clock.instant();
    }

    public static ZoneId zone() {
        return clock.getZone();
    }

    /** For shots and tests: read time from {@code value}. */
    public static void use(Clock value) {
        clock = Objects.requireNonNull(value);
    }

    public static void reset() {
        clock = Clock.systemDefaultZone();
    }
}
