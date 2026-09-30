package com.terrascope.capture.dissect;

/** Hands the bytes behind an IP header to the protocol its number names. */
final class Transport {

    static final int ICMP = 1;
    static final int IGMP = 2;
    static final int TCP = 6;
    static final int UDP = 17;
    static final int ICMPV6 = 58;

    private Transport() {
    }

    static void scan(Frame frame, int protocol, int offset, int end) {
        if (end <= offset) {
            return;
        }
        switch (protocol) {
            case ICMP -> Icmp.scan(frame, offset, end);
            case IGMP -> Igmp.scan(frame, offset, end);
            case TCP -> Tcp.scan(frame, offset, end);
            case UDP -> Udp.scan(frame, offset, end);
            case ICMPV6 -> Icmpv6.scan(frame, offset, end);
            default -> {
            }
        }
    }
}
