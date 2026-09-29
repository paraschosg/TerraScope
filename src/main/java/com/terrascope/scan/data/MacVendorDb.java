package com.terrascope.scan.data;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * nmap's {@code nmap-mac-prefixes}, read in place from the installed copy. The file is under
 * nmap's licence and is never copied into the application.
 *
 * <p>UTF-8, {@code #} starts a comment line, otherwise a prefix, one blank and the vendor:
 * <pre>
 *   00000C Cisco Systems
 *   0055DA5 Nanoleaf                 7 hexadecimal digits: a 28 bit block
 *   001BC5000 Converging Systems     9 hexadecimal digits: a 36 bit block
 * </pre>
 * The longest matching prefix wins.
 */
public final class MacVendorDb {

    private static final int[] PREFIX_LENGTHS = {9, 7, 6};

    private final Map<String, String> vendors;
    private final int skippedLines;

    private MacVendorDb(Map<String, String> vendors, int skippedLines) {
        this.vendors = vendors;
        this.skippedLines = skippedLines;
    }

    public static MacVendorDb load(Path file) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return parse(reader);
        }
    }

    public static MacVendorDb parse(Reader reader) throws IOException {
        Map<String, String> vendors = new HashMap<>(80_000);
        int skipped = 0;
        BufferedReader lines = reader instanceof BufferedReader buffered ? buffered : new BufferedReader(reader);
        String line;
        while ((line = lines.readLine()) != null) {
            if (line.isEmpty() || line.charAt(0) == '#') {
                continue;
            }
            int blank = line.indexOf(' ');
            boolean prefixLengthKnown = blank == 6 || blank == 7 || blank == 9;
            String prefix = prefixLengthKnown ? line.substring(0, blank).toUpperCase(Locale.ROOT) : "";
            String vendor = prefixLengthKnown ? line.substring(blank + 1).trim() : "";
            if (!prefixLengthKnown || !isHex(prefix) || vendor.isEmpty()) {
                skipped++;
                continue;
            }
            vendors.putIfAbsent(prefix, vendor);
        }
        return new MacVendorDb(vendors, skipped);
    }

    /**
     * The vendor of a MAC address in any common notation ("D8:21:DA:00:00:01",
     * "d8-21-da-00-00-01", "d821.da00.0001"), or null when it is unknown or malformed. Locally
     * administered addresses (randomised or virtual) have no registered owner and are unknown.
     */
    public String lookup(String mac) {
        if (mac == null) {
            return null;
        }
        StringBuilder hex = new StringBuilder(12);
        for (int i = 0; i < mac.length(); i++) {
            char c = Character.toUpperCase(mac.charAt(i));
            if ((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F')) {
                hex.append(c);
            } else if (c != ':' && c != '-' && c != '.') {
                return null;
            }
        }
        if (hex.length() != 12) {
            return null;
        }
        for (int length : PREFIX_LENGTHS) {
            String vendor = vendors.get(hex.substring(0, length));
            if (vendor != null) {
                return vendor;
            }
        }
        return null;
    }

    /** Whether the address has the locally-administered bit set. */
    public static boolean isLocallyAdministered(String mac) {
        if (mac == null || mac.length() < 2) {
            return false;
        }
        try {
            return (Integer.parseInt(mac.substring(0, 2), 16) & 2) == 2;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public int size() {
        return vendors.size();
    }

    /** Prefixes of the given length in hexadecimal digits (6, 7 or 9). */
    public int size(int prefixHexDigits) {
        return (int) vendors.keySet().stream().filter(prefix -> prefix.length() == prefixHexDigits).count();
    }

    /** Lines that were neither comments nor valid entries. */
    public int skippedLines() {
        return skippedLines;
    }

    private static boolean isHex(String text) {
        return text.chars().allMatch(c -> (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F'));
    }
}
