package com.terrascope.scan.os;

import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.scan.probe.BannerParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OsHeuristicsTest {

    private static List<OsGuess> guess(int ttl, Set<Integer> ports, List<ServiceInfo> services, String vendor,
                                       List<String> names) {
        return OsHeuristics.guess(new OsHeuristics.Evidence(ttl, ports, services, vendor, names));
    }

    private static void assertOrdered(List<OsGuess> guesses) {
        for (int i = 1; i < guesses.size(); i++) {
            assertTrue(guesses.get(i - 1).confidence() >= guesses.get(i).confidence(), guesses.toString());
        }
    }

    @Test
    void initialTtl() {
        assertEquals(-1, OsHeuristics.initialTtl(0));
        assertEquals(32, OsHeuristics.initialTtl(30));
        assertEquals(64, OsHeuristics.initialTtl(64));
        assertEquals(64, OsHeuristics.initialTtl(57));
        assertEquals(128, OsHeuristics.initialTtl(117));
        assertEquals(255, OsHeuristics.initialTtl(250));
    }

    @Test
    void aTtlAloneIsAWeakGuess() {
        List<OsGuess> guesses = guess(128, Set.of(), List.of(), null, List.of());
        assertEquals("Windows", guesses.getFirst().family());
        assertEquals(20, guesses.getFirst().confidence());
        assertEquals("heuristic", guesses.getFirst().source());
        assertTrue(guesses.getFirst().evidence().getFirst().contains("TTL 128"));
    }

    @Test
    void windowsPortsRaiseTheGuessUpToThePortCap() {
        List<OsGuess> guesses = guess(128, Set.of(135, 445, 3389), List.of(), null, List.of());
        assertEquals("Windows", guesses.getFirst().family());
        assertEquals(60, guesses.getFirst().confidence(), "ports are capped at 60");
    }

    @Test
    void aSelfDescribingServiceIsTheStrongestSignal() {
        ServiceInfo ssh = new ServiceInfo("ssh", "OpenSSH", "9.6p1", null, "SSH-2.0-OpenSSH_9.6p1 Ubuntu", 10,
                "banner", null, Map.of(BannerParser.OS_HINT, "Linux (Ubuntu)"));
        List<OsGuess> guesses = guess(64, Set.of(22), List.of(ssh), null, List.of());
        assertEquals("Linux/Unix", guesses.getFirst().family());
        assertEquals(80, guesses.getFirst().confidence(), "capped at 80 even with many points");
        assertTrue(guesses.getFirst().confidence() < 90, "never as sure as nmap's fingerprinting");
    }

    @Test
    void theListIsOrderedAndTheAmbiguityIsSaid() {
        List<OsGuess> ttl64 = guess(64, Set.of(), List.of(), null, List.of());
        assertTrue(ttl64.isEmpty() || ttl64.getFirst().confidence() >= OsHeuristics.LOWEST_REPORTED_CONFIDENCE);
        List<OsGuess> smbOnly = guess(64, Set.of(445), List.of(), null, List.of());
        assertOrdered(smbOnly);
        assertEquals("Linux/Unix", smbOnly.getFirst().family(), "TTL 64 and Samba point to Linux");
        List<OsGuess> close = guess(128, Set.of(445, 22), List.of(), null, List.of());
        assertOrdered(close);
        if (close.size() > 1 && close.get(0).confidence() - close.get(1).confidence() < OsHeuristics.AMBIGUITY_MARGIN) {
            assertTrue(close.getFirst().evidence().getLast().startsWith("Not clear-cut"), close.toString());
        }
    }

    @Test
    void theWinnerIsNeverShownBelowARunnerUp() {
        for (int ttl : new int[] {-1, 30, 64, 128, 255}) {
            for (Set<Integer> ports : List.of(Set.<Integer>of(), Set.of(445), Set.of(22), Set.of(135, 445), Set.of(631),
                    Set.of(80, 53), Set.of(62078), Set.of(22, 445, 139, 111))) {
                for (String vendor : new String[] {null, "Apple, Inc.", "TP-LINK TECHNOLOGIES", "Brother Industries"}) {
                    assertOrdered(guess(ttl, ports, List.of(), vendor, List.of("desktop-abc")));
                }
            }
        }
    }

    @Test
    void vendorAndNameCountButLittle() {
        List<OsGuess> apple = guess(-1, Set.of(), List.of(), "Apple, Inc.", List.of("Johns-iPhone.local"));
        assertEquals("Apple", apple.getFirst().family());
        assertEquals(45, apple.getFirst().confidence());
        assertTrue(guess(-1, Set.of(), List.of(), null, List.of()).isEmpty(), "no evidence, no guess");
    }

    @Test
    void servicesThatWereNotLookedAtAreSkipped() {
        List<ServiceInfo> services = new java.util.ArrayList<>();
        services.add(null);
        assertTrue(guess(-1, Set.of(), services, null, List.of()).isEmpty());
    }
}
