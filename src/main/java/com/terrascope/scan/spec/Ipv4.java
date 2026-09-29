package com.terrascope.scan.spec;

import java.net.InetAddress;
import java.net.UnknownHostException;

/** IPv4 arithmetic on unsigned 32-bit values held in a {@code long}. Never performs a lookup. */
public final class Ipv4 {

    public static final long MAX = 0xFFFF_FFFFL;

    private Ipv4() {
    }

    /**
     * Parses a strict dotted quad: four decimal parts 0..255, no leading zeros, no blanks.
     *
     * @throws SpecException when the text is anything else
     */
    public static long parse(String text) {
        String[] parts = text.split("\\.", -1);
        if (parts.length != 4) {
            throw new SpecException("\"" + text + "\" is not an address.",
                    "An address has four parts, like 192.168.1.20.");
        }
        long value = 0;
        for (String part : parts) {
            value = (value << 8) | octet(part, text);
        }
        return value;
    }

    static int octet(String part, String whole) {
        boolean digitsOnly = !part.isEmpty() && part.length() <= 3 && part.chars().allMatch(Ipv4::isDigit);
        if (!digitsOnly) {
            throw new SpecException("\"" + whole + "\" is not an address.", "Each part must be 0 to 255.");
        }
        if (part.length() > 1 && part.charAt(0) == '0') {
            throw new SpecException("\"" + whole + "\" has a part with a leading zero.",
                    "Write " + Integer.parseInt(part) + " instead of " + part + ".");
        }
        int number = Integer.parseInt(part);
        if (number > 255) {
            throw new SpecException("\"" + whole + "\" is not an address.", "Each part must be 0 to 255.");
        }
        return number;
    }

    public static boolean isValid(String text) {
        try {
            parse(text);
            return true;
        } catch (SpecException e) {
            return false;
        }
    }

    public static String format(long value) {
        if (value < 0 || value > MAX) {
            throw new IllegalArgumentException("Not an IPv4 value: " + value);
        }
        return ((value >> 24) & 255) + "." + ((value >> 16) & 255) + "." + ((value >> 8) & 255) + "." + (value & 255);
    }

    public static long fromInetAddress(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (bytes.length != 4) {
            throw new IllegalArgumentException("Not IPv4: " + address);
        }
        return ((bytes[0] & 255L) << 24) | ((bytes[1] & 255L) << 16) | ((bytes[2] & 255L) << 8) | (bytes[3] & 255L);
    }

    public static InetAddress toInetAddress(long value) {
        byte[] bytes = {(byte) (value >> 24), (byte) (value >> 16), (byte) (value >> 8), (byte) value};
        try {
            return InetAddress.getByAddress(bytes);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    public static long mask(int prefix) {
        if (prefix < 0 || prefix > 32) {
            throw new IllegalArgumentException("Prefix must be 0..32");
        }
        return prefix == 0 ? 0 : (MAX << (32 - prefix)) & MAX;
    }

    public static long network(long address, int prefix) {
        return address & mask(prefix);
    }

    public static long broadcast(long address, int prefix) {
        return network(address, prefix) | (~mask(prefix) & MAX);
    }

    /** "192.168.1.0/24" for the address 192.168.1.37 with prefix 24. */
    public static String cidrOf(long address, int prefix) {
        return format(network(address, prefix)) + "/" + prefix;
    }

    /** 10.0.0.0/8, 172.16.0.0/12 and 192.168.0.0/16. */
    public static boolean isPrivate(long address) {
        return (address >>> 24) == 10
                || (address >>> 20) == ((172L << 4) | 1)
                || (address >>> 16) == ((192L << 8) | 168);
    }

    /** 169.254.0.0/16. */
    public static boolean isLinkLocal(long address) {
        return (address >>> 16) == ((169L << 8) | 254);
    }

    /** 127.0.0.0/8. */
    public static boolean isLoopback(long address) {
        return (address >>> 24) == 127;
    }

    /** 224.0.0.0/4 and 255.255.255.255. */
    public static boolean isMulticastOrBroadcast(long address) {
        return (address >>> 28) == 14 || address == MAX;
    }

    /** 100.64.0.0/10, the shared address space of carriers and overlay networks. */
    public static boolean isCgnat(long address) {
        return (address >>> 22) == ((100L << 2) | 1);
    }

    private static boolean isDigit(int character) {
        return character >= '0' && character <= '9';
    }
}
