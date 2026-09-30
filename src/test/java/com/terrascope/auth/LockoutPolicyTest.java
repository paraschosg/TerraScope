package com.terrascope.auth;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LockoutPolicyTest {

    @Test
    void lockOutsDoubleFromFiveMinutesToOneHour() {
        LockoutPolicy policy = LockoutPolicy.standard();

        assertEquals(5, policy.failuresBeforeLockout());
        assertEquals(Duration.ofMinutes(5), policy.lengthOf(1));
        assertEquals(Duration.ofMinutes(10), policy.lengthOf(2));
        assertEquals(Duration.ofMinutes(20), policy.lengthOf(3));
        assertEquals(Duration.ofMinutes(40), policy.lengthOf(4));
        assertEquals(Duration.ofHours(1), policy.lengthOf(5));
        assertEquals(Duration.ofHours(1), policy.lengthOf(6));
        assertEquals(Duration.ofHours(1), policy.lengthOf(1_000_000));
    }

    @Test
    void unusablePoliciesAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new LockoutPolicy(0, Duration.ofMinutes(5), Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class,
                () -> new LockoutPolicy(5, Duration.ZERO, Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class,
                () -> new LockoutPolicy(5, Duration.ofHours(2), Duration.ofHours(1)));
    }
}
