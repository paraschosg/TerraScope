package com.terrascope.demo;

/** IPv4 addresses as unsigned 32-bit values held in a {@code long}. Pure functions, no lookups. */
final class Ipv4 {

    static final long MAX = 0xFFFF_FFFFL;

    private Ipv4() {
    }

    /** True when the text is four decimal parts of 0..255 separated by dots. */
    static boolean isAddress(String text) {
        return tryParse(text) >= 0;
    }

    /** @throws IllegalArgumentException when the text is not a dotted IPv4 address */
    static long parse(String text) {
        long value = tryParse(text);
        if (value < 0) {
            throw new IllegalArgumentException("Not an IPv4 address: " + text);
        }
        return value;
    }

    /** The address, or -1 when the text is not a dotted IPv4 address. */
    static long tryParse(String text) {
        if (text == null || text.isEmpty() || text.length() > 15) {
            return -1;
        }
        long value = 0;
        int parts = 0;
        int part = -1;
        int digits = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                part = part < 0 ? c - '0' : part * 10 + (c - '0');
                if (++digits > 3 || part > 255) {
                    return -1;
                }
            } else if (c == '.') {
                if (part < 0 || ++parts > 3) {
                    return -1;
                }
                value = (value << 8) | part;
                part = -1;
                digits = 0;
            } else {
                return -1;
            }
        }
        if (part < 0 || parts != 3) {
            return -1;
        }
        return (value << 8) | part;
    }

    static String format(long value) {
        return ((value >> 24) & 0xFF) + "." + ((value >> 16) & 0xFF) + "." + ((value >> 8) & 0xFF) + "."
                + (value & 0xFF);
    }

    static String format(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) + "." + (bytes[offset + 1] & 0xFF) + "." + (bytes[offset + 2] & 0xFF) + "."
                + (bytes[offset + 3] & 0xFF);
    }

    static byte[] bytes(String text) {
        long value = parse(text);
        return new byte[] {(byte) (value >> 24), (byte) (value >> 16), (byte) (value >> 8), (byte) value};
    }

    static long network(long address, int prefixLength) {
        return prefixLength == 0 ? 0 : address & (MAX << (32 - prefixLength)) & MAX;
    }

    static long broadcast(long address, int prefixLength) {
        return network(address, prefixLength) | (prefixLength == 32 ? 0 : MAX >>> prefixLength);
    }

    /** 10/8, 172.16/12, 192.168/16. */
    static boolean isPrivate(long address) {
        return (address >>> 24) == 10
                || (address >>> 20) == 0xAC1
                || (address >>> 16) == 0xC0A8;
    }

    static boolean isLoopback(long address) {
        return (address >>> 24) == 127;
    }

    /** 169.254/16. */
    static boolean isLinkLocal(long address) {
        return (address >>> 16) == 0xA9FE;
    }

    /** 224/4 and the limited broadcast address. */
    static boolean isMulticastOrBroadcast(long address) {
        return (address >>> 28) == 0xE || address == MAX;
    }

    /** Outside private, loopback and link-local address space. */
    static boolean isPublic(long address) {
        return !isPrivate(address) && !isLoopback(address) && !isLinkLocal(address);
    }

    /** Whether the text form is a public address; false for anything that is not IPv4. */
    static boolean isPublic(String text) {
        long value = tryParse(text);
        return value >= 0 && isPublic(value) && !isMulticastOrBroadcast(value);
    }
}
