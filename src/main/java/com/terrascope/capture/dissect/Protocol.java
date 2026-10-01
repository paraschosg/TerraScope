package com.terrascope.capture.dissect;

import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.capture.ProtocolKind;

/**
 * Every layer the dissector can name, in stacking order: link, network, transport, application.
 * The order is what the protocol hierarchy nests by.
 */
public enum Protocol {
    ETHERNET("Ethernet II", "Ethernet", "eth", ProtocolFamily.LINK, null),
    LOOPBACK("Null/Loopback", "Loopback", null, ProtocolFamily.LINK, null),
    VLAN("802.1Q Virtual LAN", "VLAN", "vlan", ProtocolFamily.LINK, null),
    LLC("Logical-Link Control", "LLC", "llc", ProtocolFamily.LINK, null),
    ARP("Address Resolution Protocol", "ARP", "arp", ProtocolFamily.LINK, ProtocolKind.ARP),
    IPV4("Internet Protocol Version 4", "IPv4", "ip", ProtocolFamily.OTHER, ProtocolKind.IPV4),
    IPV6("Internet Protocol Version 6", "IPv6", "ipv6", ProtocolFamily.OTHER, ProtocolKind.IPV6),
    IPV6_EXTENSION("IPv6 Extension Header", "IPv6 extension", null, ProtocolFamily.OTHER, null),
    ICMP("Internet Control Message Protocol", "ICMP", "icmp", ProtocolFamily.CONTROL, ProtocolKind.ICMP),
    ICMPV6("Internet Control Message Protocol v6", "ICMPv6", "icmpv6", ProtocolFamily.CONTROL,
            ProtocolKind.ICMPV6),
    IGMP("Internet Group Management Protocol", "IGMP", "igmp", ProtocolFamily.CONTROL, ProtocolKind.IGMP),
    TCP("Transmission Control Protocol", "TCP", "tcp", ProtocolFamily.TCP, ProtocolKind.TCP),
    UDP("User Datagram Protocol", "UDP", "udp", ProtocolFamily.UDP, ProtocolKind.UDP),
    DNS("Domain Name System", "DNS", "dns", ProtocolFamily.NAMES, ProtocolKind.DNS),
    MDNS("Multicast Domain Name System", "mDNS", "mdns", ProtocolFamily.NAMES, ProtocolKind.MDNS),
    LLMNR("Link-Local Multicast Name Resolution", "LLMNR", "llmnr", ProtocolFamily.NAMES, ProtocolKind.LLMNR),
    NBNS("NetBIOS Name Service", "NBNS", "nbns", ProtocolFamily.NAMES, ProtocolKind.NBNS),
    DHCP("Dynamic Host Configuration Protocol", "DHCP", "dhcp", ProtocolFamily.CONTROL, ProtocolKind.DHCP),
    NTP("Network Time Protocol", "NTP", "ntp", ProtocolFamily.UDP, ProtocolKind.NTP),
    SSDP("Simple Service Discovery Protocol", "SSDP", "ssdp", ProtocolFamily.WEB, ProtocolKind.SSDP),
    HTTP("Hypertext Transfer Protocol", "HTTP", "http", ProtocolFamily.WEB, ProtocolKind.HTTP),
    TLS("Transport Layer Security", "TLS", "tls", ProtocolFamily.SECURE, ProtocolKind.TLS),
    QUIC("QUIC", "QUIC", "quic", ProtocolFamily.SECURE, ProtocolKind.QUIC),
    SSH("SSH Protocol", "SSH", "ssh", ProtocolFamily.SECURE, ProtocolKind.SSH),
    DATA("Data", "Data", "data", ProtocolFamily.OTHER, null),
    PADDING("Padding", "Padding", null, ProtocolFamily.LINK, null);

    private static final Protocol[] VALUES = values();

    private final String title;
    private final String shortName;
    private final String filterName;
    private final ProtocolFamily family;
    private final ProtocolKind kind;

    Protocol(String title, String shortName, String filterName, ProtocolFamily family, ProtocolKind kind) {
        this.title = title;
        this.shortName = shortName;
        this.filterName = filterName;
        this.family = family;
        this.kind = kind;
    }

    public static Protocol of(int ordinal) {
        return VALUES[ordinal];
    }

    /** Name of the layer in the detail tree, e.g. "Transmission Control Protocol". */
    public String title() {
        return title;
    }

    /** Name in the protocol hierarchy, e.g. "TCP". */
    public String shortName() {
        return shortName;
    }

    /** The word that selects this layer in a display filter, or null when there is none. */
    public String filterName() {
        return filterName;
    }

    public ProtocolFamily family() {
        return family;
    }

    /** The packet-list protocol this layer stands for, or null for layers that never top a packet. */
    public ProtocolKind kind() {
        return kind;
    }

    /** This layer's bit in a packet's layer mask. */
    public int bit() {
        return 1 << ordinal();
    }
}
