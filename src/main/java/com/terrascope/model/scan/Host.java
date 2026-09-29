package com.terrascope.model.scan;

import java.time.Instant;
import java.util.List;

/**
 * Immutable snapshot of what is known about one host. Engines emit a new snapshot whenever the
 * knowledge grows (discovery, then ports, then services, then OS).
 *
 * @param address      canonical textual IP address
 * @param addressType  "ipv4" | "ipv6"
 * @param mac          upper case, colon separated, or null
 * @param vendor       hardware vendor from the MAC prefix, or null
 * @param statusReason "arp-response", "echo-reply", "tcp-response:445", "neighbor-table", …
 * @param rttMicros    round-trip time; -1 when unknown
 * @param ports        the ports worth listing one by one (open ones, and others of interest), ascending
 * @param otherPorts   probed ports that are not in {@code ports}, grouped by state and reason;
 *                     empty when every probed port is listed
 * @param osGuesses    best first; empty when there is no guess
 * @param gateway      true when the address was this computer's default gateway when the scan ran
 * @param engine       "java" | "nmap"
 */
public record Host(
        String address,
        String addressType,
        String mac,
        String vendor,
        List<String> hostnames,
        Status status,
        String statusReason,
        long rttMicros,
        List<PortResult> ports,
        List<PortGroup> otherPorts,
        List<OsGuess> osGuesses,
        boolean gateway,
        String engine,
        Instant seenAt) {

    public enum Status { UP, DOWN, UNKNOWN }

    public Host {
        hostnames = List.copyOf(hostnames);
        ports = List.copyOf(ports);
        otherPorts = List.copyOf(otherPorts);
        osGuesses = List.copyOf(osGuesses);
    }

    public List<PortResult> openPorts() {
        return ports.stream().filter(port -> port.state() == PortState.OPEN).toList();
    }

    public int openPortCount() {
        return (int) ports.stream().filter(port -> port.state() == PortState.OPEN).count();
    }

    /** Ports probed on this host: the listed ones plus the grouped ones. */
    public int probedPortCount() {
        return ports.size() + otherPorts.stream().mapToInt(PortGroup::count).sum();
    }

    /** First hostname, else the address. */
    public String displayName() {
        return hostnames.isEmpty() ? address : hostnames.getFirst();
    }
}
