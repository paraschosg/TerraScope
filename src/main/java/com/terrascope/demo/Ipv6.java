package com.terrascope.demo;

import java.net.Inet6Address;
import java.net.InetAddress;

/** IPv6 addresses as 16 bytes and as canonical text (RFC 5952). Pure functions, no lookups. */
final class Ipv6 {

    private Ipv6() {
    }

    /** The 16 bytes of a literal (brackets allowed), or null when the text is not an IPv6 address. */
    static byte[] tryParse(String text) {
        if (text == null || text.indexOf(':') < 0 || text.indexOf('%') >= 0 || text.indexOf('/') >= 0) {
            return null;
        }
        String literal = text;
        if (literal.startsWith("[") && literal.endsWith("]")) {
            literal = literal.substring(1, literal.length() - 1);
        }
        try {
            InetAddress address = InetAddress.ofLiteral(literal);
            if (address instanceof Inet6Address) {
                return address.getAddress();
            }
            // An IPv4-mapped literal comes back as IPv4; it is not an IPv6 target.
            return null;
        } catch (IllegalArgumentException notALiteral) {
            return null;
        }
    }

    static boolean isAddress(String text) {
        return tryParse(text) != null;
    }

    /** Canonical text of a literal, or null when the text is not an IPv6 address. */
    static String canonical(String text) {
        byte[] bytes = tryParse(text);
        return bytes == null ? null : format(bytes, 0);
    }

    /** Lower case, no leading zeros, the longest run of two or more zero groups shortened to "::". */
    static String format(byte[] bytes, int offset) {
        int[] groups = new int[8];
        for (int i = 0; i < 8; i++) {
            groups[i] = ((bytes[offset + 2 * i] & 0xFF) << 8) | (bytes[offset + 2 * i + 1] & 0xFF);
        }
        int bestStart = -1;
        int bestLength = 0;
        int runStart = -1;
        for (int i = 0; i <= 8; i++) {
            if (i < 8 && groups[i] == 0) {
                if (runStart < 0) {
                    runStart = i;
                }
            } else if (runStart >= 0) {
                int length = i - runStart;
                if (length > bestLength && length >= 2) {
                    bestStart = runStart;
                    bestLength = length;
                }
                runStart = -1;
            }
        }
        StringBuilder text = new StringBuilder(39);
        for (int i = 0; i < 8; i++) {
            if (i == bestStart) {
                text.append("::");
                i += bestLength - 1;
                continue;
            }
            if (!text.isEmpty() && text.charAt(text.length() - 1) != ':') {
                text.append(':');
            }
            text.append(Integer.toHexString(groups[i]));
        }
        return text.toString();
    }

    static byte[] bytes(String text) {
        byte[] bytes = tryParse(text);
        if (bytes == null) {
            throw new IllegalArgumentException("Not an IPv6 address: " + text);
        }
        return bytes;
    }

    /** Outside unique-local (fc00::/7), loopback, link-local (fe80::/10), multicast and unspecified space. */
    static boolean isPublic(String text) {
        byte[] bytes = tryParse(text);
        if (bytes == null) {
            return false;
        }
        int first = bytes[0] & 0xFF;
        int second = bytes[1] & 0xFF;
        boolean uniqueLocal = (first & 0xFE) == 0xFC;
        boolean linkLocal = first == 0xFE && (second & 0xC0) == 0x80;
        boolean multicast = first == 0xFF;
        boolean loopbackOrUnspecified = true;
        for (int i = 0; i < 15; i++) {
            if (bytes[i] != 0) {
                loopbackOrUnspecified = false;
                break;
            }
        }
        if (loopbackOrUnspecified && (bytes[15] & 0xFF) > 1) {
            loopbackOrUnspecified = false;
        }
        return !uniqueLocal && !linkLocal && !multicast && !loopbackOrUnspecified;
    }
}
