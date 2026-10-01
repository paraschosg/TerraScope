package com.terrascope.scan.spec;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.List;

/**
 * Decides whether an address is on the public internet. Local space is private (RFC 1918),
 * loopback, link-local, carrier-grade NAT (100.64.0.0/10) and, for IPv6, unique-local
 * (fc00::/7). Everything else counts as public, including multicast and reserved ranges: a scan of
 * those also needs the user's explicit confirmation.
 */
public final class AddressSpace {

    private static final List<IpRange> LOCAL_IPV4 = IpRange.merge(List.of(
            IpRange.of("10.0.0.0", "10.255.255.255"),
            IpRange.of("100.64.0.0", "100.127.255.255"),
            IpRange.of("127.0.0.0", "127.255.255.255"),
            IpRange.of("169.254.0.0", "169.254.255.255"),
            IpRange.of("172.16.0.0", "172.31.255.255"),
            IpRange.of("192.168.0.0", "192.168.255.255")));

    private AddressSpace() {
    }

    public static boolean isPublic(long ipv4) {
        return !(Ipv4.isPrivate(ipv4) || Ipv4.isLoopback(ipv4) || Ipv4.isLinkLocal(ipv4) || Ipv4.isCgnat(ipv4));
    }

    public static boolean isPublic(InetAddress address) {
        if (address instanceof Inet4Address) {
            return isPublic(Ipv4.fromInetAddress(address));
        }
        byte[] bytes = address.getAddress();
        boolean uniqueLocal = (bytes[0] & 0xFE) == 0xFC;
        boolean linkLocal = (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xC0) == 0x80;
        return !(address.isLoopbackAddress() || uniqueLocal || linkLocal);
    }

    /** The parts of merged ranges that lie in public address space, merged. */
    public static List<IpRange> publicParts(List<IpRange> mergedRanges) {
        return IpRange.subtract(mergedRanges, LOCAL_IPV4);
    }
}
