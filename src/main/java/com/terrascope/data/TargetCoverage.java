package com.terrascope.data;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanResult;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Answers whether a scan looked at an address, which decides whether a device that did not
 * answer is offline or was simply not asked.
 *
 * <p>An address is covered when the result lists a host with it, or when the targets
 * specification includes it and does not exclude it. The specification is read the way the
 * scanner reads it: parts separated by commas, semicolons or white space; single addresses, CIDR
 * blocks, ranges in any octet ({@code 192.168.1-3.10-20}), address ranges
 * ({@code 10.0.0.5-10.0.0.9}), IPv6 literals, and exclusions starting with {@code !}. Host names
 * cannot be resolved here: what they stand for is covered only through the result's hosts.
 */
final class TargetCoverage {

    private record Ipv4Range(long first, long last) {
        boolean contains(long address) {
            return address >= first && address <= last;
        }
    }

    private record OctetRanges(int[] lowest, int[] highest) {
        boolean contains(long address) {
            for (int i = 0; i < 4; i++) {
                int octet = (int) (address >> (8 * (3 - i))) & 0xFF;
                if (octet < lowest[i] || octet > highest[i]) {
                    return false;
                }
            }
            return true;
        }
    }

    private static final class Parts {
        private final List<Ipv4Range> ranges = new ArrayList<>();
        private final List<OctetRanges> octetRanges = new ArrayList<>();
        private final Set<InetAddress> literals = new HashSet<>();

        boolean containsIpv4(long address) {
            return ranges.stream().anyMatch(range -> range.contains(address))
                    || octetRanges.stream().anyMatch(range -> range.contains(address));
        }
    }

    private final Set<String> listed = new HashSet<>();
    private final Parts included = new Parts();
    private final Parts excluded = new Parts();

    private TargetCoverage() {
    }

    static TargetCoverage of(ScanResult result) {
        TargetCoverage coverage = new TargetCoverage();
        for (Host host : result.hosts()) {
            if (host.address() != null) {
                coverage.listed.add(Addresses.normalise(host.address()));
            }
        }
        for (String part : result.request().targets().split("[,;\\s]+")) {
            if (part.startsWith("!")) {
                add(coverage.excluded, part.substring(1));
            } else {
                add(coverage.included, part);
            }
        }
        return coverage;
    }

    boolean covers(String address) {
        String wanted = Addresses.normalise(address);
        if (wanted == null || wanted.isEmpty()) {
            return false;
        }
        if (listed.contains(wanted)) {
            return true;
        }
        long ipv4 = Addresses.ipv4(wanted);
        if (ipv4 != Addresses.NOT_IPV4) {
            return included.containsIpv4(ipv4) && !excluded.containsIpv4(ipv4);
        }
        InetAddress literal = literal(wanted);
        return literal != null && included.literals.contains(literal) && !excluded.literals.contains(literal);
    }

    private static void add(Parts parts, String text) {
        String part = Addresses.normalise(text);
        if (part.isEmpty()) {
            return;
        }
        if (part.indexOf(':') >= 0) {
            InetAddress literal = literal(part);
            if (literal != null) {
                parts.literals.add(literal);
            }
            return;
        }
        int slash = part.indexOf('/');
        if (slash > 0) {
            addBlock(parts, part.substring(0, slash), part.substring(slash + 1));
            return;
        }
        int dash = part.indexOf('-');
        long first = dash < 0 ? Addresses.NOT_IPV4 : Addresses.ipv4(part.substring(0, dash));
        long last = dash < 0 ? Addresses.NOT_IPV4 : Addresses.ipv4(part.substring(dash + 1));
        if (first != Addresses.NOT_IPV4 && last != Addresses.NOT_IPV4) {
            if (first <= last) {
                parts.ranges.add(new Ipv4Range(first, last));
            }
            return;
        }
        addOctetRanges(parts, part);
    }

    private static void addBlock(Parts parts, String address, String prefixLength) {
        long base = Addresses.ipv4(address);
        int prefix = number(prefixLength);
        if (base == Addresses.NOT_IPV4 || prefix < 0 || prefix > 32) {
            return;
        }
        long hostBits = (1L << (32 - prefix)) - 1;
        long first = base & ~hostBits & 0xFFFF_FFFFL;
        parts.ranges.add(new Ipv4Range(first, first | hostBits));
    }

    /** Four octets, each a number, a range {@code a-b} or {@code *}; anything else is a host name. */
    private static void addOctetRanges(Parts parts, String text) {
        String[] octets = text.split("\\.", -1);
        if (octets.length != 4) {
            return;
        }
        int[] lowest = new int[4];
        int[] highest = new int[4];
        for (int i = 0; i < 4; i++) {
            String octet = octets[i];
            int dash = octet.indexOf('-');
            if (octet.equals("*")) {
                lowest[i] = 0;
                highest[i] = 255;
            } else if (dash < 0) {
                lowest[i] = number(octet);
                highest[i] = lowest[i];
            } else {
                lowest[i] = dash == 0 ? 0 : number(octet.substring(0, dash));
                highest[i] = dash == octet.length() - 1 ? 255 : number(octet.substring(dash + 1));
            }
            if (lowest[i] < 0 || highest[i] > 255 || lowest[i] > highest[i]) {
                return;
            }
        }
        parts.octetRanges.add(new OctetRanges(lowest, highest));
    }

    /** The number the digits stand for; -1 when the text is not a short run of digits. */
    private static int number(String digits) {
        if (digits.isEmpty() || digits.length() > 3 || !digits.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return -1;
        }
        return Integer.parseInt(digits);
    }

    /** Reads an address literal without ever asking a name server; null when it is not one. */
    private static InetAddress literal(String text) {
        try {
            return InetAddress.ofLiteral(text);
        } catch (IllegalArgumentException notAnAddress) {
            return null;
        }
    }
}
