package com.terrascope.model.scan;

import java.util.List;

/**
 * An operating-system guess that says where it came from and how far to trust it.
 *
 * @param family     "Windows" | "Linux/Unix" | "Apple" | "Network device" | …
 * @param detail     longer name when known, else null
 * @param confidence 0..100; heuristic guesses are capped well below nmap's
 * @param source     "heuristic" | "nmap"
 * @param evidence   human-readable reasons for the guess
 */
public record OsGuess(String family, String detail, int confidence, String source, List<String> evidence) {

    public OsGuess {
        evidence = List.copyOf(evidence);
        if (confidence < 0 || confidence > 100) {
            throw new IllegalArgumentException("confidence must be 0..100");
        }
    }
}
