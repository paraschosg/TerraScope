package com.terrascope.capture.analysis;

import com.terrascope.capture.dissect.Frame;
import com.terrascope.capture.store.Conversation;
import com.terrascope.capture.store.Packets;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.StreamChunk;
import com.terrascope.model.capture.StreamTranscript;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The payload of one TCP or UDP conversation in order. UDP datagrams come in arrival order, one
 * chunk each. TCP segments are put in sequence order per direction, relative to the first sequence
 * number of that direction (so the 32-bit wrap does not matter); bytes seen before, as in
 * retransmissions and overlapping segments, are skipped, and missing bytes are left out. The two
 * directions are then interleaved by the arrival time of the segments that delivered the bytes,
 * never reordering one direction, and consecutive bytes of one direction form one chunk.
 */
public final class StreamFollower {

    /** Payload collected at most, beyond the requested bytes, for segments that arrive out of order. */
    private static final int SLACK = 1 << 20;

    private record Segment(boolean fromA, long start, int arrival, long time, byte[] data) {
    }

    private record Piece(boolean fromA, int arrival, long time, byte[] data, int from, int length) {
    }

    private StreamFollower() {
    }

    /**
     * @param conversationId an id from {@link Packets#conversationId}
     * @param maxBytes       payload to return at most
     */
    public static StreamTranscript follow(Packets packets, int conversationId, int maxBytes) {
        Conversation conversation = packets.conversation(conversationId);
        int limit = Math.max(0, maxBytes);
        long budget = (long) limit * 2 + SLACK;
        List<Segment> segments = new ArrayList<>();
        long collected = 0;
        boolean cut = false;
        long[] packetCounts = new long[2];
        long[] byteCounts = new long[2];
        long first = Long.MAX_VALUE;
        long last = Long.MIN_VALUE;
        ProtocolKind protocol = conversation.tcp() ? ProtocolKind.TCP : ProtocolKind.UDP;
        int size = packets.size();
        for (int index = 0; index < size; index++) {
            if (packets.conversationId(index) != conversationId) {
                continue;
            }
            boolean fromA = packets.sentByA(index);
            long time = packets.timestampNanos(index);
            packetCounts[fromA ? 0 : 1]++;
            byteCounts[fromA ? 0 : 1] += packets.originalLength(index);
            first = Math.min(first, time);
            last = Math.max(last, time);
            ProtocolKind kind = packets.kind(index);
            if (protocol == ProtocolKind.TCP || protocol == ProtocolKind.UDP) {
                protocol = kind == ProtocolKind.IPV4 || kind == ProtocolKind.IPV6 || kind == ProtocolKind.OTHER
                        ? protocol : kind;
            }
            if (collected > budget) {
                cut = true;
                continue;
            }
            Frame frame = packets.frame(index, null);
            int length = frame.payloadCaptured();
            if (frame.payloadOffset() < 0 || length <= 0) {
                continue;
            }
            byte[] data = frame.bytes().copy(frame.payloadOffset(), length);
            long start = 0;
            if (conversation.tcp()) {
                int firstByte = conversation.sequence().base(fromA) + 1;
                int sequence = frame.tcpSequence() + ((frame.tcpFlags() & Frame.TCP_SYN) != 0 ? 1 : 0);
                start = sequence - firstByte;
            }
            segments.add(new Segment(fromA, start, index, time, data));
            collected += length;
        }
        ConversationStat stat = new ConversationStat(packets.addressText(conversation.addressA()),
                conversation.portA(), packets.addressText(conversation.addressB()), conversation.portB(), protocol,
                packetCounts[0], packetCounts[1], byteCounts[0], byteCounts[1],
                first == Long.MAX_VALUE ? 0 : first, last == Long.MIN_VALUE ? 0 : last);
        List<Piece> pieces = conversation.tcp() ? reassemble(segments) : datagrams(segments);
        return transcript(stat, pieces, limit, cut, !conversation.tcp());
    }

    private static List<Piece> datagrams(List<Segment> segments) {
        List<Piece> pieces = new ArrayList<>(segments.size());
        for (Segment segment : segments) {
            pieces.add(new Piece(segment.fromA(), segment.arrival(), segment.time(), segment.data(), 0,
                    segment.data().length));
        }
        return pieces;
    }

    private static List<Piece> reassemble(List<Segment> segments) {
        List<Piece> a = direction(segments, true);
        List<Piece> b = direction(segments, false);
        List<Piece> merged = new ArrayList<>(a.size() + b.size());
        int i = 0;
        int k = 0;
        while (i < a.size() || k < b.size()) {
            boolean takeA = k == b.size() || i < a.size() && earlier(a.get(i), b.get(k));
            merged.add(takeA ? a.get(i++) : b.get(k++));
        }
        return merged;
    }

    private static boolean earlier(Piece left, Piece right) {
        return left.time() < right.time() || left.time() == right.time() && left.arrival() < right.arrival();
    }

    private static List<Piece> direction(List<Segment> segments, boolean fromA) {
        List<Segment> sorted = segments.stream()
                .filter(segment -> segment.fromA() == fromA)
                .sorted(Comparator.comparingLong(Segment::start).thenComparingInt(Segment::arrival))
                .toList();
        List<Piece> pieces = new ArrayList<>();
        long next = Long.MIN_VALUE;
        long time = Long.MIN_VALUE;
        int arrival = -1;
        for (Segment segment : sorted) {
            long end = segment.start() + segment.data().length;
            if (end <= next) {
                continue;
            }
            long from = Math.max(segment.start(), next);
            time = Math.max(time, segment.time());
            arrival = Math.max(arrival, segment.arrival());
            int skip = (int) (from - segment.start());
            pieces.add(new Piece(fromA, arrival, time, segment.data(), skip, segment.data().length - skip));
            next = end;
        }
        return pieces;
    }

    private static StreamTranscript transcript(ConversationStat stat, List<Piece> pieces, int limit, boolean cut,
                                               boolean datagrams) {
        List<StreamChunk> chunks = new ArrayList<>();
        ByteArrayOutputStream current = new ByteArrayOutputStream();
        boolean currentFromA = false;
        long currentTime = 0;
        long total = 0;
        boolean truncated = cut;
        for (Piece piece : pieces) {
            if (total >= limit) {
                truncated = true;
                break;
            }
            int length = (int) Math.min(piece.length(), limit - total);
            truncated |= length < piece.length();
            boolean joins = !datagrams && current.size() > 0 && currentFromA == piece.fromA();
            if (!joins && current.size() > 0) {
                chunks.add(new StreamChunk(currentFromA, currentTime, current.toByteArray()));
                current.reset();
            }
            if (current.size() == 0) {
                currentFromA = piece.fromA();
                currentTime = piece.time();
            }
            current.write(piece.data(), piece.from(), length);
            total += length;
        }
        if (current.size() > 0) {
            chunks.add(new StreamChunk(currentFromA, currentTime, current.toByteArray()));
        }
        return new StreamTranscript(stat, chunks, truncated);
    }
}
