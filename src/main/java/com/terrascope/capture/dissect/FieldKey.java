package com.terrascope.capture.dissect;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The fields a display filter can test. The dissector tags decoded fields with these keys and
 * writes the filter expression that selects a value; the filter evaluates them.
 */
public enum FieldKey {
    FRAME_NUMBER("frame.number", FieldType.NUMBER, "Position of the packet in the capture, from 1",
            "frame.number >= 100"),
    FRAME_LEN("frame.len", FieldType.NUMBER, "Bytes of the packet on the wire", "frame.len > 1000"),
    FRAME_CAP_LEN("frame.cap_len", FieldType.NUMBER, "Bytes of the packet that were captured",
            "frame.cap_len < 64"),

    ETH_SRC("eth.src", FieldType.MAC, "Ethernet source address", "eth.src == 00:1A:2B:3C:4D:5E"),
    ETH_DST("eth.dst", FieldType.MAC, "Ethernet destination address", "eth.dst == FF:FF:FF:FF:FF:FF"),
    ETH_ADDR("eth.addr", FieldType.MAC, "Ethernet source or destination address",
            "eth.addr == 00:1A:2B:3C:4D:5E", ETH_SRC, ETH_DST),
    ETH_TYPE("eth.type", FieldType.NUMBER, "Ethernet type of the carried protocol", "eth.type == 0x0806"),

    ARP_OPCODE("arp.opcode", FieldType.NUMBER, "ARP operation: 1 request, 2 reply", "arp.opcode == 1"),

    IP_SRC("ip.src", FieldType.IPV4, "IPv4 source address or network", "ip.src == 192.168.1.42"),
    IP_DST("ip.dst", FieldType.IPV4, "IPv4 destination address or network", "ip.dst == 192.168.1.0/24"),
    IP_ADDR("ip.addr", FieldType.IPV4, "IPv4 source or destination address or network",
            "ip.addr == 192.168.1.42", IP_SRC, IP_DST),
    IP_TTL("ip.ttl", FieldType.NUMBER, "IPv4 time to live", "ip.ttl < 5"),
    IP_PROTO("ip.proto", FieldType.NUMBER, "Number of the protocol carried by IPv4", "ip.proto == 17"),

    IPV6_SRC("ipv6.src", FieldType.IPV6, "IPv6 source address or network", "ipv6.src == fe80::1"),
    IPV6_DST("ipv6.dst", FieldType.IPV6, "IPv6 destination address or network", "ipv6.dst == ff02::/16"),
    IPV6_ADDR("ipv6.addr", FieldType.IPV6, "IPv6 source or destination address or network",
            "ipv6.addr == fe80::1", IPV6_SRC, IPV6_DST),

    ICMP_TYPE("icmp.type", FieldType.NUMBER, "ICMP message type: 8 echo request, 3 unreachable",
            "icmp.type == 3"),
    ICMP_CODE("icmp.code", FieldType.NUMBER, "ICMP message code", "icmp.code == 3"),
    ICMPV6_TYPE("icmpv6.type", FieldType.NUMBER, "ICMPv6 message type: 135 neighbor solicitation",
            "icmpv6.type == 135"),
    ICMPV6_CODE("icmpv6.code", FieldType.NUMBER, "ICMPv6 message code", "icmpv6.code == 0"),

    TCP_SRCPORT("tcp.srcport", FieldType.NUMBER, "TCP source port", "tcp.srcport == 443"),
    TCP_DSTPORT("tcp.dstport", FieldType.NUMBER, "TCP destination port", "tcp.dstport == 443"),
    TCP_PORT("tcp.port", FieldType.NUMBER, "TCP source or destination port", "tcp.port == 443",
            TCP_SRCPORT, TCP_DSTPORT),
    TCP_FLAGS_SYN("tcp.flags.syn", FieldType.FLAG, "TCP SYN flag: a connection opens", "tcp.flags.syn == 1"),
    TCP_FLAGS_ACK("tcp.flags.ack", FieldType.FLAG, "TCP ACK flag", "tcp.flags.ack == 0"),
    TCP_FLAGS_FIN("tcp.flags.fin", FieldType.FLAG, "TCP FIN flag: a connection closes", "tcp.flags.fin == 1"),
    TCP_FLAGS_RESET("tcp.flags.reset", FieldType.FLAG, "TCP RST flag: a connection is refused or aborted",
            "tcp.flags.reset == 1"),
    TCP_FLAGS_PUSH("tcp.flags.push", FieldType.FLAG, "TCP PSH flag", "tcp.flags.push == 1"),
    TCP_LEN("tcp.len", FieldType.NUMBER, "Bytes of payload in the TCP segment", "tcp.len > 0"),
    TCP_STREAM("tcp.stream", FieldType.NUMBER, "Number of the TCP conversation in this capture",
            "tcp.stream == 0"),

    UDP_SRCPORT("udp.srcport", FieldType.NUMBER, "UDP source port", "udp.srcport == 53"),
    UDP_DSTPORT("udp.dstport", FieldType.NUMBER, "UDP destination port", "udp.dstport == 53"),
    UDP_PORT("udp.port", FieldType.NUMBER, "UDP source or destination port", "udp.port == 53",
            UDP_SRCPORT, UDP_DSTPORT),
    UDP_STREAM("udp.stream", FieldType.NUMBER, "Number of the UDP conversation in this capture",
            "udp.stream == 0"),

    DNS_QRY_NAME("dns.qry.name", FieldType.TEXT, "Name asked for in a DNS, mDNS or LLMNR message",
            "dns.qry.name contains \"example\""),
    DNS_FLAGS_RCODE("dns.flags.rcode", FieldType.NUMBER, "DNS reply code: 0 no error, 3 no such name",
            "dns.flags.rcode != 0"),
    DNS_FLAGS_RESPONSE("dns.flags.response", FieldType.FLAG, "1 for a DNS response, 0 for a query",
            "dns.flags.response == 1"),

    HTTP_HOST("http.host", FieldType.TEXT, "Host header of an HTTP request", "http.host == \"example.com\""),
    HTTP_REQUEST_METHOD("http.request.method", FieldType.TEXT, "Method of an HTTP request",
            "http.request.method == \"POST\""),
    HTTP_REQUEST_URI("http.request.uri", FieldType.TEXT, "Path and query of an HTTP request",
            "http.request.uri contains \"login\""),
    HTTP_RESPONSE_CODE("http.response.code", FieldType.NUMBER, "Status code of an HTTP response",
            "http.response.code >= 400"),

    TLS_HANDSHAKE_TYPE("tls.handshake.type", FieldType.NUMBER,
            "TLS handshake message: 1 Client Hello, 2 Server Hello", "tls.handshake.type == 1"),
    TLS_SERVER_NAME("tls.handshake.extensions_server_name", FieldType.TEXT,
            "Server name a TLS client asks for (SNI)",
            "tls.handshake.extensions_server_name contains \"example\"");

    private static final Map<String, FieldKey> BY_NAME = new HashMap<>();

    static {
        for (FieldKey key : values()) {
            BY_NAME.put(key.fieldName, key);
        }
    }

    private final String fieldName;
    private final FieldType type;
    private final String description;
    private final String example;
    private final List<FieldKey> parts;

    FieldKey(String fieldName, FieldType type, String description, String example, FieldKey... parts) {
        this.fieldName = fieldName;
        this.type = type;
        this.description = description;
        this.example = example;
        this.parts = List.of(parts);
    }

    public static Optional<FieldKey> named(String name) {
        return Optional.ofNullable(BY_NAME.get(name.toLowerCase(Locale.ROOT)));
    }

    /** The name written in a filter, e.g. "tcp.port". */
    public String fieldName() {
        return fieldName;
    }

    public FieldType type() {
        return type;
    }

    public String description() {
        return description;
    }

    public String example() {
        return example;
    }

    /** The fields this one stands for ("tcp.port" is source or destination port); empty for a plain field. */
    public List<FieldKey> parts() {
        return parts;
    }

    /** The filter that selects packets where this field has the number {@code value}. */
    public String equalTo(long value) {
        return fieldName + " == " + value;
    }

    /** The filter that selects packets where this field has the address {@code value}. */
    public String equalTo(Address value) {
        return fieldName + " == " + value.text();
    }

    /** The filter that selects packets where this field has the text {@code value}. */
    public String equalTo(String value) {
        return fieldName + " == " + quoted(value);
    }

    /** {@code value} as a quoted filter string with quotation marks and backslashes escaped. */
    public static String quoted(String value) {
        StringBuilder text = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') {
                text.append('\\');
            }
            text.append(c);
        }
        return text.append('"').toString();
    }
}
