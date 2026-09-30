package com.terrascope.demo;

import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The sample network's name service: knows the names of the sample devices and two well-known
 * public names, so that public-target confirmation can be tried. Asks nobody. Immutable, thread-safe.
 */
final class SampleResolver {

    private static final Map<String, String> NAMES = names();

    private SampleResolver() {
    }

    /** Address of a host name (any case, with or without the local domain), or empty. */
    static Optional<String> lookup(String name) {
        if (name == null) {
            return Optional.empty();
        }
        String wanted = name.trim().toLowerCase(Locale.ROOT);
        if (wanted.endsWith(".")) {
            wanted = wanted.substring(0, wanted.length() - 1);
        }
        return Optional.ofNullable(NAMES.get(wanted));
    }

    /** Name of an address of the sample network, or empty. */
    static Optional<String> nameOf(String address) {
        return NAMES.entrySet().stream()
                .filter(entry -> entry.getValue().equals(address) && entry.getKey().indexOf('.') > 0)
                .map(Map.Entry::getKey)
                .findFirst();
    }

    private static Map<String, String> names() {
        Map<String, String> names = new HashMap<>();
        for (SampleDevice device : SampleDevices.create(Instant.EPOCH)) {
            if (device.hostname() == null) {
                continue;
            }
            String full = device.hostname().toLowerCase(Locale.ROOT);
            names.put(full, device.address());
            int dot = full.indexOf('.');
            if (dot > 0 && (full.endsWith("." + SampleNetwork.DOMAIN) || full.endsWith(".local"))) {
                names.putIfAbsent(full.substring(0, dot), device.address());
            }
        }
        names.put("localhost", "127.0.0.1");
        names.put("scanme.nmap.org", "45.33.32.156");
        names.put("example.com", "93.184.216.34");
        names.put("www.example.com", "93.184.216.34");
        return Map.copyOf(names);
    }
}
