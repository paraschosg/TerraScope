package com.terrascope.data;

import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.Talker;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.PortGroup;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.Severity;
import com.terrascope.model.scan.TransportProtocol;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Scan results and capture summaries for tests, built in a line. */
public final class Samples {

    /** How long every sample scan takes. */
    public static final Duration SCAN_TIME = Duration.ofSeconds(30);

    private Samples() {
    }

    /** A quick scan (top 100 ports) of the targets with the built-in engine. */
    public static ScanRequest quickScanOf(String targets) {
        return ScanRequest.of(ScanProfile.byId(ScanProfile.QUICK), targets, ScanEngineKind.BUILT_IN,
                ScanTiming.POLITE);
    }

    public static ScanRequest pingSweepOf(String targets) {
        return ScanRequest.of(ScanProfile.byId(ScanProfile.PING_SWEEP), targets, ScanEngineKind.BUILT_IN,
                ScanTiming.POLITE);
    }

    public static ScanRequest scanOf(String targets, String ports, ScanEngineKind engine) {
        return new ScanRequest(targets, ports, ScanProfile.CUSTOM, engine, true, true, true, false,
                ScanTiming.POLITE, List.of(), false);
    }

    public static ScanResult completed(String jobId, ScanRequest request, Instant startedAt, HostBuilder... hosts) {
        return finished(jobId, request, ScanState.COMPLETED, startedAt, List.of(), hosts);
    }

    public static ScanResult finished(String jobId, ScanRequest request, ScanState state, Instant startedAt,
                                      List<Finding> findings, HostBuilder... hosts) {
        List<Host> built = new ArrayList<>();
        for (HostBuilder host : hosts) {
            built.add(host.build());
        }
        built.sort(Comparator.comparing(Host::address));
        return new ScanResult(jobId, request, state, startedAt, startedAt.plus(SCAN_TIME), built, findings,
                256, "TerraScope 0.1.0", state == ScanState.FAILED ? "The network is unreachable" : null);
    }

    public static Finding finding(Severity severity, String code, String hostAddress, Integer port) {
        return new Finding(severity, code, "Title of " + code, "Detail of " + code, hostAddress, port,
                "Advice for " + code);
    }

    public static HostBuilder host(String address) {
        return new HostBuilder(address);
    }

    /** A live capture on "Wi-Fi" that ran for a minute. */
    public static CaptureSummary capture(String sessionId, Instant startedAt, long packets, long bytes) {
        return capture(sessionId, startedAt, Map.of(ProtocolKind.TLS, packets), Map.of(ProtocolKind.TLS, bytes),
                List.of(new Talker("192.168.1.10", packets, bytes)));
    }

    public static CaptureSummary capture(String sessionId, Instant startedAt, Map<ProtocolKind, Long> packets,
                                         Map<ProtocolKind, Long> bytes, List<Talker> talkers) {
        Instant stoppedAt = startedAt.plusSeconds(60);
        return new CaptureSummary(sessionId, "Wi-Fi", true, "", startedAt, stoppedAt,
                startedAt.plusSeconds(1), stoppedAt.minusSeconds(1),
                packets.values().stream().mapToLong(Long::longValue).sum(),
                bytes.values().stream().mapToLong(Long::longValue).sum(),
                0, packets, bytes, talkers,
                List.of(new ConversationStat("192.168.1.10", 50123, "192.168.1.1", 443, ProtocolKind.TLS,
                        10, 12, 1_000, 9_000, 1, 2)),
                null, CaptureStopReason.STOPPED_BY_USER);
    }

    /** Builds a host that is up, without a MAC address and without ports, unless told otherwise. */
    public static final class HostBuilder {

        private final String address;
        private String mac;
        private String vendor;
        private final List<String> hostnames = new ArrayList<>();
        private Host.Status status = Host.Status.UP;
        private final List<PortResult> ports = new ArrayList<>();
        private final List<PortGroup> otherPorts = new ArrayList<>();
        private final List<OsGuess> osGuesses = new ArrayList<>();
        private boolean gateway;
        private Instant seenAt;

        private HostBuilder(String address) {
            this.address = address;
        }

        public HostBuilder mac(String value) {
            this.mac = value;
            return this;
        }

        public HostBuilder vendor(String value) {
            this.vendor = value;
            return this;
        }

        public HostBuilder named(String hostname) {
            this.hostnames.add(hostname);
            return this;
        }

        public HostBuilder down() {
            this.status = Host.Status.DOWN;
            return this;
        }

        public HostBuilder open(int... tcpPorts) {
            for (int port : tcpPorts) {
                port(port, TransportProtocol.TCP, PortState.OPEN, null);
            }
            return this;
        }

        public HostBuilder open(int tcpPort, ServiceInfo service) {
            return port(tcpPort, TransportProtocol.TCP, PortState.OPEN, service);
        }

        public HostBuilder port(int port, TransportProtocol protocol, PortState state, ServiceInfo service) {
            this.ports.add(new PortResult(port, protocol, state, state == PortState.OPEN ? "syn-ack" : "conn-refused",
                    1_200, service));
            return this;
        }

        public HostBuilder os(String family) {
            this.osGuesses.add(new OsGuess(family, null, 40, "heuristic", List.of("open ports")));
            return this;
        }

        public HostBuilder gateway() {
            this.gateway = true;
            return this;
        }

        public HostBuilder seenAt(Instant value) {
            this.seenAt = value;
            return this;
        }

        public Host build() {
            List<PortResult> ascending = new ArrayList<>(ports);
            ascending.sort(Comparator.comparingInt(PortResult::port));
            return new Host(address, address.contains(":") ? "ipv6" : "ipv4", mac, vendor, hostnames, status,
                    status == Host.Status.UP ? "echo-reply" : "no-response", 900, ascending, otherPorts, osGuesses,
                    gateway, "java", seenAt);
        }
    }

    public static ServiceInfo service(String name, String product, String version) {
        return new ServiceInfo(name, product, version, null, null, 10, "banner", null, Map.of());
    }
}
