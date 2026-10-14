package com.terrascope.ids.detect;

import com.terrascope.ids.packet.Packet;
import com.terrascope.model.ids.IdsAlert.Severity;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Port scans (one source trying many ports of one host) and sweeps (one port on many hosts), from
 * TCP connection attempts and UDP probes within a minute. A scan from this computer (TerraScope's own
 * scanner, for instance) is reported as information.
 */
public final class ScanWatch implements Watcher {

    public static final long SID_SCAN = 9_000_020;
    public static final long SID_SWEEP = 9_000_021;
    static final long WINDOW_NANOS = 60L * 1_000_000_000L;
    static final int PORTS = 25;
    static final int HOSTS = 20;

    private record Probe(String target, int port, long nanos) {
    }

    private final Map<String, Deque<Probe>> bySource = ArpWatch.bounded(10_000);
    private final Map<String, Long> reported = ArpWatch.bounded(10_000);

    @Override
    public String id() {
        return "port-scan";
    }

    @Override
    public String name() {
        return "Port scans and sweeps";
    }

    @Override
    public String description() {
        return "Warns when one device tries many ports of another, or the same port on many devices, within a minute: "
                + "someone mapping your network.";
    }

    @Override
    public void inspect(Packet p, Context context, Sink sink) {
        boolean attempt = p.tcp() && p.flag(Packet.SYN) && !p.flag(Packet.ACK)
                || p.udp() && p.payloadLength <= 64 && !p.dns && p.dhcpType < 0 && !multicast(p.destination);
        if (!attempt || p.source == null || p.destination == null) {
            return;
        }
        String key = p.protocol + "|" + p.source;
        Deque<Probe> probes = bySource.computeIfAbsent(key, k -> new ArrayDeque<>());
        probes.add(new Probe(p.destination, p.destinationPort, p.timeNanos));
        while (!probes.isEmpty() && p.timeNanos - probes.peekFirst().nanos() > WINDOW_NANOS) {
            probes.pollFirst();
        }
        Set<Integer> portsOnTarget = new HashSet<>();
        Set<String> hostsOnPort = new HashSet<>();
        for (Probe probe : probes) {
            if (probe.target().equals(p.destination)) {
                portsOnTarget.add(probe.port());
            }
            if (probe.port() == p.destinationPort) {
                hostsOnPort.add(probe.target());
            }
        }
        String protocol = p.tcp() ? "TCP" : "UDP";
        boolean ours = context.local(p.source);
        Severity severity = ours ? Severity.INFO : Watcher.Context.privateAddress(p.source) ? Severity.MEDIUM : Severity.HIGH;
        String advice = ours ? "This computer is scanning: TerraScope's Scanner or another tool you started. Nothing to do if that was you."
                : Watcher.Context.privateAddress(p.source)
                ? "A device on your own network is mapping it. If it is not your own tool, find the device at " + p.source + "."
                : "Someone on the internet is probing you. Make sure your router does not forward these ports.";
        if (portsOnTarget.size() >= PORTS && fresh("scan|" + key + "|" + p.destination, p.timeNanos)) {
            sink.raise(new Finding(id(), SID_SCAN, p.source + ">" + p.destination,
                    ours ? "This computer scanned the ports of " + p.destination : "Port scan from " + p.source,
                    "Network scan", severity, protocol, p.source, -1, p.destination, -1, p.timeNanos,
                    p.source + " tried " + portsOnTarget.size() + " " + protocol + " ports of " + p.destination
                            + " within a minute.",
                    PORTS + " or more different " + protocol + " ports of one host from one source in 60 seconds.", advice));
        }
        if (hostsOnPort.size() >= HOSTS && fresh("sweep|" + key + "|" + p.destinationPort, p.timeNanos)) {
            sink.raise(new Finding(id(), SID_SWEEP, p.source + ">" + p.destinationPort,
                    ours ? "This computer swept port " + p.destinationPort + " across the network"
                            : "Sweep of port " + p.destinationPort + " from " + p.source,
                    "Network scan", severity, protocol, p.source, -1, "", p.destinationPort, p.timeNanos,
                    p.source + " tried " + protocol + " port " + p.destinationPort + " on " + hostsOnPort.size()
                            + " hosts within a minute.",
                    "One port on " + HOSTS + " or more hosts from one source in 60 seconds.", advice));
        }
    }

    /** At most one finding per scan and minute, so a long scan does not flood the engine. */
    private boolean fresh(String key, long nanos) {
        Long last = reported.get(key);
        if (last != null && nanos - last < WINDOW_NANOS) {
            return false;
        }
        reported.put(key, nanos);
        return true;
    }

    private static boolean multicast(String address) {
        return address != null && (address.startsWith("224.") || address.startsWith("239.")
                || address.equals("255.255.255.255") || address.endsWith(".255") || address.toLowerCase().startsWith("ff"));
    }
}
