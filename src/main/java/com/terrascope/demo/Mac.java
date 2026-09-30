package com.terrascope.demo;

import java.util.HexFormat;
import java.util.Locale;

/** Hardware addresses: upper case, colon separated in records; lower case in packet descriptions. */
final class Mac {

    static final String BROADCAST = "FF:FF:FF:FF:FF:FF";

    private static final HexFormat UPPER = HexFormat.ofDelimiter(":").withUpperCase();
    private static final HexFormat LOWER = HexFormat.ofDelimiter(":");

    private Mac() {
    }

    /** The six bytes, or null when the text is not a MAC address (colons or hyphens between pairs). */
    static byte[] tryParse(String text) {
        if (text == null || text.length() != 17) {
            return null;
        }
        byte[] bytes = new byte[6];
        for (int i = 0; i < 6; i++) {
            int high = Character.digit(text.charAt(3 * i), 16);
            int low = Character.digit(text.charAt(3 * i + 1), 16);
            if (high < 0 || low < 0) {
                return null;
            }
            if (i < 5 && text.charAt(3 * i + 2) != ':' && text.charAt(3 * i + 2) != '-') {
                return null;
            }
            bytes[i] = (byte) ((high << 4) | low);
        }
        return bytes;
    }

    static byte[] bytes(String text) {
        byte[] bytes = tryParse(text);
        if (bytes == null) {
            throw new IllegalArgumentException("Not a MAC address: " + text);
        }
        return bytes;
    }

    /** "DC:39:6F:2A:B1:40", or null when the text is not a MAC address. */
    static String canonical(String text) {
        byte[] bytes = tryParse(text);
        return bytes == null ? null : UPPER.formatHex(bytes);
    }

    static String upper(byte[] bytes, int offset) {
        return UPPER.formatHex(bytes, offset, offset + 6);
    }

    /** "dc:39:6f:2a:b1:40", the way packet analysers write it. */
    static String lower(byte[] bytes, int offset) {
        return LOWER.formatHex(bytes, offset, offset + 6);
    }

    static String lower(String mac) {
        return mac.toLowerCase(Locale.ROOT);
    }

    /** Randomised (private) addresses set the locally administered bit; they have no vendor. */
    static boolean locallyAdministered(String mac) {
        byte[] bytes = tryParse(mac);
        return bytes != null && (bytes[0] & 0x02) != 0;
    }

    static boolean groupAddress(byte[] bytes, int offset) {
        return (bytes[offset] & 0x01) != 0;
    }

    static boolean broadcast(byte[] bytes, int offset) {
        for (int i = 0; i < 6; i++) {
            if (bytes[offset + i] != (byte) 0xFF) {
                return false;
            }
        }
        return true;
    }
}
