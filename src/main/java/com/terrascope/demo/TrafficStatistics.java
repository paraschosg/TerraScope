package com.terrascope.demo;

import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.EndpointStat;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.Talker;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Running totals over packets: per protocol, per address and per conversation. Feeds the
 * capture summary, the statistics of a session and the sample capture history alike, so that
 * all three agree. Sizes are bytes on the wire. Not thread-safe.
 */
final class TrafficStatistics {

    private static final class Conversation {
        final String addressA;
        final int portA;
        final String addressB;
        final int portB;
        ProtocolKind protocol;
        final boolean transportOnly;
        long packetsAToB;
        long packetsBToA;
        long bytesAToB;
        long bytesBToA;
        final long firstSeenNanos;
        long lastSeenNanos;

        Conversation(String addressA, int portA, String addressB, int portB, ProtocolKind protocol, long at) {
            this.addressA = addressA;
            this.portA = portA;
            this.addressB = addressB;
            this.portB = portB;
            this.protocol = protocol;
            this.transportOnly = protocol == ProtocolKind.TCP || protocol == ProtocolKind.UDP;
            this.firstSeenNanos = at;
            this.lastSeenNanos = at;
        }

        ConversationStat toStat() {
            return new ConversationStat(addressA, portA, addressB, portB, protocol, packetsAToB, packetsBToA,
                    bytesAToB, bytesBToA, firstSeenNanos, lastSeenNanos);
        }
    }

    private static final class Endpoint {
        long packetsSent;
        long packetsReceived;
        long bytesSent;
        long bytesReceived;
    }

    private final Map<ProtocolKind, Long> packetsByProtocol = new EnumMap<>(ProtocolKind.class);
    private final Map<ProtocolKind, Long> bytesByProtocol = new EnumMap<>(ProtocolKind.class);
    private final Map<String, Endpoint> endpoints = new HashMap<>();
    private final Map<Object, Conversation> conversations = new HashMap<>();
    private long packets;
    private long bytes;
    private long firstNanos = Long.MAX_VALUE;
    private long lastNanos = Long.MIN_VALUE;

    /**
     * @param stream the packet's TCP or UDP conversation, or null
     */
    void add(long timestampNanos, int wireLength, ProtocolKind kind, String source, String destination,
             StreamTracker.Stream stream, boolean fromA) {
        packets++;
        bytes += wireLength;
        firstNanos = Math.min(firstNanos, timestampNanos);
        lastNanos = Math.max(lastNanos, timestampNanos);
        packetsByProtocol.merge(kind, 1L, Long::sum);
        bytesByProtocol.merge(kind, (long) wireLength, Long::sum);
        if (source.isEmpty() || destination.isEmpty()) {
            return;
        }
        Endpoint sender = endpoints.computeIfAbsent(source, ignored -> new Endpoint());
        sender.packetsSent++;
        sender.bytesSent += wireLength;
        Endpoint receiver = endpoints.computeIfAbsent(destination, ignored -> new Endpoint());
        receiver.packetsReceived++;
        receiver.bytesReceived += wireLength;

        Conversation conversation;
        boolean aToB;
        if (stream != null) {
            conversation = conversations.computeIfAbsent(stream.id, ignored -> new Conversation(stream.addressA,
                    stream.portA, stream.addressB, stream.portB, stream.tcp ? ProtocolKind.TCP : ProtocolKind.UDP,
                    timestampNanos));
            aToB = fromA;
            if (conversation.transportOnly && conversation.protocol != kind
                    && kind != ProtocolKind.TCP && kind != ProtocolKind.UDP) {
                conversation.protocol = kind;
            }
        } else {
            boolean ordered = source.compareTo(destination) <= 0;
            String key = family(kind) + "|" + (ordered ? source + "|" + destination : destination + "|" + source);
            conversation = conversations.computeIfAbsent(key,
                    ignored -> new Conversation(source, -1, destination, -1, kind, timestampNanos));
            aToB = conversation.addressA.equals(source);
        }
        if (aToB) {
            conversation.packetsAToB++;
            conversation.bytesAToB += wireLength;
        } else {
            conversation.packetsBToA++;
            conversation.bytesBToA += wireLength;
        }
        conversation.lastSeenNanos = Math.max(conversation.lastSeenNanos, timestampNanos);
    }

    long packets() {
        return packets;
    }

    long bytes() {
        return bytes;
    }

    /** Nanoseconds since the epoch; -1 when there are no packets. */
    long firstNanos() {
        return packets == 0 ? -1 : firstNanos;
    }

    long lastNanos() {
        return packets == 0 ? -1 : lastNanos;
    }

    Map<ProtocolKind, Long> packetsByProtocol() {
        return Map.copyOf(packetsByProtocol);
    }

    Map<ProtocolKind, Long> bytesByProtocol() {
        return Map.copyOf(bytesByProtocol);
    }

    /** Largest first by bytes. */
    List<ConversationStat> conversations(int limit) {
        return conversations.values().stream()
                .map(Conversation::toStat)
                .sorted(Comparator.comparingLong(ConversationStat::bytes).reversed()
                        .thenComparingLong(ConversationStat::firstSeenNanos))
                .limit(Math.max(0, limit))
                .toList();
    }

    /** Largest first by bytes. */
    List<EndpointStat> endpoints(int limit) {
        return endpoints.entrySet().stream()
                .map(entry -> new EndpointStat(entry.getKey(), entry.getValue().packetsSent,
                        entry.getValue().packetsReceived, entry.getValue().bytesSent, entry.getValue().bytesReceived))
                .sorted(Comparator.comparingLong(EndpointStat::bytes).reversed().thenComparing(EndpointStat::address))
                .limit(Math.max(0, limit))
                .toList();
    }

    /** Addresses by bytes sent plus received, largest first. */
    List<Talker> talkers(int limit) {
        return endpoints(limit).stream().map(stat -> new Talker(stat.address(), stat.packets(), stat.bytes())).toList();
    }

    /**
     * What is remembered of a session with these totals.
     *
     * @param stopReason null while the session runs
     */
    com.terrascope.model.capture.CaptureSummary toSummary(String sessionId, String sourceName, boolean live,
                                                          String captureFilter, java.time.Instant startedAt,
                                                          java.time.Instant stoppedAt, long dropped, String savedFile,
                                                          com.terrascope.model.capture.CaptureStopReason stopReason) {
        return new com.terrascope.model.capture.CaptureSummary(sessionId, sourceName, live,
                captureFilter == null ? "" : captureFilter, startedAt, stoppedAt,
                packets == 0 ? null : instant(firstNanos), packets == 0 ? null : instant(lastNanos), packets, bytes,
                dropped, packetsByProtocol(), bytesByProtocol(), talkers(10), conversations(10), savedFile, stopReason);
    }

    static java.time.Instant instant(long nanos) {
        return java.time.Instant.ofEpochSecond(Math.floorDiv(nanos, 1_000_000_000L),
                Math.floorMod(nanos, 1_000_000_000L));
    }

    private static String family(ProtocolKind kind) {
        return switch (kind) {
            case ARP -> "arp";
            case ICMP, ICMPV6, IGMP -> "control";
            default -> "ip";
        };
    }
}
