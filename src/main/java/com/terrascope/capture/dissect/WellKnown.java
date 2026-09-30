package com.terrascope.capture.dissect;

import java.util.Map;

/** Names of the numbers that appear in packet headers: Ethernet types, IP protocols, ports. */
final class WellKnown {

    private static final Map<Integer, String> ETHER_TYPES = Map.ofEntries(
            Map.entry(0x0800, "IPv4"),
            Map.entry(0x0806, "ARP"),
            Map.entry(0x0842, "Wake-on-LAN"),
            Map.entry(0x8035, "RARP"),
            Map.entry(0x8100, "802.1Q VLAN"),
            Map.entry(0x86dd, "IPv6"),
            Map.entry(0x8863, "PPPoE Discovery"),
            Map.entry(0x8864, "PPPoE Session"),
            Map.entry(0x888e, "802.1X Authentication"),
            Map.entry(0x88a8, "802.1ad Provider Bridge"),
            Map.entry(0x88cc, "LLDP"),
            Map.entry(0x88e1, "HomePlug AV"),
            Map.entry(0x893a, "IEEE 1905.1"));

    private static final Map<Integer, String> IP_PROTOCOLS = Map.ofEntries(
            Map.entry(0, "IPv6 Hop-by-Hop Option"),
            Map.entry(1, "ICMP"),
            Map.entry(2, "IGMP"),
            Map.entry(4, "IPv4 encapsulation"),
            Map.entry(6, "TCP"),
            Map.entry(17, "UDP"),
            Map.entry(41, "IPv6 encapsulation"),
            Map.entry(43, "IPv6 Routing"),
            Map.entry(44, "IPv6 Fragment"),
            Map.entry(47, "GRE"),
            Map.entry(50, "ESP"),
            Map.entry(51, "Authentication Header"),
            Map.entry(58, "ICMPv6"),
            Map.entry(59, "No Next Header"),
            Map.entry(60, "IPv6 Destination Options"),
            Map.entry(89, "OSPF"),
            Map.entry(103, "PIM"),
            Map.entry(112, "VRRP"),
            Map.entry(132, "SCTP"));

    private static final Map<Integer, String> PORTS = Map.ofEntries(
            Map.entry(20, "ftp-data"),
            Map.entry(21, "ftp"),
            Map.entry(22, "ssh"),
            Map.entry(23, "telnet"),
            Map.entry(25, "smtp"),
            Map.entry(53, "domain"),
            Map.entry(67, "bootps"),
            Map.entry(68, "bootpc"),
            Map.entry(80, "http"),
            Map.entry(110, "pop3"),
            Map.entry(123, "ntp"),
            Map.entry(137, "netbios-ns"),
            Map.entry(138, "netbios-dgm"),
            Map.entry(139, "netbios-ssn"),
            Map.entry(143, "imap"),
            Map.entry(161, "snmp"),
            Map.entry(389, "ldap"),
            Map.entry(443, "https"),
            Map.entry(445, "microsoft-ds"),
            Map.entry(465, "smtps"),
            Map.entry(587, "submission"),
            Map.entry(993, "imaps"),
            Map.entry(995, "pop3s"),
            Map.entry(1900, "ssdp"),
            Map.entry(3389, "ms-wbt-server"),
            Map.entry(5353, "mdns"),
            Map.entry(5355, "llmnr"),
            Map.entry(8080, "http-alt"));

    private WellKnown() {
    }

    /** "IPv4 (0x0800)", or "0x1234" for a type without a name. */
    static String etherType(int type) {
        String hex = String.format("0x%04x", type);
        String name = ETHER_TYPES.get(type);
        return name == null ? hex : name + " (" + hex + ")";
    }

    /** "TCP (6)", or "253" for a protocol without a name. */
    static String ipProtocol(int protocol) {
        String name = IP_PROTOCOLS.get(protocol);
        return name == null ? Integer.toString(protocol) : name + " (" + protocol + ")";
    }

    /** "443 (https)", or "51234" for a port without a name. */
    static String port(int port) {
        String name = PORTS.get(port);
        return name == null ? Integer.toString(port) : port + " (" + name + ")";
    }
}
