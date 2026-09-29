package com.terrascope.model.capture;

import java.time.Instant;
import java.util.Set;

/**
 * One row of the packet list. Created on demand from the packet store; do not hold millions.
 *
 * @param number          1-based position in the capture
 * @param timestampNanos  nanoseconds since the epoch; times relative to the start of the capture
 *                        count from the first packet's timestamp
 * @param capturedLength  bytes stored
 * @param originalLength  bytes on the wire
 * @param source          address as text (IP, or MAC for link-layer protocols)
 * @param sourcePort      -1 when the protocol has no ports
 * @param destinationPort -1 when the protocol has no ports
 * @param info            one-line description, e.g. "443 → 51234 [ACK] Seq=1 Ack=518 Win=65535 Len=0".
 *                        Never repeats what {@code notes} say; the screen adds the note labels itself.
 */
public record PacketSummary(
        int number,
        long timestampNanos,
        int capturedLength,
        int originalLength,
        String source,
        String destination,
        int sourcePort,
        int destinationPort,
        ProtocolKind protocol,
        String info,
        Set<PacketNote> notes) {

    public PacketSummary {
        notes = Set.copyOf(notes);
    }

    public Instant timestamp() {
        return Instant.ofEpochSecond(Math.floorDiv(timestampNanos, 1_000_000_000L),
                Math.floorMod(timestampNanos, 1_000_000_000L));
    }

    public boolean problem() {
        for (PacketNote note : notes) {
            if (note.problem()) {
                return true;
            }
        }
        return false;
    }
}
