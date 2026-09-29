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
 * @param startedAt         wall clock: when capturing began or the file was opened
 * @param stoppedAt         wall clock: when it ended; for a session that still runs, the time the
 *                          summary was taken
 * @param firstPacketAt     timestamp of the first packet; null when there are none
 * @param lastPacketAt      timestamp of the last packet; null when there are none
 * @param packetsByProtocol packets per protocol shown in the packet list
 * @param bytesByProtocol   bytes on the wire per protocol shown in the packet list
 * @param topTalkers        addresses by bytes, at most 10
 * @param topConversations  by bytes, at most 10
 * @param savedFile         path the user saved the capture to, or null
 * @param stopReason        null while the session runs
 */
public record CaptureSummary(
        String sessionId,
        String sourceName,
        boolean live,
        String captureFilter,
        Instant startedAt,
        Instant stoppedAt,
        Instant firstPacketAt,
        Instant lastPacketAt,
        long packets,
        long bytes,
        long dropped,
        Map<ProtocolKind, Long> packetsByProtocol,
        Map<ProtocolKind, Long> bytesByProtocol,
        List<Talker> topTalkers,
        List<ConversationStat> topConversations,
        String savedFile,
        CaptureStopReason stopReason) {

    public CaptureSummary {
        packetsByProtocol = Map.copyOf(packetsByProtocol);
        bytesByProtocol = Map.copyOf(bytesByProtocol);
        topTalkers = List.copyOf(topTalkers);
        topConversations = List.copyOf(topConversations);
    }

    /** Time covered by the packets; zero when there are fewer than two. */
    public Duration duration() {
        if (firstPacketAt == null || lastPacketAt == null) {
            return Duration.ZERO;
        }
        return Duration.between(firstPacketAt, lastPacketAt);
    }

    public CaptureSummary withSavedFile(String file) {
        return new CaptureSummary(sessionId, sourceName, live, captureFilter, startedAt, stoppedAt,
                firstPacketAt, lastPacketAt, packets, bytes, dropped, packetsByProtocol, bytesByProtocol,
                topTalkers, topConversations, file, stopReason);
    }
}
