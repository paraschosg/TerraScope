package com.terrascope.auth;

import com.terrascope.auth.PasswordHasher.Cost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.security.SecureRandom;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordHasherTest {

    private static final Cost CHEAP = new Cost(64, 1, 1);

    private final PasswordHasher hasher = new PasswordHasher(CHEAP, new SecureRandom());

    @Test
    void theHashCarriesAlgorithmParametersSaltAndHash() {
        String[] parts = hasher.hash("correct horse 42".toCharArray()).split("\\$");

        assertEquals(6, parts.length);
        assertEquals("argon2id", parts[1]);
        assertEquals("v=19", parts[2]);
        assertEquals("m=64,t=1,p=1", parts[3]);
        assertEquals(16, Base64.getDecoder().decode(parts[4]).length);
        assertEquals(32, Base64.getDecoder().decode(parts[5]).length);
    }

    @Test
    void everyHashHasItsOwnSalt() {
        char[] password = "correct horse 42".toCharArray();
        String first = hasher.hash(password);
        String second = hasher.hash(password);

        assertNotEquals(first.split("\\$")[4], second.split("\\$")[4]);
        assertNotEquals(first, second);
        assertTrue(hasher.matches(password, first));
        assertTrue(hasher.matches(password, second));
    }

    @Test
    void onlyTheRightPasswordMatches() {
        String stored = hasher.hash("correct horse 42".toCharArray());

        assertTrue(hasher.matches("correct horse 42".toCharArray(), stored));
        assertFalse(hasher.matches("correct horse 43".toCharArray(), stored));
        assertFalse(hasher.matches("Correct horse 42".toCharArray(), stored));
        assertFalse(hasher.matches("correct horse 42 ".toCharArray(), stored));
        assertFalse(hasher.matches(new char[0], stored));
    }

    @Test
    void passwordsBeyondAsciiWork() {
        char[] password = "Grüße aus Köln 😀".toCharArray();
        String stored = hasher.hash(password);

        assertTrue(hasher.matches(password, stored));
        assertFalse(hasher.matches("Grusse aus Koln".toCharArray(), stored));
    }

    @Test
    void hashingAndCheckingLeaveThePasswordToTheCaller() {
        char[] password = "correct horse 42".toCharArray();
        String stored = hasher.hash(password);
        hasher.matches(password, stored);
        hasher.decoy(password);

        assertArrayEquals("correct horse 42".toCharArray(), password);
    }

    @Test
    void aHashMadeAtAnotherCostStillMatchesAndIsOutdated() {
        PasswordHasher stronger = new PasswordHasher(new Cost(128, 2, 1), new SecureRandom());
        String stored = hasher.hash("correct horse 42".toCharArray());

        assertTrue(stronger.matches("correct horse 42".toCharArray(), stored));
        assertTrue(stronger.outdated(stored));
        assertFalse(hasher.outdated(stored));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "not a hash",
            "$argon2i$v=19$m=64,t=1,p=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g",
            "$argon2id$v=16$m=64,t=1,p=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g",
            "$argon2id$v=19$m=64,t=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g",
            "$argon2id$v=19$m=64,t=0,p=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g",
            "$argon2id$v=19$m=2147483647,t=1,p=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g",
            "$argon2id$v=19$m=64,t=999999,p=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g",
            "$argon2id$v=19$m=x,t=1,p=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g",
            "$argon2id$v=19$m=64,t=1,p=1$***$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g",
            "$argon2id$v=19$m=64,t=1,p=1$c2FsdHNhbHRzYWx0c2FsdA$",
            "$argon2id$v=19$m=64,t=1,p=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g$more"})
    void aStoredHashThatCannotBeReadMatchesNothing(String stored) {
        assertFalse(hasher.matches("correct horse 42".toCharArray(), stored));
        assertTrue(hasher.outdated(stored));
    }

    @Test
    void aMissingHashMatchesNothing() {
        assertFalse(hasher.matches("correct horse 42".toCharArray(), null));
    }

    @Test
    void unusableCostsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new Cost(4, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new Cost(64, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new Cost(64, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new Cost(Integer.MAX_VALUE, 1, 1));
    }

    @Test
    void theStandardCostIsSixtyFourMebibytesAndFourPasses() {
        PasswordHasher standard = new PasswordHasher(Cost.standard(), new SecureRandom());
        String stored = standard.hash("correct horse 42".toCharArray());

        assertTrue(stored.startsWith("$argon2id$v=19$m=65536,t=4,p=1$"), stored);
        assertTrue(standard.matches("correct horse 42".toCharArray(), stored));
        assertFalse(standard.outdated(stored));
    }
}
