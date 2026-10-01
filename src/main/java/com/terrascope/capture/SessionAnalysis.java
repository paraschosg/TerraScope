package com.terrascope.capture;

import com.terrascope.capture.analysis.Statistics;
import com.terrascope.capture.analysis.StreamFollower;
import com.terrascope.capture.dissect.Address;
import com.terrascope.capture.dissect.FieldKey;
import com.terrascope.capture.filter.DisplayFilter;
import com.terrascope.capture.filter.FilterSyntaxException;
import com.terrascope.capture.store.Conversation;
import com.terrascope.capture.store.Packets;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.EndpointStat;
import com.terrascope.model.capture.IoBucket;
import com.terrascope.model.capture.ProtocolNode;
import com.terrascope.model.capture.StreamTranscript;
import com.terrascope.service.CaptureAnalysis;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureException.Kind;

import java.time.Duration;
import java.util.List;

/** The statistics of one session, over the packets stored when each call starts. */
final class SessionAnalysis implements CaptureAnalysis {

    private final PacketSession session;
    private final Packets packets;

    SessionAnalysis(PacketSession session, Packets packets) {
        this.session = session;
        this.packets = packets;
    }

    private static DisplayFilter compile(String displayFilter) throws CaptureException {
        try {
            return DisplayFilter.compile(displayFilter);
        } catch (FilterSyntaxException e) {
            throw new CaptureException(Kind.INVALID_DISPLAY_FILTER, e.getMessage(), "Correct the display filter.");
        }
    }

    @Override
    public ProtocolNode protocolHierarchy(String displayFilter) throws CaptureException {
        return Statistics.protocolHierarchy(packets, compile(displayFilter));
    }

    @Override
    public List<ConversationStat> conversations(String displayFilter, int limit) throws CaptureException {
        return Statistics.conversations(packets, compile(displayFilter), limit);
    }

    @Override
    public List<EndpointStat> endpoints(String displayFilter, int limit) throws CaptureException {
        return Statistics.endpoints(packets, compile(displayFilter), limit);
    }

    @Override
    public List<IoBucket> ioGraph(Duration bucket, String displayFilter) throws CaptureException {
        long width = bucket == null || bucket.isNegative() || bucket.isZero() ? 1_000_000_000L : saturatedNanos(bucket);
        return Statistics.ioGraph(packets, compile(displayFilter), width);
    }

    private static long saturatedNanos(Duration duration) {
        try {
            return duration.toNanos();
        } catch (ArithmeticException tooLong) {
            return Long.MAX_VALUE;
        }
    }

    @Override
    public StreamTranscript followStream(int packetIndex, int maxBytes) throws CaptureException {
        return StreamFollower.follow(packets, conversationOf(packetIndex), maxBytes);
    }

    private int conversationOf(int packetIndex) throws CaptureException {
        if (packetIndex < 0 || packetIndex >= packets.size()) {
            throw new CaptureException(Kind.NO_STREAM, "There is no packet " + (packetIndex + 1), "");
        }
        int id = packets.conversationId(packetIndex);
        if (id < 0) {
            throw new CaptureException(Kind.NO_STREAM, "Packet " + (packetIndex + 1)
                    + " belongs to no TCP or UDP conversation", "Choose a TCP or UDP packet.");
        }
        return id;
    }

    /**
     * {@code tcp.stream == n} or {@code udp.stream == n} for TCP and UDP; for other packets the
     * pair of addresses they travel between.
     */
    @Override
    public String streamFilter(int packetIndex) throws CaptureException {
        if (packetIndex >= 0 && packetIndex < packets.size() && packets.conversationId(packetIndex) < 0) {
            int source = packets.source(packetIndex);
            int destination = packets.destination(packetIndex);
            if (source >= 0 && destination >= 0) {
                return pair(packets.address(source), packets.address(destination));
            }
        }
        Conversation conversation = packets.conversation(conversationOf(packetIndex));
        FieldKey key = conversation.tcp() ? FieldKey.TCP_STREAM : FieldKey.UDP_STREAM;
        return key.equalTo(conversation.stream());
    }

    private static String pair(Address a, Address b) {
        FieldKey key = switch (a.kind()) {
            case IPV4 -> FieldKey.IP_ADDR;
            case IPV6 -> FieldKey.IPV6_ADDR;
            default -> FieldKey.ETH_ADDR;
        };
        return key.equalTo(a) + " && " + key.equalTo(b);
    }

    @Override
    public CaptureSummary summary() {
        return session.summary();
    }
}
