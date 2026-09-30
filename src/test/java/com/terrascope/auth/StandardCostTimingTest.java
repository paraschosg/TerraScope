package com.terrascope.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.security.SecureRandom;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Measures the standard Argon2id cost on this computer: one hash should take 0.2 to 0.5 s. Opt-in
 * ({@code -Dterrascope.it=true}), because it takes a few seconds and depends on the machine.
 */
@EnabledIfSystemProperty(named = "terrascope.it", matches = "true")
class StandardCostTimingTest {

    @Test
    void oneHashTakesAQuarterToHalfASecond() {
        PasswordHasher hasher = new PasswordHasher(PasswordHasher.Cost.standard(), new SecureRandom());
        String stored = hasher.hash("warm up the JIT 1".toCharArray());
        long[] millis = new long[7];
        for (int i = 0; i < millis.length; i++) {
            long start = System.nanoTime();
            hasher.matches("correct horse 42".toCharArray(), stored);
            millis[i] = (System.nanoTime() - start) / 1_000_000;
        }
        Arrays.sort(millis);
        long median = millis[millis.length / 2];
        System.out.println("Argon2id " + hasher.cost() + ": " + Arrays.toString(millis) + " ms, median " + median);

        assertTrue(median >= 200 && median <= 500, "median " + median + " ms");
    }
}
