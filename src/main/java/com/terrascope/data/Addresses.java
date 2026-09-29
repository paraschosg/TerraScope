package com.terrascope.data;

import java.util.Comparator;
import java.util.Locale;

/** IP addresses as text: the form they are stored and compared in, and their order in lists. */
final class Addresses {

    /** Not an IPv4 address. */
    static final long NOT_IPV4 = -1;

    /** IPv4 addresses by value, then everything else by text. */
    static final Comparator<String> ORDER = Comparator
            .comparingLong((String address) -> {
                long value = ipv4(address);
                return value == NOT_IPV4 ? Long.MAX_VALUE : value;
            })
            .thenComparing(Comparator.naturalOrder());

    private Addresses() {
    }

    /** Trimmed, lower case, without the brackets some write around IPv6 addresses; null stays null. */
    static String normalise(String address) {
        if (address == null) {
            return null;
        }
        String text = address.strip().toLowerCase(Locale.ROOT);
        if (text.length() > 2 && text.startsWith("[") && text.endsWith("]")) {
            text = text.substring(1, text.length() - 1);
        }
        return text;
    }

    /** The address as a number, or {@link #NOT_IPV4} when the text is not four decimal octets. */
    static long ipv4(String text) {
        if (text == null) {
            return NOT_IPV4;
        }
        long value = 0;
        int octets = 0;
        int octet = -1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                octet = (octet < 0 ? 0 : octet * 10) + (c - '0');
                if (octet > 255) {
                    return NOT_IPV4;
                }
            } else if (c == '.' && octet >= 0 && octets < 3) {
                value = (value << 8) | octet;
                octets++;
                octet = -1;
            } else {
                return NOT_IPV4;
            }
        }
        return octets == 3 && octet >= 0 ? (value << 8) | octet : NOT_IPV4;
    }
}
