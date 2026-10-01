package com.terrascope.scan.builtin;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.PortGroup;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.spec.Addresses;

import java.net.InetAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What the built-in engine knows about one host while it scans. Thread-safe; probes report from
 * many threads.
 *
 * <p>Open ports are kept one by one. Ports in any other state are counted by state and reason,
 * and only the first {@link #LISTED_PER_GROUP} of a kind are remembered: a kind with more ports
 * than that is reported as a group, so a scan of all 65,535 ports costs a few counters per host.
 */
final class HostRecord {

    /** Ports of one state and reason are listed one by one up to this many, else grouped. */
    static final int LISTED_PER_GROUP = 10;

    private record Kind(PortState state, String reason) {
    }

    private static final class Tally {
        private int count;
        private final List<PortResult> first = new ArrayList<>(LISTED_PER_GROUP);
    }

    private final InetAddress inetAddress;
    private final String address;
    private final boolean gateway;
    private final String nameTyped;
    private final Set<String> hostNames = new LinkedHashSet<>();
    private final TreeMap<Integer, PortResult> openPorts = new TreeMap<>();
    private final Map<Kind, Tally> otherPorts = new LinkedHashMap<>();
    private Host.Status status = Host.Status.UNKNOWN;
    private String statusReason = "";
    private long roundTripMicros = -1;
    private String mac;
    private String vendor;
    private List<OsGuess> osGuesses = List.of();
    private boolean changed;

    HostRecord(InetAddress inetAddress, boolean gateway, List<String> namesTyped) {
        this.inetAddress = inetAddress;
        this.address = Addresses.canonical(inetAddress);
        this.gateway = gateway;
        this.nameTyped = namesTyped.isEmpty() ? null : namesTyped.getFirst();
        this.hostNames.addAll(namesTyped);
    }

    InetAddress inetAddress() {
        return inetAddress;
    }

    String address() {
        return address;
    }

    synchronized boolean up() {
        return status == Host.Status.UP;
    }

    /** Evidence that the host is there. Later evidence only replaces earlier when it is trusted more. */
    synchronized void foundUp(String reason, long micros, boolean trustedMore) {
        if (status != Host.Status.UP || trustedMore) {
            status = Host.Status.UP;
            statusReason = reason;
            changed = true;
        }
        if (micros >= 0 && roundTripMicros < 0) {
            roundTripMicros = micros;
            changed = true;
        }
    }

    /** Nothing answered, which says neither that the host is there nor that it is not. */
    synchronized void silent() {
        if (status != Host.Status.UP) {
            statusReason = "no-response";
            changed = true;
        }
    }

    synchronized void hardware(String macAddress, String vendorName) {
        mac = macAddress;
        vendor = vendorName;
        changed = true;
    }

    synchronized String vendor() {
        return vendor;
    }

    synchronized void named(String hostName) {
        changed |= hostNames.add(hostName);
    }

    synchronized List<String> hostNames() {
        return List.copyOf(hostNames);
    }

    /** The name the user typed for this host, for SNI and the Host header; null when it was given as an address. */
    String nameTyped() {
        return nameTyped;
    }

    synchronized void port(PortResult result) {
        if (result.state() == PortState.OPEN) {
            openPorts.put(result.port(), result);
        } else {
            Tally tally = otherPorts.computeIfAbsent(new Kind(result.state(), groupReason(result.reason())),
                    kind -> new Tally());
            tally.count++;
            if (tally.first.size() < LISTED_PER_GROUP) {
                tally.first.add(result);
            }
        }
        changed = true;
    }

    /** Local problems differ in their wording; as a group they are one kind. */
    private static String groupReason(String reason) {
        return reason.startsWith("local-error") ? "local-error" : reason;
    }

    synchronized void service(int port, ServiceInfo service) {
        PortResult open = openPorts.get(port);
        if (open != null) {
            openPorts.put(port, open.withService(service));
            changed = true;
        }
    }

    synchronized List<PortResult> openPorts() {
        return List.copyOf(openPorts.values());
    }

    /** A port that answered, open or refusing: proof that the host is there. */
    synchronized PortResult firstAnsweringPort() {
        if (!openPorts.isEmpty()) {
            return openPorts.firstEntry().getValue();
        }
        return otherPorts.entrySet().stream()
                .filter(kind -> kind.getKey().state() == PortState.CLOSED && !kind.getValue().first.isEmpty())
                .map(kind -> kind.getValue().first.getFirst())
                .min(Comparator.comparingInt(PortResult::port))
                .orElse(null);
    }

    synchronized void osGuesses(List<OsGuess> guesses) {
        osGuesses = List.copyOf(guesses);
        changed = true;
    }

    /** True once after every change: whoever gets true publishes a snapshot. */
    synchronized boolean takeChanged() {
        boolean was = changed;
        changed = false;
        return was;
    }

    synchronized Host snapshot(Instant seenAt) {
        List<PortResult> listed = new ArrayList<>(openPorts.values());
        List<PortGroup> grouped = new ArrayList<>();
        otherPorts.forEach((kind, tally) -> {
            if (tally.count <= LISTED_PER_GROUP) {
                listed.addAll(tally.first);
            } else {
                grouped.add(new PortGroup(TransportProtocol.TCP, kind.state(), tally.count, kind.reason()));
            }
        });
        listed.sort(Comparator.comparingInt(PortResult::port));
        return new Host(address, Addresses.typeOf(inetAddress), mac, vendor, List.copyOf(hostNames), status,
                statusReason, roundTripMicros, listed, grouped, osGuesses, gateway, "java", seenAt);
    }
}
