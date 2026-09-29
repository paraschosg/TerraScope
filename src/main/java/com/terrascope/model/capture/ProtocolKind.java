package com.terrascope.model.capture;

/** The protocol shown in the packet list's Protocol column; drives the row tint. */
public enum ProtocolKind {
    ARP("ARP", ProtocolFamily.LINK),
    ICMP("ICMP", ProtocolFamily.CONTROL),
    ICMPV6("ICMPv6", ProtocolFamily.CONTROL),
    IGMP("IGMP", ProtocolFamily.CONTROL),
    DHCP("DHCP", ProtocolFamily.CONTROL),
    TCP("TCP", ProtocolFamily.TCP),
    UDP("UDP", ProtocolFamily.UDP),
    NTP("NTP", ProtocolFamily.UDP),
    DNS("DNS", ProtocolFamily.NAMES),
    MDNS("mDNS", ProtocolFamily.NAMES),
    LLMNR("LLMNR", ProtocolFamily.NAMES),
    NBNS("NBNS", ProtocolFamily.NAMES),
    HTTP("HTTP", ProtocolFamily.WEB),
    SSDP("SSDP", ProtocolFamily.WEB),
    TLS("TLS", ProtocolFamily.SECURE),
    QUIC("QUIC", ProtocolFamily.SECURE),
    SSH("SSH", ProtocolFamily.SECURE),
    IPV4("IPv4", ProtocolFamily.OTHER),
    IPV6("IPv6", ProtocolFamily.OTHER),
    OTHER("Other", ProtocolFamily.OTHER);

    private final String label;
    private final ProtocolFamily family;

    ProtocolKind(String label, ProtocolFamily family) {
        this.label = label;
        this.family = family;
    }

    public String label() {
        return label;
    }

    public ProtocolFamily family() {
        return family;
    }
}
