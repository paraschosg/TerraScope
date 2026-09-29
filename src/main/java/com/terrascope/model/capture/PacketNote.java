package com.terrascope.model.capture;

/** Remarkable facts about a packet. Problem notes tint the row and show a warning mark. */
public enum PacketNote {
    TCP_SYN("Connection opening", false),
    TCP_FIN("Connection closing", false),
    TCP_RESET("Connection reset", true),
    TCP_RETRANSMISSION("Retransmission", true),
    TCP_DUPLICATE_ACK("Duplicate ACK", true),
    TCP_ZERO_WINDOW("Zero window", true),
    ICMP_UNREACHABLE("Destination unreachable", true),
    DNS_ERROR("DNS error response", true),
    HTTP_ERROR("HTTP error response", true),
    MALFORMED("Malformed packet", true),
    TRUNCATED("Truncated by capture length", false);

    private final String label;
    private final boolean problem;

    PacketNote(String label, boolean problem) {
        this.label = label;
        this.problem = problem;
    }

    public String label() {
        return label;
    }

    public boolean problem() {
        return problem;
    }
}
