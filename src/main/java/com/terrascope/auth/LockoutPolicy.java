package com.terrascope.auth;

import java.time.Duration;

/**
 * When repeated wrong passwords lock an account, and for how long.
 *
 * @param failuresBeforeLockout consecutive wrong passwords that lock the account
 * @param firstLockout          how long the first lock-out lasts; each further one lasts twice as
 *                              long as the one before
 * @param longestLockout        no lock-out lasts longer than this
 */
public record LockoutPolicy(int failuresBeforeLockout, Duration firstLockout, Duration longestLockout) {

    public LockoutPolicy {
        if (failuresBeforeLockout < 1 || firstLockout.isNegative() || firstLockout.isZero()
                || longestLockout.compareTo(firstLockout) < 0) {
            throw new IllegalArgumentException("Unusable lock-out policy");
        }
    }

    /** Five wrong passwords lock for 5 minutes, then 10, 20, 40 and from then on 60. */
    public static LockoutPolicy standard() {
        return new LockoutPolicy(5, Duration.ofMinutes(5), Duration.ofHours(1));
    }

    /**
     * @param lockout which lock-out since the last successful sign-in this is, counting from 1
     */
    public Duration lengthOf(int lockout) {
        Duration length = firstLockout;
        for (int i = 1; i < lockout && length.compareTo(longestLockout) < 0; i++) {
            length = length.multipliedBy(2);
        }
        return length.compareTo(longestLockout) < 0 ? length : longestLockout;
    }
}
