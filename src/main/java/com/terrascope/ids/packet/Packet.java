package com.terrascope.ids.packet;

import java.util.ArrayList;
import java.util.List;

/**
 * One packet as the detection engine sees it: the fields rules and detectors ask for, decoded once.
 * Fields that do not apply keep their defaults (null, -1, 0, empty). Mutable while {@link Decoder}
 * fills it; read-only afterwards. Not thread-safe.
 */
public final class Packet {

    public static final int TCP = 6;
    public static final int UDP = 17;
    public static final int ICMP = 1;
    public static final int ICMPV6 = 58;

    public static final int FIN = 0x01;
    public static final int SYN = 0x02;
    public static final int RST = 0x04;
    public static final int PSH = 0x08;
    public static final int ACK = 0x10;
    public static final int URG = 0x20;
    public static final int ECE = 0x40;
    public static final int CWR = 0x80;

    public long timeNanos;
    public byte[] data = new byte[0];

    // Link layer.
    public String sourceMac;
    public String destinationMac;
    public int etherType = -1;

    // ARP.
    public int arpOperation = -1;
    public String arpSenderMac;
    public String arpSenderIp;
    public String arpTargetMac;
    public String arpTargetIp;

    // Network layer.
    public int ipVersion;
    public String source;
    public String destination;
    /** The same addresses as raw bytes (4 or 16), for fast rule matching; null without IP. */
    public byte[] sourceBytes;
    public byte[] destinationBytes;
    public int protocol = -1;
    public int ttl = -1;
    public boolean fragment;

    // Transport.
    public int sourcePort = -1;
    public int destinationPort = -1;
    public int tcpFlags = -1;
    public long tcpSeq = -1;
    public int icmpType = -1;
    public int icmpCode = -1;
    public int payloadOffset;
    public int payloadLength;

    // DNS.
    public boolean dns;
    public int dnsId = -1;
    public boolean dnsResponse;
    public int dnsRcode = -1;
    public String dnsQuery;
    public final List<String> dnsAnswers = new ArrayList<>();

    // DHCP.
    public int dhcpType = -1;
    public String dhcpServerId;
    public String dhcpOffered;
    public String dhcpClientMac;

    // HTTP.
    public String httpMethod;
    public String httpUri;
    public String httpHost;
    public String httpUserAgent;
    public byte[] httpHeaders;
    public boolean httpResponse;

    // TLS.
    public boolean tlsClientHello;
    public String tlsSni;
    public int tlsClientVersion = -1;

    public boolean tcp() {
        return protocol == TCP;
    }

    public boolean udp() {
        return protocol == UDP;
    }

    public boolean icmp() {
        return protocol == ICMP || protocol == ICMPV6;
    }

    public boolean ip() {
        return ipVersion != 0;
    }

    public boolean arp() {
        return arpOperation >= 0;
    }

    public boolean http() {
        return httpMethod != null || httpResponse;
    }

    public boolean flag(int bit) {
        return tcpFlags >= 0 && (tcpFlags & bit) != 0;
    }

    /** The application payload (TCP/UDP data, or what follows the ICMP header). */
    public byte[] payload() {
        if (payloadLength <= 0 || payloadOffset < 0 || payloadOffset + payloadLength > data.length) {
            return new byte[0];
        }
        byte[] out = new byte[payloadLength];
        System.arraycopy(data, payloadOffset, out, 0, payloadLength);
        return out;
    }

    /** "TCP", "UDP", "ICMP", "ARP", "IPv6", … */
    public String protocolName() {
        if (arp()) {
            return "ARP";
        }
        return switch (protocol) {
            case TCP -> http() ? "HTTP" : tlsClientHello ? "TLS" : "TCP";
            case UDP -> dns ? "DNS" : dhcpType > 0 ? "DHCP" : "UDP";
            case ICMP -> "ICMP";
            case ICMPV6 -> "ICMPv6";
            default -> ipVersion == 6 ? "IPv6" : ipVersion == 4 ? "IPv4" : "Other";
        };
    }
}
