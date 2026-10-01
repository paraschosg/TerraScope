package com.terrascope.capture.analysis;

import com.terrascope.capture.dissect.Protocol;
import com.terrascope.capture.filter.DisplayFilter;
import com.terrascope.capture.store.Conversation;
import com.terrascope.capture.store.PacketFields;
import com.terrascope.capture.store.Packets;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.EndpointStat;
import com.terrascope.model.capture.IoBucket;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.ProtocolNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Statistics over the packets a store holds when the call starts, optionally only those that
 * match a display filter. Every method walks the in-memory columns; only filters on decoded fields
 * read packet bytes. Stateless and thread-safe.
 */
public final class Statistics {

    /** Most buckets the I/O graph returns; wider buckets are used when the span needs more. */
    public static final int MAX_BUCKETS = 2_000;

    private Statistics() {
    }

    /** Calls {@code action} with the index of every stored packet the filter selects, in order. */
    public static void forEach(Packets packets, DisplayFilter filter, IntConsumer action) {
        int size = packets.size();
        if (filter.matchesAll()) {
            for (int index = 0; index < size; index++) {
                action.accept(index);
            }
            return;
        }
        PacketFields fields = packets.fields();
        for (int index = 0; index < size; index++) {
            if (filter.matches(fields.at(index))) {
                action.accept(index);
            }
        }
    }

    private static final class Node {
        final String name;
        long packets;
        long bytes;
        final Map<Protocol, Node> children = new LinkedHashMap<>();

        Node(String name) {
            this.name = name;
        }

        ProtocolNode freeze() {
            List<ProtocolNode> frozen = children.values().stream()
                    .sorted(Comparator.comparingLong((Node node) -> node.bytes).reversed())
                    .map(Node::freeze)
                    .toList();
            return new ProtocolNode(name, packets, bytes, frozen);
        }
    }

    /** Root "Frames"; below it each protocol nested in the one that carries it. */
    public static ProtocolNode protocolHierarchy(Packets packets, DisplayFilter filter) {
        Node root = new Node("Frames");
        Protocol[] protocols = Protocol.values();
        forEach(packets, filter, index -> {
            long bytes = packets.originalLength(index);
            root.packets++;
            root.bytes += bytes;
            int mask = packets.layerMask(index);
            Node node = root;
            for (Protocol protocol : protocols) {
                if ((mask & protocol.bit()) == 0 || protocol == Protocol.PADDING
                        || protocol == Protocol.IPV6_EXTENSION) {
                    continue;
                }
                node = node.children.computeIfAbsent(protocol, key -> new Node(key.shortName()));
                node.packets++;
                node.bytes += bytes;
            }
        });
        return root.freeze();
    }

    /** Traffic between two endpoints while it is being counted. */
    private static final class Talk {
        final int addressA;
        final int portA;
        final int addressB;
        final int portB;
        ProtocolKind protocol;
        long packetsAToB;
        long packetsBToA;
        long bytesAToB;
        long bytesBToA;
        long first = Long.MAX_VALUE;
        long last = Long.MIN_VALUE;

        Talk(int addressA, int portA, int addressB, int portB, ProtocolKind protocol) {
            this.addressA = addressA;
            this.portA = portA;
            this.addressB = addressB;
            this.portB = portB;
            this.protocol = protocol;
        }

        void add(boolean fromA, long bytes, long time, ProtocolKind kind) {
            if (fromA) {
                packetsAToB++;
                bytesAToB += bytes;
            } else {
                packetsBToA++;
                bytesBToA += bytes;
            }
            first = Math.min(first, time);
            last = Math.max(last, time);
            if (transport(protocol) && !transport(kind)) {
                protocol = kind;
            }
        }

        private static boolean transport(ProtocolKind kind) {
            return kind == ProtocolKind.TCP || kind == ProtocolKind.UDP || kind == ProtocolKind.IPV4
                    || kind == ProtocolKind.IPV6 || kind == ProtocolKind.OTHER;
        }

        ConversationStat freeze(Packets packets) {
            return new ConversationStat(packets.addressText(addressA), portA, packets.addressText(addressB), portB,
                    protocol, packetsAToB, packetsBToA, bytesAToB, bytesBToA, first, last);
        }

        long bytes() {
            return bytesAToB + bytesBToA;
        }
    }

    /**
     * TCP and UDP conversations by address and port pair; every other packet with addresses counts
     * for the pair of addresses and its protocol. Largest first by bytes.
     */
    public static List<ConversationStat> conversations(Packets packets, DisplayFilter filter, int limit) {
        Map<Integer, Talk> byStream = new HashMap<>();
        Map<List<Object>, Talk> byPair = new HashMap<>();
        forEach(packets, filter, index -> {
            int source = packets.source(index);
            int destination = packets.destination(index);
            if (source < 0 || destination < 0) {
                return;
            }
            long bytes = packets.originalLength(index);
            long time = packets.timestampNanos(index);
            ProtocolKind kind = packets.kind(index);
            int id = packets.conversationId(index);
            if (id >= 0) {
                Conversation conversation = packets.conversation(id);
                Talk talk = byStream.computeIfAbsent(id, key -> new Talk(conversation.addressA(),
                        conversation.portA(), conversation.addressB(), conversation.portB(),
                        conversation.tcp() ? ProtocolKind.TCP : ProtocolKind.UDP));
                talk.add(packets.sentByA(index), bytes, time, kind);
                return;
            }
            List<Object> key = List.of(Math.min(source, destination), Math.max(source, destination), kind);
            Talk talk = byPair.computeIfAbsent(key, ignored -> new Talk(source, -1, destination, -1, kind));
            talk.add(talk.addressA == source, bytes, time, kind);
        });
        List<Talk> all = new ArrayList<>(byStream.values());
        all.addAll(byPair.values());
        return all.stream()
                .sorted(Comparator.comparingLong(Talk::bytes).reversed())
                .limit(Math.max(0, limit))
                .map(talk -> talk.freeze(packets))
                .toList();
    }

    /** Traffic per address shown in the packet list. Largest first by bytes. */
    public static List<EndpointStat> endpoints(Packets packets, DisplayFilter filter, int limit) {
        Map<Integer, long[]> counts = new HashMap<>();
        forEach(packets, filter, index -> {
            long bytes = packets.originalLength(index);
            int source = packets.source(index);
            int destination = packets.destination(index);
            if (source >= 0) {
                long[] sent = counts.computeIfAbsent(source, key -> new long[4]);
                sent[0]++;
                sent[2] += bytes;
            }
            if (destination >= 0) {
                long[] received = counts.computeIfAbsent(destination, key -> new long[4]);
                received[1]++;
                received[3] += bytes;
            }
        });
        return counts.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<Integer, long[]> entry)
                        -> entry.getValue()[2] + entry.getValue()[3]).reversed())
                .limit(Math.max(0, limit))
                .map(entry -> new EndpointStat(packets.addressText(entry.getKey()), entry.getValue()[0],
                        entry.getValue()[1], entry.getValue()[2], entry.getValue()[3]))
                .toList();
    }

    /**
     * Consecutive buckets from the earliest to the latest packet, empty ones included; the width
     * doubles until at most {@link #MAX_BUCKETS} buckets cover the span.
     */
    public static List<IoBucket> ioGraph(Packets packets, DisplayFilter filter, long widthNanos) {
        long[] span = {Long.MAX_VALUE, Long.MIN_VALUE};
        int[][] selected = {new int[1024]};
        int[] selectedCount = {0};
        forEach(packets, filter, index -> {
            long time = packets.timestampNanos(index);
            span[0] = Math.min(span[0], time);
            span[1] = Math.max(span[1], time);
            if (selectedCount[0] == selected[0].length) {
                selected[0] = Arrays.copyOf(selected[0], selected[0].length * 2);
            }
            selected[0][selectedCount[0]++] = index;
        });
        if (selectedCount[0] == 0) {
            return List.of();
        }
        long first = span[0];
        long length = Math.max(0, span[1] - first);
        long width = Math.max(1, widthNanos);
        while (length / width + 1 > MAX_BUCKETS && width <= Long.MAX_VALUE / 2) {
            width *= 2;
        }
        int count = (int) Math.min(MAX_BUCKETS, length / width + 1);
        long[] packetCounts = new long[count];
        long[] byteCounts = new long[count];
        for (int i = 0; i < selectedCount[0]; i++) {
            int index = selected[0][i];
            int bucket = (int) Math.min(count - 1, (packets.timestampNanos(index) - first) / width);
            packetCounts[bucket]++;
            byteCounts[bucket] += packets.originalLength(index);
        }
        List<IoBucket> buckets = new ArrayList<>(count);
        for (int bucket = 0; bucket < count; bucket++) {
            buckets.add(new IoBucket(first + bucket * width, width, packetCounts[bucket], byteCounts[bucket]));
        }
        return buckets;
    }

    /** Packets and bytes on the wire per protocol of the packet list. */
    public static Map<ProtocolKind, long[]> byProtocol(Packets packets) {
        Map<ProtocolKind, long[]> counts = new EnumMap<>(ProtocolKind.class);
        forEach(packets, DisplayFilter.ALL, index -> {
            long[] count = counts.computeIfAbsent(packets.kind(index), key -> new long[2]);
            count[0]++;
            count[1] += packets.originalLength(index);
        });
        return counts;
    }
}
