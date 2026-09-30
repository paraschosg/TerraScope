package com.terrascope.demo;

import com.terrascope.demo.SampleDevice.SamplePort;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.PortGroup;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.TransportProtocol;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Turns a sample device into the {@link Host} snapshot a scan would report: what a request can
 * see of it, at a moment, with a given engine, and how far the scan has come. Stateless.
 */
final class SampleHosts {

    /** How much a scan knows about a host; each stage includes the ones before it. */
    enum Stage { DISCOVERED, PORTS, SERVICES, COMPLETE }

    private SampleHosts() {
    }

    /**
     * @param ports    the ports the request scans; null when it scans none
     * @param daysAgo  the moment of the scan, in days before the world's "now"
     * @param seenAt   when the host answered
     */
    static Host host(SampleDevice device, ScanRequest request, ScanPorts ports, double daysAgo, Instant seenAt,
                     Stage stage) {
        boolean nmap = request.engine() == ScanEngineKind.NMAP;
        List<PortResult> listed = new ArrayList<>();
        List<PortGroup> others = new ArrayList<>();
        if (stage != Stage.DISCOVERED && request.scanPorts() && ports != null) {
            boolean withServices = request.detectServices() && stage.compareTo(Stage.SERVICES) >= 0;
            for (SamplePort port : device.ports()) {
                if (port.activeAt(daysAgo) && ports.contains(port.port())) {
                    listed.add(result(device, port, nmap, withServices));
                }
            }
            listed.sort(Comparator.comparingInt(PortResult::port));
            others.addAll(others(device, ports.count() - listed.size(), nmap));
        }
        List<OsGuess> guesses = List.of();
        if (stage == Stage.COMPLETE && request.detectOs()) {
            guesses = nmap && !device.osNmap().isEmpty() ? device.osNmap() : device.osHeuristic();
        }
        return new Host(
                device.address(),
                device.ipv6() ? "ipv6" : "ipv4",
                device.mac(),
                device.vendor(),
                device.hostname() == null ? List.of() : List.of(device.hostname()),
                Host.Status.UP,
                statusReason(device, nmap),
                device.rttMicros(),
                listed,
                others,
                guesses,
                device.gateway(),
                nmap ? "nmap" : "java",
                seenAt);
    }

    private static String statusReason(SampleDevice device, boolean nmap) {
        if (device.role() == SampleDevice.Role.THIS_COMPUTER) {
            return "localhost-response";
        }
        if (nmap) {
            return device.ipv6() ? "nd-response" : "arp-response";
        }
        return device.statusReason();
    }

    private static PortResult result(SampleDevice device, SamplePort port, boolean nmap, boolean withServices) {
        ServiceInfo service = null;
        if (withServices && port.state() == PortState.OPEN) {
            service = nmap ? nmapService(port) : port.service();
        }
        String reason = port.reason();
        if (nmap && port.state() == PortState.OPEN) {
            reason = "syn-ack";
        }
        return new PortResult(port.port(), TransportProtocol.TCP, port.state(), reason, latency(device, port.port()),
                service);
    }

    /** What nmap's version detection reports: no banner, no certificate, no page title. */
    private static ServiceInfo nmapService(SamplePort port) {
        if (port.nmapService() != null) {
            return port.nmapService();
        }
        ServiceInfo seen = port.service();
        boolean probed = seen.product() != null || seen.tls() != null;
        return new ServiceInfo(seen.name(), seen.product(), seen.version(), seen.extraInfo(), null,
                probed ? 10 : 3, probed ? "nmap-probed" : "nmap-table", null, Map.of());
    }

    private static List<PortGroup> others(SampleDevice device, int count, boolean nmap) {
        if (count <= 0) {
            return List.of();
        }
        PortState silentState = nmap ? PortState.FILTERED : PortState.CLOSED_FILTERED;
        if (!device.refuses()) {
            return List.of(new PortGroup(TransportProtocol.TCP, silentState, count, "no-response"));
        }
        int silent = Math.min(device.silentPorts(), count - 1);
        List<PortGroup> groups = new ArrayList<>();
        groups.add(new PortGroup(TransportProtocol.TCP, PortState.CLOSED, count - Math.max(0, silent), "conn-refused"));
        if (silent > 0) {
            groups.add(new PortGroup(TransportProtocol.TCP, silentState, silent, "no-response"));
        }
        return groups;
    }

    /** Stable per device and port: the round-trip time and a little more. */
    private static long latency(SampleDevice device, int port) {
        long base = device.rttMicros() < 0 ? 4_000 : device.rttMicros();
        int spread = Math.floorMod((device.key() + port).hashCode(), 80);
        return base + base * spread / 100 + 40;
    }
}
