package com.terrascope.model.capture;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * What is remembered of a capture session: counts and names, never packet contents.
 *
 * @param sourceName        adapter name, or file name for an opened file
 * @param live              false for an opened file
 * @param packetsByProtocol packets per protocol shown in the packet list
 * @param topTalkers        addresses by bytes, at most 10
 * @param topConversations  by bytes, at most 10
 * @param savedFile         path the user saved the capture to, or null
 */
public record CaptureSummary(
        String sessionId,
        String sourceName,
        boolean live,
        String captureFilter,
        Instant startedAt,
        Instant stoppedAt,
        long packets,
        long bytes,
        long dropped,
        Map<ProtocolKind, Long> packetsByProtocol,
        List<Talker> topTalkers,
        List<ConversationStat> topConversations,
        String savedFile,
        CaptureStopReason stopReason) {

    public CaptureSummary {
        packetsByProtocol = Map.copyOf(packetsByProtocol);
        topTalkers = List.copyOf(topTalkers);
        topConversations = List.copyOf(topConversations);
    }

    public Duration duration() {
        return Duration.between(startedAt, stoppedAt);
    }
}
