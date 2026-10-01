package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketNote;

/**
 * What the sequence analysis found out about a TCP segment by comparing it with the segments seen
 * before it in the same conversation. Stored per packet as one bit each.
 */
public enum TcpFinding {
    RETRANSMISSION("Retransmission", PacketNote.TCP_RETRANSMISSION),
    FAST_RETRANSMISSION("Fast retransmission", PacketNote.TCP_RETRANSMISSION),
    SPURIOUS_RETRANSMISSION("Spurious retransmission", PacketNote.TCP_RETRANSMISSION),
    OUT_OF_ORDER("Out of order", null),
    DUPLICATE_ACK("Duplicate ACK", PacketNote.TCP_DUPLICATE_ACK),
    ZERO_WINDOW("Zero window", PacketNote.TCP_ZERO_WINDOW),
    KEEP_ALIVE("Keep-alive", null),
    PREVIOUS_SEGMENT_MISSING("Previous segment not captured", null);

    private final String label;
    private final PacketNote note;

    TcpFinding(String label, PacketNote note) {
        this.label = label;
        this.note = note;
    }

    public String label() {
        return label;
    }

    /** The packet note this finding raises, or null when it only shows in the packet detail. */
    public PacketNote note() {
        return note;
    }

    public int bit() {
        return 1 << ordinal();
    }
}
