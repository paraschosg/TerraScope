package com.terrascope.demo;

/**
 * Builds well-formed link, network and transport headers with correct lengths and checksums.
 * Addresses are raw bytes: 6 for MAC, 4 for IPv4, 16 for IPv6. Stateless.
 */
final class Frames {

    static final int ETHERTYPE_IPV4 = 0x0800;
    static final int ETHERTYPE_ARP = 0x0806;
    static final int ETHERTYPE_IPV6 = 0x86DD;

    static final int PROTOCOL_ICMP = 1;
    static final int PROTOCOL_IGMP = 2;
    static final int PROTOCOL_TCP = 6;
    static final int PROTOCOL_UDP = 17;
    static final int PROTOCOL_ICMPV6 = 58;

    static final int FIN = 0x01;
    static final int SYN = 0x02;
    static final int RST = 0x04;
    static final int PSH = 0x08;
    static final int ACK = 0x10;

    /** The smallest Ethernet frame without its checksum. */
    static final int MINIMUM_FRAME = 60;

    private Frames() {
    }

    static byte[] ethernet(byte[] destination, byte[] source, int etherType, byte[] payload) {
        return new ByteSink(14 + payload.length).bytes(destination).bytes(source).u16(etherType).bytes(payload)
                .toArray();
    }

    /** The frame, filled with zeros to the minimum length the way wired senders do. */
    static byte[] padded(byte[] frame) {
        if (frame.length >= MINIMUM_FRAME) {
            return frame;
        }
        byte[] padded = new byte[MINIMUM_FRAME];
        System.arraycopy(frame, 0, padded, 0, frame.length);
        return padded;
    }

    /** @param operation 1 = request, 2 = reply */
    static byte[] arp(int operation, byte[] senderMac, byte[] senderIp, byte[] targetMac, byte[] targetIp) {
        return new ByteSink(28).u16(1).u16(ETHERTYPE_IPV4).u8(6).u8(4).u16(operation)
                .bytes(senderMac).bytes(senderIp).bytes(targetMac).bytes(targetIp).toArray();
    }

    static byte[] ipv4(byte[] source, byte[] destination, int protocol, int ttl, int identification,
                       boolean dontFragment, byte[] payload) {
        ByteSink header = new ByteSink(20 + payload.length)
                .u8(0x45).u8(0).u16(20 + payload.length)
                .u16(identification).u16(dontFragment ? 0x4000 : 0)
                .u8(ttl).u8(protocol).u16(0)
                .bytes(source).bytes(destination);
        byte[] bytes = header.bytes(payload).toArray();
        int checksum = checksum(0, bytes, 0, 20);
        bytes[10] = (byte) (checksum >> 8);
        bytes[11] = (byte) checksum;
        return bytes;
    }

    /** IPv4 with the Router Alert option, as IGMP reports carry it. */
    static byte[] ipv4WithRouterAlert(byte[] source, byte[] destination, int protocol, int ttl, int identification,
                                      byte[] payload) {
        ByteSink header = new ByteSink(24 + payload.length)
                .u8(0x46).u8(0xC0).u16(24 + payload.length)
                .u16(identification).u16(0)
                .u8(ttl).u8(protocol).u16(0)
                .bytes(source).bytes(destination)
                .u8(0x94).u8(4).u16(0);
        byte[] bytes = header.bytes(payload).toArray();
        int checksum = checksum(0, bytes, 0, 24);
        bytes[10] = (byte) (checksum >> 8);
        bytes[11] = (byte) checksum;
        return bytes;
    }

    static byte[] ipv6(byte[] source, byte[] destination, int nextHeader, int hopLimit, int flowLabel,
                       byte[] payload) {
        return new ByteSink(40 + payload.length)
                .u32(0x6000_0000L | (flowLabel & 0xFFFFF)).u16(payload.length).u8(nextHeader).u8(hopLimit)
                .bytes(source).bytes(destination).bytes(payload).toArray();
    }

    /**
     * A TCP segment with its checksum.
     *
     * @param options already padded to a multiple of four bytes
     */
    static byte[] tcp(byte[] sourceIp, byte[] destinationIp, int sourcePort, int destinationPort, long sequence,
                      long acknowledgement, int flags, int window, byte[] options, byte[] payload) {
        int headerLength = 20 + options.length;
        byte[] segment = new ByteSink(headerLength + payload.length)
                .u16(sourcePort).u16(destinationPort).u32(sequence).u32(acknowledgement)
                .u8((headerLength / 4) << 4).u8(flags).u16(window).u16(0).u16(0)
                .bytes(options).bytes(payload).toArray();
        int checksum = checksum(pseudoHeader(sourceIp, destinationIp, PROTOCOL_TCP, segment.length), segment, 0,
                segment.length);
        segment[16] = (byte) (checksum >> 8);
        segment[17] = (byte) checksum;
        return segment;
    }

    static byte[] udp(byte[] sourceIp, byte[] destinationIp, int sourcePort, int destinationPort, byte[] payload) {
        byte[] datagram = new ByteSink(8 + payload.length)
                .u16(sourcePort).u16(destinationPort).u16(8 + payload.length).u16(0).bytes(payload).toArray();
        int checksum = checksum(pseudoHeader(sourceIp, destinationIp, PROTOCOL_UDP, datagram.length), datagram, 0,
                datagram.length);
        if (checksum == 0) {
            checksum = 0xFFFF;
        }
        datagram[6] = (byte) (checksum >> 8);
        datagram[7] = (byte) checksum;
        return datagram;
    }

    /** @param type 8 = echo request, 0 = echo reply */
    static byte[] icmpEcho(int type, int identifier, int sequence, byte[] data) {
        byte[] message = new ByteSink(8 + data.length).u8(type).u8(0).u16(0).u16(identifier).u16(sequence)
                .bytes(data).toArray();
        return withChecksum(message, 2, 0);
    }

    /** Destination unreachable, carrying the start of the datagram that could not be delivered. */
    static byte[] icmpUnreachable(int code, byte[] offendingDatagram) {
        int quoted = Math.min(offendingDatagram.length, 28);
        byte[] message = new ByteSink(8 + quoted).u8(3).u8(code).u16(0).u32(0)
                .bytes(offendingDatagram, 0, quoted).toArray();
        return withChecksum(message, 2, 0);
    }

    static byte[] icmpv6(byte[] sourceIp, byte[] destinationIp, int type, int code, byte[] body) {
        byte[] message = new ByteSink(4 + body.length).u8(type).u8(code).u16(0).bytes(body).toArray();
        return withChecksum(message, 2, pseudoHeader(sourceIp, destinationIp, PROTOCOL_ICMPV6, message.length));
    }

    /** IGMP version 2 membership report. */
    static byte[] igmpReport(byte[] group) {
        byte[] message = new ByteSink(8).u8(0x16).u8(0).u16(0).bytes(group).toArray();
        return withChecksum(message, 2, 0);
    }

    /** TCP options of a connection request: MSS, window scale, selective acknowledgement permitted. */
    static byte[] synOptions(int maximumSegmentSize, int windowScale) {
        return new ByteSink(12).u8(2).u8(4).u16(maximumSegmentSize).u8(1).u8(3).u8(3).u8(windowScale)
                .u8(1).u8(1).u8(4).u8(2).toArray();
    }

    /** TCP option reporting one block received out of order. */
    static byte[] sackOption(long leftEdge, long rightEdge) {
        return new ByteSink(12).u8(1).u8(1).u8(5).u8(10).u32(leftEdge).u32(rightEdge).toArray();
    }

    /** The Internet checksum over {@code length} bytes, continued from {@code initial}. */
    static int checksum(long initial, byte[] bytes, int offset, int length) {
        long sum = initial;
        int end = offset + length;
        int i = offset;
        while (i + 1 < end) {
            sum += ((bytes[i] & 0xFF) << 8) | (bytes[i + 1] & 0xFF);
            i += 2;
        }
        if (i < end) {
            sum += (bytes[i] & 0xFF) << 8;
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        return (int) (~sum & 0xFFFF);
    }

    /** The unfolded sum of the pseudo header that TCP, UDP and ICMPv6 checksums include. */
    static long pseudoHeader(byte[] sourceIp, byte[] destinationIp, int protocol, int length) {
        long sum = 0;
        for (int i = 0; i + 1 < sourceIp.length; i += 2) {
            sum += ((sourceIp[i] & 0xFF) << 8) | (sourceIp[i + 1] & 0xFF);
            sum += ((destinationIp[i] & 0xFF) << 8) | (destinationIp[i + 1] & 0xFF);
        }
        return sum + protocol + length;
    }

    private static byte[] withChecksum(byte[] message, int position, long initial) {
        int checksum = checksum(initial, message, 0, message.length);
        message[position] = (byte) (checksum >> 8);
        message[position + 1] = (byte) checksum;
        return message;
    }
}
