package com.terrascope.data;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortChange;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.TransportProtocol;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Works out what changed from an older scan to a newer one.
 *
 * <p>Hosts are matched by address. A new host is up in the newer scan and not up in the older
 * one; a gone host is up in the older scan and not up in the newer one, and is reported as the
 * older scan saw it. Port changes are looked for on hosts that are up in both scans, and only
 * when both requests scanned the same ports: otherwise a port missing from one side may simply
 * not have been asked. A port is listed when its state or the description of its service
 * differs; a port that one scan does not list has no state (null) there.
 */
final class ScanComparison {

    private record PortKey(int port, TransportProtocol protocol) implements Comparable<PortKey> {
        private static final Comparator<PortKey> ORDER =
                Comparator.comparingInt(PortKey::port).thenComparing(PortKey::protocol);

        @Override
        public int compareTo(PortKey other) {
            return ORDER.compare(this, other);
        }
    }

    private ScanComparison() {
    }

    static ScanDiff between(long olderScanId, ScanResult older, long newerScanId, ScanResult newer) {
        Map<String, Host> upBefore = hostsUp(older);
        Map<String, Host> upAfter = hostsUp(newer);

        List<Host> newHosts = new ArrayList<>();
        List<Host> goneHosts = new ArrayList<>();
        List<PortChange> portChanges = new ArrayList<>();
        boolean samePorts = SpecKey.ofPorts(older.request()).equals(SpecKey.ofPorts(newer.request()));

        upAfter.forEach((address, host) -> {
            Host before = upBefore.get(address);
            if (before == null) {
                newHosts.add(host);
            } else if (samePorts) {
                portChanges.addAll(portChanges(address, before, host));
            }
        });
        upBefore.forEach((address, host) -> {
            if (!upAfter.containsKey(address)) {
                goneHosts.add(host);
            }
        });
        return new ScanDiff(olderScanId, newerScanId, newHosts, goneHosts, portChanges);
    }

    private static Map<String, Host> hostsUp(ScanResult result) {
        Map<String, Host> up = new TreeMap<>(Addresses.ORDER);
        for (Host host : result.hosts()) {
            if (host.status() == Host.Status.UP && host.address() != null) {
                up.putIfAbsent(Addresses.normalise(host.address()), host);
            }
        }
        return up;
    }

    private static List<PortChange> portChanges(String address, Host before, Host after) {
        Map<PortKey, PortResult> portsBefore = ports(before);
        Map<PortKey, PortResult> portsAfter = ports(after);
        TreeSet<PortKey> listed = new TreeSet<>(portsBefore.keySet());
        listed.addAll(portsAfter.keySet());

        List<PortChange> changes = new ArrayList<>();
        for (PortKey key : listed) {
            PortResult was = portsBefore.get(key);
            PortResult is = portsAfter.get(key);
            PortState stateBefore = was == null ? null : was.state();
            PortState stateAfter = is == null ? null : is.state();
            String serviceBefore = description(was);
            String serviceAfter = description(is);
            if (stateBefore != stateAfter || !Objects.equals(serviceBefore, serviceAfter)) {
                changes.add(new PortChange(address, key.port(), key.protocol(), stateBefore, stateAfter,
                        serviceBefore, serviceAfter));
            }
        }
        return changes;
    }

    private static Map<PortKey, PortResult> ports(Host host) {
        Map<PortKey, PortResult> ports = new TreeMap<>();
        for (PortResult port : host.ports()) {
            ports.putIfAbsent(new PortKey(port.port(), port.protocol()), port);
        }
        return ports;
    }

    private static String description(PortResult port) {
        return port == null || port.service() == null ? null : port.service().describe();
    }
}
