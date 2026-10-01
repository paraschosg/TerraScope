package com.terrascope.capture.dissect;

/**
 * The start of the datagram an ICMP error message quotes: the IP header of the packet that caused
 * the error and the first bytes behind it. Shown as one field with parts, never as layers, so
 * that the quoted addresses and ports are not mistaken for those of the packet itself.
 */
final class QuotedDatagram {

    private QuotedDatagram() {
    }

    /** Adds the quoted IPv4 datagram at {@code offset} to {@code fields}. */
    static void describeIpv4(FieldList fields, int offset, int end) {
        Octets bytes = fields.bytes();
        if (end - offset < 20 || bytes.u8(offset) >>> 4 != 4) {
            fields.add("Quoted datagram", Layers.bytes(end - offset), offset, end - offset);
            return;
        }
        FieldList parts = new FieldList(bytes);
        String source = Address.ipv4Text(bytes.u32(offset + 12));
        String destination = Address.ipv4Text(bytes.u32(offset + 16));
        int protocol = bytes.u8(offset + 9);
        parts.add("Source address", source, offset + 12, 4);
        parts.add("Destination address", destination, offset + 16, 4);
        parts.add("Protocol", WellKnown.ipProtocol(protocol), offset + 9, 1);
        int transport = offset + (bytes.u8(offset) & 0x0f) * 4;
        String ports = describePorts(parts, protocol, transport, end);
        fields.group("Quoted datagram", source + " → " + destination + ports, offset, end - offset, parts);
    }

    /** Adds the quoted IPv6 datagram at {@code offset} to {@code fields}. */
    static void describeIpv6(FieldList fields, int offset, int end) {
        Octets bytes = fields.bytes();
        if (end - offset < 40 || bytes.u8(offset) >>> 4 != 6) {
            fields.add("Quoted datagram", Layers.bytes(end - offset), offset, end - offset);
            return;
        }
        FieldList parts = new FieldList(bytes);
        String source = Address.ipv6Text(bytes.i64(offset + 8), bytes.i64(offset + 16));
        String destination = Address.ipv6Text(bytes.i64(offset + 24), bytes.i64(offset + 32));
        int protocol = bytes.u8(offset + 6);
        parts.add("Source address", source, offset + 8, 16);
        parts.add("Destination address", destination, offset + 24, 16);
        parts.add("Next header", WellKnown.ipProtocol(protocol), offset + 6, 1);
        String ports = describePorts(parts, protocol, offset + 40, end);
        fields.group("Quoted datagram", source + " → " + destination + ports, offset, end - offset, parts);
    }

    private static String describePorts(FieldList parts, int protocol, int offset, int end) {
        Octets bytes = parts.bytes();
        boolean ported = protocol == Transport.TCP || protocol == Transport.UDP;
        if (!ported || offset < 0 || end - offset < 4 || !bytes.has(offset, 4)) {
            return "";
        }
        int sourcePort = bytes.u16(offset);
        int destinationPort = bytes.u16(offset + 2);
        parts.add("Source port", Integer.toString(sourcePort), offset, 2);
        parts.add("Destination port", Integer.toString(destinationPort), offset + 2, 2);
        return ", " + (protocol == Transport.TCP ? "TCP " : "UDP ") + sourcePort + " → " + destinationPort;
    }
}
