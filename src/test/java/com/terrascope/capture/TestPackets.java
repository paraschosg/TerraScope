package com.terrascope.capture;

import com.terrascope.capture.dissect.Address;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Builds packets byte by byte for tests. Checksums are left zero: TerraScope shows them without
 * verifying. Every builder returns a new array; nesting the calls nests the layers.
 */
public final class TestPackets {

    public static final String MAC_A = "02:00:00:00:00:0A";
    public static final String MAC_B = "02:00:00:00:00:0B";
    public static final String BROADCAST = "FF:FF:FF:FF:FF:FF";
    public static final String HOST_A = "192.168.1.42";
    public static final String HOST_B = "93.184.216.34";
    public static final String HOST6_A = "fe80::1";
    public static final String HOST6_B = "2001:db8::2";

    public static final int FIN = 0x01;
    public static final int SYN = 0x02;
    public static final int RST = 0x04;
    public static final int PSH = 0x08;
    public static final int ACK = 0x10;

    private TestPackets() {
    }

    /** Bytes from hexadecimal text; spaces and line breaks are ignored. */
    public static byte[] hex(String... parts) {
        String text = String.join("", parts).replaceAll("\\s", "");
        byte[] bytes = new byte[text.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return bytes;
    }

    public static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    public static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    /** The first {@code length} bytes, as a capture length would leave them. */
    public static byte[] cut(byte[] packet, int length) {
        byte[] bytes = new byte[length];
        System.arraycopy(packet, 0, bytes, 0, length);
        return bytes;
    }

    /** The packet followed by zero bytes up to {@code length}, as Ethernet pads short frames. */
    public static byte[] padded(byte[] packet, int length) {
        return packet.length >= length ? packet : concat(packet, new byte[length - packet.length]);
    }

    public static byte[] u8(int value) {
        return new byte[] {(byte) value};
    }

    public static byte[] u16(int value) {
        return new byte[] {(byte) (value >>> 8), (byte) value};
    }

    public static byte[] u32(long value) {
        return ByteBuffer.allocate(4).putInt((int) value).array();
    }

    public static byte[] mac(String text) {
        long value = Address.parseMac(text).orElseThrow().low();
        byte[] bytes = new byte[6];
        for (int i = 0; i < 6; i++) {
            bytes[i] = (byte) (value >>> 40 - 8 * i);
        }
        return bytes;
    }

    public static byte[] ip4(String text) {
        return u32(Address.parseIpv4(text).orElseThrow().low());
    }

    public static byte[] ip6(String text) {
        Address address = Address.parseIpv6(text).orElseThrow();
        return ByteBuffer.allocate(16).putLong(address.high()).putLong(address.low()).array();
    }

    public static byte[] ethernet(String destination, String source, int type, byte[] payload) {
        return concat(mac(destination), mac(source), u16(type), payload);
    }

    /** An Ethernet frame from A to B that carries IPv4. */
    public static byte[] ethernet4(byte[] payload) {
        return ethernet(MAC_B, MAC_A, 0x0800, payload);
    }

    /** An Ethernet frame from A to B that carries IPv6. */
    public static byte[] ethernet6(byte[] payload) {
        return ethernet(MAC_B, MAC_A, 0x86dd, payload);
    }

    /** The four-byte loopback header as Windows writes it, then the payload. */
    public static byte[] loopback(int family, byte[] payload) {
        return concat(new byte[] {(byte) family, 0, 0, 0}, payload);
    }

    public static byte[] ipv4(String source, String destination, int protocol, byte[] payload) {
        return ipv4(source, destination, protocol, 0x4000, new byte[0], payload);
    }

    /**
     * @param fragmentField flags and fragment offset as they stand in the header, e.g. 0x4000 for
     *                      "don't fragment", 0x2000 for "more fragments"
     * @param options       header options; length must be a multiple of four
     */
    public static byte[] ipv4(String source, String destination, int protocol, int fragmentField, byte[] options,
                              byte[] payload) {
        int headerLength = 20 + options.length;
        return concat(u8(0x40 | headerLength / 4), u8(0), u16(headerLength + payload.length), u16(0x1234),
                u16(fragmentField), u8(64), u8(protocol), u16(0), ip4(source), ip4(destination), options, payload);
    }

    public static byte[] ipv6(String source, String destination, int nextHeader, byte[] payload) {
        return concat(hex("60000000"), u16(payload.length), u8(nextHeader), u8(64), ip6(source), ip6(destination),
                payload);
    }

    public static byte[] tcp(int sourcePort, int destinationPort, long sequence, long acknowledgement, int flags,
                             int window, byte[] payload) {
        return tcp(sourcePort, destinationPort, sequence, acknowledgement, flags, window, new byte[0], payload);
    }

    /** @param options header options; length must be a multiple of four */
    public static byte[] tcp(int sourcePort, int destinationPort, long sequence, long acknowledgement, int flags,
                             int window, byte[] options, byte[] payload) {
        int headerLength = 20 + options.length;
        return concat(u16(sourcePort), u16(destinationPort), u32(sequence), u32(acknowledgement),
                u16(headerLength / 4 << 12 | flags), u16(window), u16(0), u16(0), options, payload);
    }

    public static byte[] udp(int sourcePort, int destinationPort, byte[] payload) {
        return concat(u16(sourcePort), u16(destinationPort), u16(8 + payload.length), u16(0), payload);
    }

    /** An ICMP or ICMPv6 message: type, code, a zero checksum and what follows. */
    public static byte[] icmp(int type, int code, byte[] rest) {
        return concat(u8(type), u8(code), u16(0), rest);
    }

    /** A DNS name in wire format, e.g. "example.com" as 7 example 3 com 0. */
    public static byte[] dnsName(String name) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!name.isEmpty()) {
            for (String label : name.split("\\.")) {
                out.write(label.length());
                out.writeBytes(label.getBytes(StandardCharsets.UTF_8));
            }
        }
        out.write(0);
        return out.toByteArray();
    }

    /** A DNS message header. */
    public static byte[] dnsHeader(int id, int flags, int questions, int answers, int authorities,
                                   int additionals) {
        return concat(u16(id), u16(flags), u16(questions), u16(answers), u16(authorities), u16(additionals));
    }

    public static byte[] dnsQuestion(String name, int type) {
        return concat(dnsName(name), u16(type), u16(1));
    }

    /** A resource record whose name is a pointer to the first question of the message. */
    public static byte[] dnsAnswer(int type, long timeToLive, byte[] data) {
        return concat(hex("c00c"), u16(type), u16(1), u32(timeToLive), u16(data.length), data);
    }

    /** A TCP segment from A (port 51000) to B inside IPv4 inside Ethernet. */
    public static byte[] tcpFromA(int destinationPort, long sequence, long acknowledgement, int flags,
                                  byte[] payload) {
        return ethernet4(ipv4(HOST_A, HOST_B, 6,
                tcp(51000, destinationPort, sequence, acknowledgement, flags, 64240, payload)));
    }

    /** The answering segment from B to A (port 51000). */
    public static byte[] tcpFromB(int sourcePort, long sequence, long acknowledgement, int flags, byte[] payload) {
        return ethernet(MAC_A, MAC_B, 0x0800, ipv4(HOST_B, HOST_A, 6,
                tcp(sourcePort, 51000, sequence, acknowledgement, flags, 65535, payload)));
    }

    /** A UDP datagram from A to B inside IPv4 inside Ethernet. */
    public static byte[] udpFromA(int sourcePort, int destinationPort, byte[] payload) {
        return ethernet4(ipv4(HOST_A, HOST_B, 17, udp(sourcePort, destinationPort, payload)));
    }

    /** The answering datagram from B to A. */
    public static byte[] udpFromB(int sourcePort, int destinationPort, byte[] payload) {
        return ethernet(MAC_A, MAC_B, 0x0800, ipv4(HOST_B, HOST_A, 17, udp(sourcePort, destinationPort, payload)));
    }
}
