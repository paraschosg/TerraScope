package com.terrascope.demo;

import com.terrascope.model.capture.FilterField;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The names the sample display filter understands: protocol names, the documented fields with
 * their kind of value, and every other field key the dissector attaches to decoded fields, so
 * that each {@code PacketField.filterExpression} can be typed back in. Immutable.
 */
final class FilterFields {

    /** What a field holds; decides which comparisons make sense. */
    enum Type {
        /** Decimal or 0x-hex integer. */
        NUMBER,
        /** IPv4 or IPv6 address; IPv4 may be compared with a CIDR block. */
        ADDRESS,
        MAC,
        TEXT,
        /** 0 or 1; written alone it means "is set". */
        FLAG,
        /** Any value the dissector wrote; compared as number, address or text as it fits. */
        ANY
    }

    record Entry(String name, Type type, String description, String example) {
    }

    /** Protocol names that may be written alone ("dns", "tls"). */
    static final Set<String> PROTOCOLS = Set.of("frame", "eth", "arp", "ip", "ipv6", "icmp", "icmpv6", "igmp",
            "tcp", "udp", "dns", "mdns", "llmnr", "dhcp", "bootp", "ntp", "http", "ssdp", "tls", "ssl", "quic",
            "ssh");

    private static final Map<String, Entry> DOCUMENTED = new LinkedHashMap<>();

    static {
        documented("problem", Type.FLAG, "Packets with a problem note: resets, retransmissions, error answers, malformed",
                "problem");
        documented("frame.number", Type.NUMBER, "Position of the packet in the capture, from 1", "frame.number <= 100");
        documented("frame.len", Type.NUMBER, "Bytes on the wire", "frame.len > 1000");
        documented("eth.addr", Type.MAC, "Source or destination MAC address", "eth.addr == dc:39:6f:2a:b1:40");
        documented("eth.src", Type.MAC, "Source MAC address", "eth.src == a4:34:d9:1f:6b:22");
        documented("eth.dst", Type.MAC, "Destination MAC address", "eth.dst == ff:ff:ff:ff:ff:ff");
        documented("eth.type", Type.NUMBER, "EtherType of the frame", "eth.type == 0x0806");
        documented("ip.addr", Type.ADDRESS, "Source or destination IPv4 address; a network also works",
                "ip.addr == 192.168.1.10");
        documented("ip.src", Type.ADDRESS, "Source IPv4 address", "ip.src == 192.168.1.42");
        documented("ip.dst", Type.ADDRESS, "Destination IPv4 address", "ip.dst == 192.168.1.0/24");
        documented("ip.ttl", Type.NUMBER, "IPv4 time to live", "ip.ttl < 64");
        documented("ip.proto", Type.NUMBER, "Protocol number carried by IPv4", "ip.proto == 17");
        documented("ipv6.addr", Type.ADDRESS, "Source or destination IPv6 address", "ipv6.addr == ff02::fb");
        documented("ipv6.src", Type.ADDRESS, "Source IPv6 address", "ipv6.src == fe80::de39:6fff:fe2a:b140");
        documented("ipv6.dst", Type.ADDRESS, "Destination IPv6 address", "ipv6.dst == ff02::1");
        documented("tcp.port", Type.NUMBER, "TCP source or destination port", "tcp.port == 443");
        documented("tcp.srcport", Type.NUMBER, "TCP source port", "tcp.srcport == 443");
        documented("tcp.dstport", Type.NUMBER, "TCP destination port", "tcp.dstport == 22");
        documented("tcp.stream", Type.NUMBER, "Number of the TCP conversation", "tcp.stream == 3");
        documented("tcp.len", Type.NUMBER, "TCP payload bytes", "tcp.len > 0");
        documented("tcp.seq", Type.NUMBER, "Relative sequence number", "tcp.seq == 1");
        documented("tcp.ack", Type.NUMBER, "Relative acknowledgement number", "tcp.ack == 1");
        documented("tcp.window_size_value", Type.NUMBER, "Window field as sent", "tcp.window_size_value == 0");
        documented("tcp.flags.syn", Type.FLAG, "SYN flag set; alone it selects connection openings", "tcp.flags.syn == 1");
        documented("tcp.flags.ack", Type.FLAG, "ACK flag set", "tcp.flags.ack == 0");
        documented("tcp.flags.fin", Type.FLAG, "FIN flag set", "tcp.flags.fin == 1");
        documented("tcp.flags.reset", Type.FLAG, "RST flag set", "tcp.flags.reset == 1");
        documented("tcp.flags.push", Type.FLAG, "PSH flag set", "tcp.flags.push == 1");
        documented("tcp.analysis.retransmission", Type.FLAG, "Segments sent again", "tcp.analysis.retransmission");
        documented("tcp.analysis.duplicate_ack", Type.FLAG, "Repeated acknowledgements", "tcp.analysis.duplicate_ack");
        documented("tcp.analysis.zero_window", Type.FLAG, "Receiver cannot take more data", "tcp.analysis.zero_window");
        documented("udp.port", Type.NUMBER, "UDP source or destination port", "udp.port == 53");
        documented("udp.srcport", Type.NUMBER, "UDP source port", "udp.srcport == 5353");
        documented("udp.dstport", Type.NUMBER, "UDP destination port", "udp.dstport == 1900");
        documented("udp.stream", Type.NUMBER, "Number of the UDP conversation", "udp.stream == 0");
        documented("icmp.type", Type.NUMBER, "ICMP message type", "icmp.type == 8");
        documented("dns.qry.name", Type.TEXT, "Name asked for in a DNS, mDNS or LLMNR query",
                "dns.qry.name contains \"github\"");
        documented("dns.qry.type", Type.NUMBER, "Record type asked for (1 = A, 28 = AAAA)", "dns.qry.type == 28");
        documented("dns.flags.response", Type.FLAG, "DNS message is an answer", "dns.flags.response == 1");
        documented("dns.flags.rcode", Type.NUMBER, "DNS reply code (3 = no such name)", "dns.flags.rcode != 0");
        documented("http.host", Type.TEXT, "Host header of an HTTP request", "http.host == \"192.168.1.31\"");
        documented("http.request.method", Type.TEXT, "HTTP request method", "http.request.method == \"GET\"");
        documented("http.request.uri", Type.TEXT, "Path of an HTTP request", "http.request.uri contains \"status\"");
        documented("http.response.code", Type.NUMBER, "HTTP status code", "http.response.code >= 400");
        documented("http.server", Type.TEXT, "Server header of an HTTP response", "http.server contains \"nginx\"");
        documented("http.user_agent", Type.TEXT, "User-Agent header of an HTTP request",
                "http.user_agent contains \"Edg\"");
        documented("tls.handshake.type", Type.NUMBER, "TLS handshake message (1 = ClientHello, 2 = ServerHello)",
                "tls.handshake.type == 1");
        documented("tls.handshake.extensions_server_name", Type.TEXT, "Server name a TLS client asks for (SNI)",
                "tls.handshake.extensions_server_name contains \"github\"");
        documented("quic.version", Type.NUMBER, "QUIC version of a long-header packet", "quic.version == 1");
        documented("dhcp.option.dhcp", Type.NUMBER, "DHCP message type (1 = Discover, 5 = ACK)",
                "dhcp.option.dhcp == 3");
    }

    /** Keys the dissector writes that are not documented above; compared by their written value. */
    private static final Set<String> DISSECTOR_KEYS = Set.of(
            "arp.dst.proto_ipv4", "arp.opcode", "arp.src.hw_mac", "arp.src.proto_ipv4", "dhcp.hw.mac_addr",
            "dhcp.id", "dns.id", "dns.resp.name", "dns.resp.type", "http.content_type", "icmp.code",
            "icmp.ident", "icmp.seq", "icmpv6.code", "icmpv6.nd.target_address", "icmpv6.type", "igmp.maddr",
            "igmp.type", "ip.id", "ip.len", "ipv6.hlim", "ipv6.nxt", "ipv6.plen", "ntp.flags.mode", "ntp.stratum",
            "quic.dcid", "quic.long.packet_type", "quic.scid", "ssh.message_code", "ssh.protocol",
            "tcp.flags.urg", "tls.handshake.ciphersuite", "tls.record.content_type", "tls.record.length",
            "tls.record.version", "udp.length");

    private FilterFields() {
    }

    private static void documented(String name, Type type, String description, String example) {
        DOCUMENTED.put(name, new Entry(name, type, description, example));
    }

    /** The field, or null when the filter does not know it. */
    static Entry find(String name) {
        Entry entry = DOCUMENTED.get(name);
        if (entry != null) {
            return entry;
        }
        return DISSECTOR_KEYS.contains(name) ? new Entry(name, Type.ANY, "", "") : null;
    }

    /** For completion and help: the documented fields, then the protocol names. */
    static List<FilterField> published() {
        java.util.ArrayList<FilterField> fields = new java.util.ArrayList<>();
        for (Entry entry : DOCUMENTED.values()) {
            fields.add(new FilterField(entry.name(), entry.description(), entry.example()));
        }
        for (String protocol : List.of("arp", "icmp", "icmpv6", "tcp", "udp", "dns", "mdns", "dhcp", "ntp", "http",
                "ssdp", "tls", "quic", "ssh", "ipv6")) {
            fields.add(new FilterField(protocol, "Packets that contain " + protocol.toUpperCase(java.util.Locale.ROOT),
                    protocol));
        }
        return List.copyOf(fields);
    }
}
