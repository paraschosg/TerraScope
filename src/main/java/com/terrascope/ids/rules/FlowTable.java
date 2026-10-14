package com.terrascope.ids.rules;

import com.terrascope.ids.packet.Packet;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Light connection tracking for {@code flow:} and {@code flowbits}: which side is the client (the one
 * that sent the SYN, or for traffic first seen mid-way the side with the higher port), whether the
 * TCP handshake completed, and the flowbits set on the flow. Bounded: the oldest flows are forgotten
 * first, idle ones after {@link #IDLE_NANOS}. Not thread-safe: the engine thread owns it.
 */
public final class FlowTable {

    static final int MAX_FLOWS = 65_536;
    static final long IDLE_NANOS = 10L * 60 * 1_000_000_000L;

    /** One flow's state. */
    public static final class Flow {
        final String clientAddress;
        final int clientPort;
        boolean synSeen;
        boolean synAckSeen;
        boolean established;
        long lastNanos;
        final Set<String> bits = new HashSet<>();

        Flow(String clientAddress, int clientPort) {
            this.clientAddress = clientAddress;
            this.clientPort = clientPort;
        }

        public boolean established() {
            return established;
        }

        public Set<String> bits() {
            return bits;
        }
    }

    /** The flow of a packet and which way the packet goes. */
    public record Position(Flow flow, boolean toServer) {
    }

    private final Map<String, Flow> flows = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Flow> eldest) {
            return size() > MAX_FLOWS;
        }
    };

    /** Updates the flow with the packet; null for packets without transport ports. */
    public Position track(Packet p) {
        if (!p.ip() || p.sourcePort < 0 || p.destinationPort < 0) {
            return null;
        }
        String a = p.source + "|" + p.sourcePort;
        String b = p.destination + "|" + p.destinationPort;
        String key = p.protocol + "/" + (a.compareTo(b) <= 0 ? a + "/" + b : b + "/" + a);
        Flow flow = flows.get(key);
        if (flow != null && p.timeNanos - flow.lastNanos > IDLE_NANOS) {
            flows.remove(key);
            flow = null;
        }
        if (flow == null) {
            boolean sourceIsClient;
            if (p.tcp() && p.flag(Packet.SYN) && !p.flag(Packet.ACK)) {
                sourceIsClient = true;
            } else if (p.tcp() && p.flag(Packet.SYN) && p.flag(Packet.ACK)) {
                sourceIsClient = false;
            } else {
                sourceIsClient = p.sourcePort >= p.destinationPort;
            }
            flow = sourceIsClient ? new Flow(p.source, p.sourcePort) : new Flow(p.destination, p.destinationPort);
            flows.put(key, flow);
        }
        flow.lastNanos = p.timeNanos;
        boolean toServer = p.source.equals(flow.clientAddress) && p.sourcePort == flow.clientPort;
        if (p.tcp()) {
            if (p.flag(Packet.SYN) && !p.flag(Packet.ACK) && toServer) {
                flow.synSeen = true;
            } else if (p.flag(Packet.SYN) && p.flag(Packet.ACK) && !toServer) {
                flow.synAckSeen = true;
            } else if (p.flag(Packet.ACK) && toServer && flow.synAckSeen) {
                flow.established = true;
            } else if (!flow.synSeen && !flow.synAckSeen && p.payloadLength > 0) {
                // First seen mid-way: data flowing means the connection is up.
                flow.established = true;
            }
            if (p.flag(Packet.RST) || p.flag(Packet.FIN)) {
                // Keep the state for the rest of the teardown; it ages out.
                flow.lastNanos = p.timeNanos;
            }
        } else {
            flow.established = true;
        }
        return new Position(flow, toServer);
    }

    public int size() {
        return flows.size();
    }
}
