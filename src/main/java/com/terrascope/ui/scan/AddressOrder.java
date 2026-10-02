package com.terrascope.ui.scan;

import java.math.BigInteger;
import java.net.InetAddress;
import java.util.Comparator;

/**
 * Orders addresses the way a person reads a network: IPv4 numerically, then IPv6 numerically,
 * then anything else as text. Pure and thread-safe.
 */
final class AddressOrder implements Comparator<String> {

    static final AddressOrder INSTANCE = new AddressOrder();

    private AddressOrder() {
    }

    @Override
    public int compare(String a, String b) {
        Key ka = key(a);
        Key kb = key(b);
        int byKind = Integer.compare(ka.kind, kb.kind);
        if (byKind != 0) {
            return byKind;
        }
        int byValue = ka.value == null || kb.value == null ? 0 : ka.value.compareTo(kb.value);
        return byValue != 0 ? byValue : a.compareTo(b);
    }

    private record Key(int kind, BigInteger value) {
    }

    private static Key key(String address) {
        long v4 = ipv4(address);
        if (v4 >= 0) {
            return new Key(0, BigInteger.valueOf(v4));
        }
        if (address.indexOf(':') >= 0 && address.matches("[0-9A-Fa-f:.]+")) {
            try {
                // Literal IPv6 only (the pattern rules out names), so no lookup happens.
                return new Key(1, new BigInteger(1, InetAddress.getByName(address).getAddress()));
            } catch (Exception ignored) {
                // falls through to text order
            }
        }
        return new Key(2, null);
    }

    /** The address as an unsigned number, or -1 when it is not dotted IPv4. */
    static long ipv4(String address) {
        String[] parts = address.split("\\.", -1);
        if (parts.length != 4) {
            return -1;
        }
        long value = 0;
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3 || !part.chars().allMatch(Character::isDigit)) {
                return -1;
            }
            int n = Integer.parseInt(part);
            if (n > 255) {
                return -1;
            }
            value = value * 256 + n;
        }
        return value;
    }
}
