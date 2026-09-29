package com.terrascope.service;

import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.EndpointStat;
import com.terrascope.model.capture.IoBucket;
import com.terrascope.model.capture.ProtocolNode;
import com.terrascope.model.capture.StreamTranscript;

import java.time.Duration;
import java.util.List;

/**
 * Statistics over the packets of a session as they are now. Every method walks packets and must be
 * called off the JavaFX thread. {@code displayFilter} blank = all packets.
 */
public interface CaptureAnalysis {

    /** Root node "Frames" with the protocols nested below it. */
    ProtocolNode protocolHierarchy(String displayFilter) throws CaptureException;

    /** Largest first by bytes. */
    List<ConversationStat> conversations(String displayFilter, int limit) throws CaptureException;

    /** Largest first by bytes. */
    List<EndpointStat> endpoints(String displayFilter, int limit) throws CaptureException;

    /**
     * Consecutive buckets from the first to the last packet; empty buckets included. When the span
     * needs more than 2,000 buckets of the requested width, the width is doubled until it fits;
     * {@link IoBucket#widthNanos()} is the width used.
     */
    List<IoBucket> ioGraph(Duration bucket, String displayFilter) throws CaptureException;

    /**
     * The TCP or UDP conversation the packet belongs to, payload in order.
     *
     * @param maxBytes stop after this much payload
     * @throws CaptureException with kind NO_STREAM when the packet is neither TCP nor UDP
     */
    StreamTranscript followStream(int packetIndex, int maxBytes) throws CaptureException;

    /** The display filter that selects the conversation of this packet, e.g. for "Follow stream". */
    String streamFilter(int packetIndex) throws CaptureException;

    /** What gets recorded for the account, as of now. */
    CaptureSummary summary();
}
