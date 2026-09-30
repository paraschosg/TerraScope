package com.terrascope.demo;

import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.EndpointStat;
import com.terrascope.model.capture.IoBucket;
import com.terrascope.model.capture.ProtocolNode;
import com.terrascope.model.capture.StreamChunk;
import com.terrascope.model.capture.StreamTranscript;
import com.terrascope.service.CaptureAnalysis;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureException.Kind;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * Statistics over the packets of a sample session as they are now. Walks the store on the
 * calling thread; call off the JavaFX thread. Thread-safe.
 */
final class SampleAnalysis implements CaptureAnalysis {

    private static final int MAX_BUCKETS = 2_000;

    private final SamplePacketStore store;
    private final Supplier<CaptureSummary> summary;

    SampleAnalysis(SamplePacketStore store, Supplier<CaptureSummary> summary) {
        this.store = store;
        this.summary = summary;
    }

    @Override
    public ProtocolNode protocolHierarchy(String displayFilter) throws CaptureException {
        DisplayFilter filter = parse(displayFilter);
        Node root = new Node("Frames");
        int size = store.size();
        for (int index = 0; index < size; index++) {
            SamplePacketStore.Packet packet = store.packet(index);
            if (!filter.everything() && !filter.matches(packet)) {
                continue;
            }
            int length = packet.originalLength;
            root.add(length);
            Node node = root;
            for (String title : packet.facts().protocolTitles) {
                node = node.child(title);
                node.add(length);
            }
        }
        return root.toProtocolNode();
    }

    @Override
    public List<ConversationStat> conversations(String displayFilter, int limit) throws CaptureException {
        DisplayFilter filter = parse(displayFilter);
        if (filter.everything()) {
            return store.withStatistics(statistics -> statistics.conversations(limit));
        }
        return statistics(filter).conversations(limit);
    }

    @Override
    public List<EndpointStat> endpoints(String displayFilter, int limit) throws CaptureException {
        DisplayFilter filter = parse(displayFilter);
        if (filter.everything()) {
            return store.withStatistics(statistics -> statistics.endpoints(limit));
        }
        return statistics(filter).endpoints(limit);
    }

    @Override
    public List<IoBucket> ioGraph(Duration bucket, String displayFilter) throws CaptureException {
        DisplayFilter filter = parse(displayFilter);
        long width = Math.max(1, bucket.toNanos());
        TreeMap<Long, long[]> sums = new TreeMap<>();
        long first = Long.MAX_VALUE;
        long last = Long.MIN_VALUE;
        List<long[]> matching = new ArrayList<>();
        int size = store.size();
        for (int index = 0; index < size; index++) {
            if (!filter.everything() && !filter.matches(store.packet(index))) {
                continue;
            }
            long at = store.timestamp(index);
            first = Math.min(first, at);
            last = Math.max(last, at);
            matching.add(new long[] {at, store.originalLength(index)});
        }
        if (matching.isEmpty()) {
            return List.of();
        }
        while ((last - first) / width + 1 > MAX_BUCKETS) {
            width *= 2;
        }
        for (long[] packet : matching) {
            long slot = (packet[0] - first) / width;
            long[] sum = sums.computeIfAbsent(slot, ignored -> new long[2]);
            sum[0]++;
            sum[1] += packet[1];
        }
        long count = (last - first) / width + 1;
        List<IoBucket> buckets = new ArrayList<>((int) count);
        for (long slot = 0; slot < count; slot++) {
            long[] sum = sums.getOrDefault(slot, new long[2]);
            buckets.add(new IoBucket(first + slot * width, width, sum[0], sum[1]));
        }
        return buckets;
    }

    @Override
    public StreamTranscript followStream(int packetIndex, int maxBytes) throws CaptureException {
        SamplePacketStore.Packet start = packetOrFail(packetIndex);
        StreamTracker.Stream stream = start.stream;
        if (stream == null) {
            throw noStream();
        }
        TrafficStatistics statistics = new TrafficStatistics();
        Transcript transcript = new Transcript(Math.max(0, maxBytes));
        long[] expected = {-1, -1};
        Map<Long, SamplePacketStore.Packet>[] early = newEarly();
        int size = store.size();
        for (int index = 0; index < size; index++) {
            if (store.streamId(index) != stream.id) {
                continue;
            }
            SamplePacketStore.Packet packet = store.packet(index);
            Dissection d = packet.facts();
            statistics.add(packet.timestamp, packet.originalLength, d.kind, d.source(), d.destination(), stream,
                    packet.fromA);
            if (!stream.tcp) {
                transcript.add(packet.fromA, packet.timestamp, packet.bytes, d.payloadOffset, d.payloadCaptured);
                continue;
            }
            int side = packet.fromA ? 0 : 1;
            if (d.flag(Frames.SYN)) {
                expected[side] = (d.sequence + 1) & 0xFFFF_FFFFL;
                continue;
            }
            if (d.payloadCaptured <= 0) {
                continue;
            }
            if (expected[side] < 0) {
                expected[side] = d.sequence;
            }
            deliver(packet, d, side, expected, early[side], transcript);
        }
        List<ConversationStat> conversation = statistics.conversations(1);
        return new StreamTranscript(conversation.getFirst(), transcript.chunks(), transcript.truncated);
    }

    @Override
    public String streamFilter(int packetIndex) throws CaptureException {
        SamplePacketStore.Packet packet = packetOrFail(packetIndex);
        if (packet.stream == null) {
            throw noStream();
        }
        return (packet.stream.tcp ? "tcp.stream == " : "udp.stream == ") + packet.stream.id;
    }

    @Override
    public CaptureSummary summary() {
        return summary.get();
    }

    // Internals --------------------------------------------------------------------------------

    private TrafficStatistics statistics(DisplayFilter filter) {
        TrafficStatistics statistics = new TrafficStatistics();
        int size = store.size();
        for (int index = 0; index < size; index++) {
            SamplePacketStore.Packet packet = store.packet(index);
            if (!filter.matches(packet)) {
                continue;
            }
            Dissection d = packet.facts();
            statistics.add(packet.timestamp, packet.originalLength, d.kind, d.source(), d.destination(), packet.stream,
                    packet.fromA);
        }
        return statistics;
    }

    /** Hands over the new bytes of a segment, and any segment that was waiting for them. */
    private static void deliver(SamplePacketStore.Packet packet, Dissection d, int side, long[] expected,
                                Map<Long, SamplePacketStore.Packet> early, Transcript transcript) {
        long offset = (int) ((d.sequence - expected[side]) & 0xFFFF_FFFFL);
        if (offset > 0 && offset < 0x8000_0000L) {
            early.putIfAbsent(d.sequence, packet);
            return;
        }
        long skip = -(int) ((d.sequence - expected[side]) & 0xFFFF_FFFFL);
        if (skip >= d.payloadCaptured) {
            return;
        }
        transcript.add(packet.fromA, packet.timestamp, packet.bytes, d.payloadOffset + (int) skip,
                d.payloadCaptured - (int) skip);
        expected[side] = (d.sequence + d.payloadCaptured) & 0xFFFF_FFFFL;
        SamplePacketStore.Packet waiting = early.remove(expected[side]);
        if (waiting != null) {
            deliver(waiting, waiting.facts(), side, expected, early, transcript);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<Long, SamplePacketStore.Packet>[] newEarly() {
        return new Map[] {new LinkedHashMap<>(), new LinkedHashMap<>()};
    }

    private SamplePacketStore.Packet packetOrFail(int packetIndex) throws CaptureException {
        if (packetIndex < 0 || packetIndex >= store.size()) {
            throw new CaptureException(Kind.NO_STREAM, "There is no packet number " + (packetIndex + 1) + ".",
                    "Pick a packet from the list.");
        }
        return store.packet(packetIndex);
    }

    private static CaptureException noStream() {
        return new CaptureException(Kind.NO_STREAM, "This packet is not part of a TCP or UDP conversation.",
                "Pick a TCP or UDP packet to follow its conversation.");
    }

    static DisplayFilter parse(String displayFilter) throws CaptureException {
        try {
            return DisplayFilter.parse(displayFilter);
        } catch (DisplayFilter.FilterException e) {
            throw new CaptureException(Kind.INVALID_DISPLAY_FILTER, e.getMessage(),
                    "Check the filter; the problem is at character " + (e.position + 1) + ".");
        }
    }

    /** Payload in order, merged into chunks per direction, cut at the byte limit. */
    private static final class Transcript {
        private final int limit;
        private final List<StreamChunk> chunks = new ArrayList<>();
        private ByteArrayOutputStream current;
        private boolean currentFromA;
        private long currentAt;
        private int total;
        boolean truncated;

        Transcript(int limit) {
            this.limit = limit;
        }

        void add(boolean fromA, long at, byte[] bytes, int offset, int length) {
            if (offset < 0 || length <= 0) {
                return;
            }
            if (total >= limit) {
                truncated = true;
                return;
            }
            int take = Math.min(length, limit - total);
            if (take < length) {
                truncated = true;
            }
            if (current == null || currentFromA != fromA) {
                flush();
                current = new ByteArrayOutputStream(Math.max(64, take));
                currentFromA = fromA;
                currentAt = at;
            }
            current.write(bytes, offset, take);
            total += take;
        }

        List<StreamChunk> chunks() {
            flush();
            return List.copyOf(chunks);
        }

        private void flush() {
            if (current != null && current.size() > 0) {
                chunks.add(new StreamChunk(currentFromA, currentAt, current.toByteArray()));
            }
            current = null;
        }
    }

    /** A node of the protocol hierarchy while it is being counted. */
    private static final class Node {
        final String name;
        long packets;
        long bytes;
        final Map<String, Node> children = new LinkedHashMap<>();

        Node(String name) {
            this.name = name;
        }

        void add(long length) {
            packets++;
            bytes += length;
        }

        Node child(String title) {
            return children.computeIfAbsent(title, Node::new);
        }

        ProtocolNode toProtocolNode() {
            List<ProtocolNode> nested = children.values().stream()
                    .map(Node::toProtocolNode)
                    .sorted(Comparator.comparingLong(ProtocolNode::bytes).reversed())
                    .toList();
            return new ProtocolNode(name, packets, bytes, nested);
        }
    }
}
