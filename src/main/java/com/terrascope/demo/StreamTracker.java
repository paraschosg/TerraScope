package com.terrascope.demo;

import com.terrascope.model.capture.PacketNote;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Follows the TCP and UDP conversations of a capture as packets arrive: numbers them, remembers
 * initial sequence numbers, window scales and QUIC connection id lengths, and notices what a
 * packet analyser notes about a packet (retransmission, duplicate acknowledgement, zero window).
 * Packets must be tracked in capture order. Not thread-safe.
 */
final class StreamTracker {

    /** One conversation; side 0 is A, the endpoint that sent the first packet seen. */
    static final class Stream {
        final int id;
        final boolean tcp;
        final String addressA;
        final int portA;
        final String addressB;
        final int portB;
        final long[] base = {-1, -1};
        final int[] shift = {-1, -1};
        final int[] quicIdLength = {-1, -1};
        final long[] highest = {-1, -1};
        final long[] lastAck = {-1, -1};
        final int[] lastWindow = {-1, -1};
        boolean finished;

        Stream(int id, boolean tcp, String addressA, int portA, String addressB, int portB) {
            this.id = id;
            this.tcp = tcp;
            this.addressA = addressA;
            this.portA = portA;
            this.addressB = addressB;
            this.portB = portB;
        }

        StreamContext context(boolean fromA) {
            int side = fromA ? 0 : 1;
            int other = 1 - side;
            int windowShift = shift[0] >= 0 && shift[1] >= 0 ? shift[side] : -1;
            return new StreamContext(id, tcp, fromA, base[side], base[other], windowShift, quicIdLength[other]);
        }
    }

    /** Where a packet belongs; {@code streamId} is -1 for packets without ports. */
    record Assignment(int streamId, boolean fromA, int notes) {
    }

    static final Assignment NONE = new Assignment(-1, true, 0);

    private final Map<String, Stream> byKey = new HashMap<>();
    private final List<Stream> streams = new ArrayList<>();

    Assignment track(Dissection d) {
        int notes = plainNotes(d);
        if ((!d.tcp && !d.udp) || d.sourcePort < 0 || d.networkSource == null) {
            return new Assignment(-1, true, notes);
        }
        String forward = key(d.tcp, d.networkSource, d.sourcePort, d.networkDestination, d.destinationPort);
        String backward = key(d.tcp, d.networkDestination, d.destinationPort, d.networkSource, d.sourcePort);
        Stream stream = byKey.get(forward);
        boolean fromA = true;
        if (stream == null) {
            stream = byKey.get(backward);
            fromA = false;
        }
        boolean opening = d.tcp && d.flag(Frames.SYN) && !d.flag(Frames.ACK);
        if (stream != null && opening && stream.finished) {
            stream = null;
        }
        if (stream == null) {
            stream = new Stream(streams.size(), d.tcp, d.networkSource, d.sourcePort, d.networkDestination,
                    d.destinationPort);
            streams.add(stream);
            byKey.put(forward, stream);
            fromA = true;
        }
        if (d.tcp) {
            notes |= tcpNotes(stream, fromA ? 0 : 1, d);
        } else if (d.quicSourceIdLength >= 0) {
            stream.quicIdLength[fromA ? 0 : 1] = d.quicSourceIdLength;
        }
        return new Assignment(stream.id, fromA, notes);
    }

    Stream stream(int id) {
        return id < 0 || id >= streams.size() ? null : streams.get(id);
    }

    StreamContext context(int streamId, boolean fromA) {
        Stream stream = stream(streamId);
        return stream == null ? null : stream.context(fromA);
    }

    int streamCount() {
        return streams.size();
    }

    static int mask(PacketNote note) {
        return 1 << note.ordinal();
    }

    static boolean has(int notes, PacketNote note) {
        return (notes & mask(note)) != 0;
    }

    /** Notes that follow from the packet alone. */
    static int plainNotes(Dissection d) {
        int notes = 0;
        if (d.tcp) {
            if (d.flag(Frames.SYN)) {
                notes |= mask(PacketNote.TCP_SYN);
            }
            if (d.flag(Frames.FIN)) {
                notes |= mask(PacketNote.TCP_FIN);
            }
            if (d.flag(Frames.RST)) {
                notes |= mask(PacketNote.TCP_RESET);
            }
        }
        if ((d.ipVersion == 4 && d.icmpType == 3 && d.has("icmp")) || (d.has("icmpv6") && d.icmpType == 1)) {
            notes |= mask(PacketNote.ICMP_UNREACHABLE);
        }
        if (d.dnsResponse && d.dnsResponseCode > 0) {
            notes |= mask(PacketNote.DNS_ERROR);
        }
        if (d.httpStatus >= 400) {
            notes |= mask(PacketNote.HTTP_ERROR);
        }
        if (d.malformed) {
            notes |= mask(PacketNote.MALFORMED);
        }
        if (d.capturedLength < d.originalLength) {
            notes |= mask(PacketNote.TRUNCATED);
        }
        return notes;
    }

    private static int tcpNotes(Stream stream, int side, Dissection d) {
        int other = 1 - side;
        int notes = 0;
        boolean syn = d.flag(Frames.SYN);
        boolean fin = d.flag(Frames.FIN);
        boolean reset = d.flag(Frames.RST);
        if (syn) {
            stream.base[side] = d.sequence;
            if (d.windowScale >= 0) {
                stream.shift[side] = d.windowScale;
            }
        } else if (stream.base[side] < 0) {
            stream.base[side] = (d.sequence - 1) & 0xFFFF_FFFFL;
        }
        long length = d.transportLength + (syn ? 1 : 0) + (fin ? 1 : 0);
        long end = (d.sequence + length) & 0xFFFF_FFFFL;
        if (length > 0 && !reset) {
            if (stream.highest[side] >= 0 && !after(end, stream.highest[side])) {
                notes |= mask(PacketNote.TCP_RETRANSMISSION);
            } else {
                stream.highest[side] = end;
            }
        }
        boolean pureAck = d.flag(Frames.ACK) && length == 0 && !reset;
        if (pureAck && d.acknowledgement == stream.lastAck[side] && d.window == stream.lastWindow[side]
                && stream.highest[other] >= 0 && after(stream.highest[other], d.acknowledgement)) {
            notes |= mask(PacketNote.TCP_DUPLICATE_ACK);
        }
        if (d.window == 0 && !reset && !syn) {
            notes |= mask(PacketNote.TCP_ZERO_WINDOW);
        }
        if (d.flag(Frames.ACK)) {
            stream.lastAck[side] = d.acknowledgement;
            stream.lastWindow[side] = d.window;
        }
        if (reset || fin) {
            stream.finished = true;
        }
        return notes;
    }

    /** True when sequence number {@code a} lies after {@code b}, modulo 2^32. */
    private static boolean after(long a, long b) {
        int difference = (int) ((a - b) & 0xFFFF_FFFFL);
        return difference > 0;
    }

    private static String key(boolean tcp, String from, int fromPort, String to, int toPort) {
        return (tcp ? "t|" : "u|") + from + "|" + fromPort + "|" + to + "|" + toPort;
    }
}
