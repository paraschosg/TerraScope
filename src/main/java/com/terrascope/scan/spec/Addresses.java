package com.terrascope.scan.spec;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Optional;

/** Textual forms of IP addresses. Never performs a lookup. */
public final class Addresses {

    /**
     * Orders textual addresses by value: IPv4 before IPv6, then numerically, so that 192.168.1.9
     * comes before 192.168.1.10. Text that is no address comes last, in alphabetical order.
     */
    public static final Comparator<String> BY_VALUE = Comparator
            .comparing((String text) -> sortKey(text), Arrays::compareUnsigned)
            .thenComparing(Comparator.naturalOrder());

    private Addresses() {
    }

    private static byte[] sortKey(String text) {
        byte[] address = parseLiteral(text).map(InetAddress::getAddress).orElse(new byte[0]);
        byte[] key = new byte[address.length + 1];
        key[0] = (byte) (address.length == 4 ? 4 : address.length == 16 ? 6 : 9);
        System.arraycopy(address, 0, key, 1, address.length);
        return key;
    }

    /** The address a literal stands for; empty when the text is not an IPv4 or IPv6 literal. */
    public static Optional<InetAddress> parseLiteral(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(InetAddress.ofLiteral(text.trim()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** "ipv4" or "ipv6", as {@code Host.addressType} wants it. */
    public static String typeOf(InetAddress address) {
        return address instanceof Inet4Address ? "ipv4" : "ipv6";
    }

    /**
     * Dotted quad for IPv4; for IPv6 the form of RFC 5952 (lower case, longest run of zero groups
     * written as "::"), without zone. Both engines report addresses in this form.
     */
    public static String canonical(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            return Ipv4.format(Ipv4.fromInetAddress(address));
        }
        int[] groups = new int[8];
        for (int i = 0; i < 8; i++) {
            groups[i] = ((bytes[2 * i] & 0xFF) << 8) | (bytes[2 * i + 1] & 0xFF);
        }
        int bestStart = -1;
        int bestLength = 0;
        for (int i = 0; i < 8; i++) {
            int length = 0;
            while (i + length < 8 && groups[i + length] == 0) {
                length++;
            }
            if (length > bestLength && length >= 2) {
                bestStart = i;
                bestLength = length;
            }
            i += Math.max(0, length - 1);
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

    /** Canonical form of a textual address; the text itself when it is not a literal. */
    public static String canonical(String text) {
        return parseLiteral(text).map(Addresses::canonical).orElse(text);
    }

    /** The address without any host name attached, so that nothing can trigger a lookup later. */
    public static InetAddress bare(InetAddress address) {
        try {
            return InetAddress.getByAddress(address.getAddress());
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
