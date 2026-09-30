package com.terrascope.fx3d.kit;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * What a scene can tell from an address string without asking the network: whether it is an IP
 * literal, its scope and a stable number for placing it. Host names are never resolved.
 */
public final class AddressLiteral {

    /** Where an address lives, seen from this computer. */
    public enum Scope {
        /** This computer itself: loopback. */
        LOOPBACK,
        /** The local network: private ranges, link-local, unique-local, multicast and broadcast. */
        LOCAL_NETWORK,
        /** Everything else, including host names that are not literals. */
        PUBLIC
    }

    private AddressLiteral() {
    }

    /** The address, when the text is an IPv4 or IPv6 literal; a zone id ({@code %eth0}) is ignored. */
    public static Optional<InetAddress> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String literal = text.strip();
        int zone = literal.indexOf('%');
        if (zone >= 0) {
            literal = literal.substring(0, zone);
        }
        if (literal.startsWith("[") && literal.endsWith("]")) {
            literal = literal.substring(1, literal.length() - 1);
        }
        if (literal.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(InetAddress.ofLiteral(literal));
        } catch (IllegalArgumentException notALiteral) {
            return Optional.empty();
        }
    }

    public static Scope scope(String text) {
        return parse(text).map(AddressLiteral::scope).orElse(Scope.PUBLIC);
    }

    public static Scope scope(InetAddress address) {
        if (address.isLoopbackAddress()) {
            return Scope.LOOPBACK;
        }
        if (address.isSiteLocalAddress() || address.isLinkLocalAddress() || address.isMulticastAddress()
                || address.isAnyLocalAddress()) {
            return Scope.LOCAL_NETWORK;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address) {
            boolean broadcast = (bytes[0] & 0xFF) == 255 && (bytes[1] & 0xFF) == 255
                    && (bytes[2] & 0xFF) == 255 && (bytes[3] & 0xFF) == 255;
            boolean sharedAddressSpace = (bytes[0] & 0xFF) == 100 && (bytes[1] & 0xC0) == 64;
            return broadcast || sharedAddressSpace ? Scope.LOCAL_NETWORK : Scope.PUBLIC;
        }
        if (address instanceof Inet6Address) {
            boolean uniqueLocal = (bytes[0] & 0xFE) == 0xFC;
            return uniqueLocal ? Scope.LOCAL_NETWORK : Scope.PUBLIC;
        }
        return Scope.PUBLIC;
    }

    /**
     * The last byte of an IP literal, its place within a /24 or a /120; for any other text a
     * stable number 0..255 made from the text.
     */
    public static int lowByte(String text) {
        return parse(text)
                .map(address -> {
                    byte[] bytes = address.getAddress();
                    return bytes[bytes.length - 1] & 0xFF;
                })
                .orElseGet(() -> (int) (stableHash(text) & 0xFF));
    }

    /**
     * A 64-bit number that depends on the text alone: the same on every run and every computer,
     * unlike {@link String#hashCode()} of a mixed string, and well spread (FNV-1a with a final mix).
     */
    public static long stableHash(String text) {
        long hash = 0xcbf29ce484222325L;
        for (byte b : (text == null ? "" : text).getBytes(StandardCharsets.UTF_8)) {
            hash ^= b & 0xFF;
            hash *= 0x100000001b3L;
        }
        hash ^= hash >>> 33;
        hash *= 0xff51afd7ed558ccdL;
        hash ^= hash >>> 33;
        return hash;
    }

    /** {@link #stableHash} as a number in [0, 1). */
    public static double stableFraction(String text) {
        return (stableHash(text) >>> 11) * 0x1.0p-53;
    }
}
