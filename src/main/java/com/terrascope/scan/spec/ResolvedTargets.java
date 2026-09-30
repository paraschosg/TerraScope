package com.terrascope.scan.spec;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * The addresses a scan goes to: what the target specification expands to, with every host name
 * replaced by the address it was resolved to. Both engines receive addresses only, so that what
 * is scanned is exactly what was checked and shown in the plan. Immutable.
 */
public final class ResolvedTargets {

    private final List<IpRange> ipv4Ranges;
    private final List<String> ipv6Addresses;
    private final Map<String, List<String>> namesByAddress;
    private final long count;

    /**
     * @param ipv4Ranges     any order, may overlap
     * @param ipv6Addresses  canonical form
     * @param namesByAddress the host names the user typed, by the canonical address they stand for
     */
    public ResolvedTargets(List<IpRange> ipv4Ranges, List<String> ipv6Addresses,
                           Map<String, List<String>> namesByAddress) {
        this.ipv4Ranges = List.copyOf(IpRange.merge(ipv4Ranges));
        this.ipv6Addresses = List.copyOf(new LinkedHashSet<>(ipv6Addresses));
        Map<String, List<String>> names = new LinkedHashMap<>();
        namesByAddress.forEach((address, typed) -> names.put(address, List.copyOf(typed)));
        this.namesByAddress = Map.copyOf(names);
        this.count = this.ipv4Ranges.stream().mapToLong(IpRange::size).sum() + this.ipv6Addresses.size();
    }

    /** Sorted and merged. */
    public List<IpRange> ipv4Ranges() {
        return ipv4Ranges;
    }

    public List<String> ipv6Addresses() {
        return ipv6Addresses;
    }

    /** Number of distinct addresses. */
    public long count() {
        return count;
    }

    public boolean hasIpv4() {
        return !ipv4Ranges.isEmpty();
    }

    public boolean hasIpv6() {
        return !ipv6Addresses.isEmpty();
    }

    /** Whether a canonical address is among the targets. */
    public boolean contains(String canonicalAddress) {
        if (ipv6Addresses.contains(canonicalAddress)) {
            return true;
        }
        if (!Ipv4.isValid(canonicalAddress)) {
            return false;
        }
        long value = Ipv4.parse(canonicalAddress);
        return ipv4Ranges.stream().anyMatch(range -> range.contains(value));
    }

    /** The names the user typed for an address; empty when it was given as an address. */
    public List<String> namesOf(String canonicalAddress) {
        return namesByAddress.getOrDefault(canonicalAddress, List.of());
    }

    /** Canonical addresses that were given by name. */
    public Set<String> namedAddresses() {
        return namesByAddress.keySet();
    }

    /** Every address, IPv4 in ascending order first, without materialising the list. */
    public Iterable<InetAddress> addresses() {
        return () -> new Iterator<>() {
            private final Iterator<Long> ipv4 = TargetSpec.addressesOf(ipv4Ranges).iterator();
            private final Iterator<String> ipv6 = ipv6Addresses.iterator();

            @Override
            public boolean hasNext() {
                return ipv4.hasNext() || ipv6.hasNext();
            }

            @Override
            public InetAddress next() {
                if (ipv4.hasNext()) {
                    return Ipv4.toInetAddress(ipv4.next());
                }
                if (ipv6.hasNext()) {
                    return Addresses.bare(InetAddress.ofLiteral(ipv6.next()));
                }
                throw new NoSuchElementException();
            }
        };
    }

    /**
     * The targets as nmap arguments: CIDR blocks, which every nmap understands, and IPv6
     * addresses. None starts with a dash.
     */
    public List<String> toNmapArguments() {
        List<String> arguments = new ArrayList<>();
        ipv4Ranges.forEach(range -> arguments.addAll(range.toCidrs()));
        arguments.addAll(ipv6Addresses);
        return arguments;
    }
}
