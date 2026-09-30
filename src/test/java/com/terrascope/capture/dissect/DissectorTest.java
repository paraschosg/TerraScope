package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.capture.ProtocolKind;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static com.terrascope.capture.TestPackets.ACK;
import static com.terrascope.capture.TestPackets.BROADCAST;
import static com.terrascope.capture.TestPackets.HOST6_A;
import static com.terrascope.capture.TestPackets.HOST6_B;
import static com.terrascope.capture.TestPackets.HOST_A;
import static com.terrascope.capture.TestPackets.HOST_B;
import static com.terrascope.capture.TestPackets.MAC_A;
import static com.terrascope.capture.TestPackets.MAC_B;
import static com.terrascope.capture.TestPackets.PSH;
import static com.terrascope.capture.TestPackets.RST;
import static com.terrascope.capture.TestPackets.SYN;
import static com.terrascope.capture.TestPackets.ascii;
import static com.terrascope.capture.TestPackets.concat;
import static com.terrascope.capture.TestPackets.cut;
import static com.terrascope.capture.TestPackets.dnsAnswer;
import static com.terrascope.capture.TestPackets.dnsHeader;
import static com.terrascope.capture.TestPackets.dnsName;
import static com.terrascope.capture.TestPackets.dnsQuestion;
import static com.terrascope.capture.TestPackets.ethernet;
import static com.terrascope.capture.TestPackets.ethernet4;
import static com.terrascope.capture.TestPackets.ethernet6;
import static com.terrascope.capture.TestPackets.hex;
import static com.terrascope.capture.TestPackets.icmp;
import static com.terrascope.capture.TestPackets.ip4;
import static com.terrascope.capture.TestPackets.ip6;
import static com.terrascope.capture.TestPackets.ipv4;
import static com.terrascope.capture.TestPackets.ipv6;
import static com.terrascope.capture.TestPackets.loopback;
import static com.terrascope.capture.TestPackets.mac;
import static com.terrascope.capture.TestPackets.padded;
import static com.terrascope.capture.TestPackets.tcp;
import static com.terrascope.capture.TestPackets.tcpFromA;
import static com.terrascope.capture.TestPackets.tcpFromB;
import static com.terrascope.capture.TestPackets.u16;
import static com.terrascope.capture.TestPackets.u32;
import static com.terrascope.capture.TestPackets.u8;
import static com.terrascope.capture.TestPackets.udp;
import static com.terrascope.capture.TestPackets.udpFromA;
import static com.terrascope.capture.TestPackets.udpFromB;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Hand-built packets for every protocol TerraScope decodes, whole, cut short and broken. */
class DissectorTest {

    private static byte[] arpRequest(String sender, String target) {
        return concat(u16(1), u16(0x0800), u8(6), u8(4), u16(1), mac(MAC_A), ip4(sender), new byte[6], ip4(target));
    }

    @Test
    void arpRequestNamesWhoIsAsked() {
        Dissected packet = Dissected.ethernet(padded(ethernet(BROADCAST, MAC_A, 0x0806,
                arpRequest(HOST_A, "192.168.1.1")), 60));
        assertEquals(ProtocolKind.ARP, packet.kind());
        assertEquals("Who has 192.168.1.1? Tell 192.168.1.42", packet.info);
        assertEquals(List.of("Ethernet II", "Address Resolution Protocol", "Padding"), packet.layerNames());
        assertEquals(List.of("1"), packet.reported(FieldKey.ARP_OPCODE));
        assertEquals(List.of(MAC_A), packet.reported(FieldKey.ETH_SRC));
        assertEquals(BROADCAST, packet.value("Ethernet II", "Destination"));
        assertEquals("eth.dst == FF:FF:FF:FF:FF:FF", packet.field("Ethernet II", "Destination").filterExpression());
        assertEquals(Set.of(), packet.notes());
    }

    @Test
    void arpReplyAndGratuitousArp() {
        byte[] reply = concat(u16(1), u16(0x0800), u8(6), u8(4), u16(2), mac(MAC_B), ip4("192.168.1.1"),
                mac(MAC_A), ip4(HOST_A));
        assertEquals("192.168.1.1 is at 02:00:00:00:00:0B",
                Dissected.ethernet(ethernet(MAC_A, MAC_B, 0x0806, reply)).info);
        assertEquals("Gratuitous ARP for 192.168.1.42 (Request)",
                Dissected.ethernet(ethernet(BROADCAST, MAC_A, 0x0806, arpRequest(HOST_A, HOST_A))).info);
        assertEquals("Who has 192.168.1.9? (ARP Probe)",
                Dissected.ethernet(ethernet(BROADCAST, MAC_A, 0x0806, arpRequest("0.0.0.0", "192.168.1.9"))).info);
    }

    @Test
    void tcpSynShowsFlagsWindowAndOptions() {
        byte[] options = hex("020405b4", "01030308", "0101", "0402");
        Dissected packet = Dissected.ethernet(ethernet4(ipv4(HOST_A, HOST_B, 6,
                tcp(51000, 443, 1000, 0, SYN, 64240, options, new byte[0]))));
        assertEquals(ProtocolKind.TCP, packet.kind());
        assertEquals("51000 → 443 [SYN] Seq=1000 Win=64240 Len=0 MSS=1460 WS=256 SACK_PERM", packet.info);
        assertEquals(Set.of(PacketNote.TCP_SYN), packet.notes());
        assertEquals(51000, packet.frame.sourcePort());
        assertEquals(443, packet.frame.destinationPort());
        assertEquals(8, packet.frame.tcpWindowShift());
        PacketField port = packet.field("Transmission Control Protocol", "Destination port");
        assertEquals("443 (https)", port.value());
        assertEquals("tcp.dstport == 443", port.filterExpression());
        assertEquals(36, port.offset());
        assertEquals(2, port.length());
        PacketLayer tcp = packet.layer("Transmission Control Protocol");
        assertEquals(34, tcp.offset());
        assertEquals(32, tcp.length());
        assertEquals(ProtocolFamily.TCP, tcp.family());
        assertFalse(tcp.malformed());
        assertEquals("tcp.flags.syn == 1", packet.field("Transmission Control Protocol", "Syn").filterExpression());
    }

    @Test
    void tcpResetRaisesTheResetNote() {
        Dissected packet = Dissected.ethernet(tcpFromB(443, 5000, 1001, RST | ACK, new byte[0]));
        assertEquals(Set.of(PacketNote.TCP_RESET), packet.notes());
        assertEquals("443 → 51000 [RST, ACK] Seq=5000 Ack=1001 Win=65535 Len=0", packet.info);
    }

    @Test
    void tcpSegmentShownRelativeToItsStream() {
        byte[] bytes = tcpFromA(8080, 1001, 5001, PSH | ACK, ascii("hello"));
        Dissected packet = Dissected.of(bytes, Dissector.LINK_ETHERNET, new StreamView(3, true, 1000, 5000, 7, 0));
        assertEquals("51000 → 8080 [PSH, ACK] Seq=1 Ack=1 Win=8222720 Len=5", packet.info);
        assertEquals("tcp.stream == 3", packet.field("Transmission Control Protocol", "[Stream index]")
                .filterExpression());
        assertEquals(List.of("Ethernet II", "Internet Protocol Version 4", "Transmission Control Protocol", "Data"),
                packet.layerNames());
    }

    @Test
    void tcpHeaderWithDataOffsetBeyondThePacketIsMalformed() {
        byte[] segment = tcp(51000, 80, 1, 1, ACK, 100, new byte[0]);
        segment[12] = (byte) 0xf0;
        Dissected packet = Dissected.ethernet(ethernet4(ipv4(HOST_A, HOST_B, 6, segment)));
        assertTrue(packet.notes().contains(PacketNote.MALFORMED));
        assertTrue(packet.layer("Transmission Control Protocol").malformed());
        assertTrue(packet.info.endsWith("[incomplete header]"), packet.info);
    }

    @Test
    void tcpHeaderLengthBelowTwentyIsBogus() {
        byte[] segment = tcp(51000, 80, 1, 1, ACK, 100, ascii("xyz"));
        segment[12] = (byte) 0x30;
        Dissected packet = Dissected.ethernet(ethernet4(ipv4(HOST_A, HOST_B, 6, segment)));
        assertTrue(packet.notes().contains(PacketNote.MALFORMED));
        assertTrue(packet.info.endsWith("[bogus header length]"), packet.info);
    }

    @Test
    void ipv4HeaderLengthBelowFiveIsInvalid() {
        byte[] datagram = ipv4(HOST_A, HOST_B, 17, udp(1, 2, new byte[4]));
        datagram[0] = 0x44;
        Dissected packet = Dissected.ethernet(ethernet4(datagram));
        assertEquals(ProtocolKind.IPV4, packet.kind());
        assertTrue(packet.notes().contains(PacketNote.MALFORMED));
        assertEquals("IPv4, bogus header", packet.info);
        assertTrue(packet.value("Internet Protocol Version 4", "[Problem]").contains("below the minimum"));
    }

    @Test
    void ipv4TotalLengthBeyondThePacketIsInvalidUnlessTheCaptureCutIt() {
        byte[] datagram = ipv4(HOST_A, HOST_B, 17, udp(1, 2, new byte[40]));
        byte[] frame = ethernet4(datagram);
        Dissected cutByCapture = Dissected.truncated(cut(frame, 50), frame.length);
        assertEquals(Set.of(PacketNote.TRUNCATED), cutByCapture.notes());
        assertTrue(cutByCapture.layer("User Datagram Protocol").fields().size() > 0);
        Dissected broken = Dissected.ethernet(cut(frame, 50));
        assertTrue(broken.notes().contains(PacketNote.MALFORMED));
        assertFalse(broken.notes().contains(PacketNote.TRUNCATED));
    }

    @Test
    void ipv4FragmentIsNotDecodedFurther() {
        Dissected packet = Dissected.ethernet(ethernet4(ipv4(HOST_A, HOST_B, 17, 0x2000, new byte[0],
                udp(1, 2, new byte[16]))));
        assertTrue(packet.frame.fragment());
        assertEquals(-1, packet.frame.sourcePort());
        assertTrue(packet.info.startsWith("Fragmented IP protocol (proto=UDP (17), off=0"), packet.info);
    }

    @Test
    void ipv4OptionsAreCovered() {
        Dissected packet = Dissected.ethernet(ethernet4(ipv4(HOST_A, HOST_B, 1, 0, hex("94040000"),
                icmp(8, 0, hex("00010001")))));
        assertEquals("4 bytes", packet.value("Internet Protocol Version 4", "Options"));
        assertEquals(24, packet.layer("Internet Protocol Version 4").length());
        assertEquals(ProtocolKind.ICMP, packet.kind());
    }

    @Test
    void icmpEchoShowsIdentifierSequenceAndTtl() {
        Dissected packet = Dissected.ethernet(ethernet4(ipv4(HOST_A, HOST_B, 1, icmp(8, 0, hex("00010002",
                "6162636465666768")))));
        assertEquals(ProtocolKind.ICMP, packet.kind());
        assertEquals("Echo (ping) request id=0x0001, seq=2, ttl=64", packet.info);
        assertEquals(List.of("8"), packet.reported(FieldKey.ICMP_TYPE));
    }

    @Test
    void icmpPortUnreachableQuotesTheDatagram() {
        byte[] quoted = ipv4(HOST_B, HOST_A, 17, udp(5353, 40000, new byte[0]));
        Dissected packet = Dissected.ethernet(ethernet4(ipv4(HOST_A, HOST_B, 1, icmp(3, 3, concat(new byte[4],
                quoted)))));
        assertEquals("Destination unreachable (Port unreachable)", packet.info);
        assertEquals(Set.of(PacketNote.ICMP_UNREACHABLE), packet.notes());
        assertEquals(HOST_B + " → " + HOST_A + ", UDP 5353 → 40000",
                packet.value("Internet Control Message Protocol", "Quoted datagram"));
        assertEquals(-1, packet.frame.sourcePort(), "the quoted ports are not the packet's own");
    }

    @Test
    void ipv6WithHopByHopOptionCarriesUdp() {
        byte[] hopByHop = concat(u8(17), u8(0), hex("050200000100"));
        Dissected packet = Dissected.ethernet(ethernet6(ipv6(HOST6_A, HOST6_B, 0,
                concat(hopByHop, udp(5000, 6000, ascii("hi"))))));
        assertEquals(ProtocolKind.UDP, packet.kind());
        assertEquals(List.of("Ethernet II", "Internet Protocol Version 6", "IPv6 Hop-by-Hop Options",
                "User Datagram Protocol", "Data"), packet.layerNames());
        assertEquals("5000 → 6000 Len=2", packet.info);
        assertEquals(AddressKind.IPV6, packet.frame.addressKind());
        assertEquals("ipv6.src == fe80::1",
                packet.field("Internet Protocol Version 6", "Source address").filterExpression());
    }

    @Test
    void ipv6ExtensionChainLongerThanTheLimitStopsSafely() {
        byte[] chain = new byte[0];
        for (int i = 0; i < 10; i++) {
            chain = concat(chain, concat(u8(i == 9 ? 59 : 60), u8(0), new byte[6]));
        }
        Dissected packet = Dissected.ethernet(ethernet6(ipv6(HOST6_A, HOST6_B, 60, chain)));
        assertEquals(ProtocolKind.IPV6, packet.kind());
        assertTrue(packet.layers.size() <= Frame.MAX_LAYERS);
    }

    @Test
    void icmpv6NeighborSolicitation() {
        byte[] body = concat(new byte[4], ip6("fe80::2"), hex("0101"), mac(MAC_A));
        Dissected packet = Dissected.ethernet(ethernet6(ipv6(HOST6_A, "ff02::1:ff00:2", 58, icmp(135, 0, body))));
        assertEquals(ProtocolKind.ICMPV6, packet.kind());
        assertEquals("Neighbor Solicitation for fe80::2 from 02:00:00:00:00:0A", packet.info);
    }

    @Test
    void igmpMembershipReport() {
        byte[] report = concat(u8(0x16), u8(0), u16(0), ip4("239.255.255.250"));
        Dissected packet = Dissected.ethernet(ethernet4(ipv4(HOST_A, "239.255.255.250", 2, report)));
        assertEquals(ProtocolKind.IGMP, packet.kind());
        assertEquals("Membership Report group 239.255.255.250", packet.info);
    }

    private static byte[] dnsQuery(int id, String name) {
        return concat(dnsHeader(id, 0x0100, 1, 0, 0, 0), dnsQuestion(name, 1));
    }

    @Test
    void dnsQueryAndAnswer() {
        Dissected query = Dissected.ethernet(udpFromA(50000, 53, dnsQuery(0x1a2b, "example.com")));
        assertEquals(ProtocolKind.DNS, query.kind());
        assertEquals("Standard query 0x1a2b A example.com", query.info);
        assertEquals(List.of("example.com"), query.reported(FieldKey.DNS_QRY_NAME));
        assertEquals("dns.qry.name == \"example.com\"", query.field("Domain Name System", "Name").filterExpression());

        byte[] response = concat(dnsHeader(0x1a2b, 0x8180, 1, 1, 0, 0), dnsQuestion("example.com", 1),
                dnsAnswer(1, 300, ip4("93.184.216.34")));
        Dissected answer = Dissected.ethernet(udpFromB(53, 50000, response));
        assertEquals("Standard query response 0x1a2b A example.com A 93.184.216.34", answer.info);
        assertEquals(Set.of(), answer.notes());
        assertEquals(List.of("0"), answer.reported(FieldKey.DNS_FLAGS_RCODE));
    }

    @Test
    void dnsErrorResponseRaisesTheNote() {
        byte[] response = concat(dnsHeader(7, 0x8183, 1, 0, 0, 0), dnsQuestion("nowhere.invalid", 1));
        Dissected packet = Dissected.ethernet(udpFromB(53, 50000, response));
        assertEquals(Set.of(PacketNote.DNS_ERROR), packet.notes());
        assertTrue(packet.info.contains("No such name"), packet.info);
        assertEquals(List.of("3"), packet.reported(FieldKey.DNS_FLAGS_RCODE));
    }

    @Test
    void dnsCompressionLoopAndPointerPastTheEndDoNotHang() {
        byte[] loop = concat(dnsHeader(1, 0x0100, 1, 0, 0, 0), hex("c00c"), u16(1), u16(1));
        Dissected looping = Dissected.ethernet(udpFromA(50000, 53, loop));
        assertEquals(ProtocolKind.DNS, looping.kind());
        assertTrue(looping.notes().contains(PacketNote.MALFORMED));
        byte[] pastEnd = concat(dnsHeader(1, 0x0100, 1, 0, 0, 0), hex("c3ff"), u16(1), u16(1));
        assertTrue(Dissected.ethernet(udpFromA(50000, 53, pastEnd)).notes().contains(PacketNote.MALFORMED));
    }

    @Test
    void dnsOverTcpStartsWithItsLength() {
        byte[] message = dnsQuery(9, "example.org");
        Dissected packet = Dissected.ethernet(tcpFromA(53, 1, 1, PSH | ACK, concat(u16(message.length), message)));
        assertEquals(ProtocolKind.DNS, packet.kind());
        assertEquals("Standard query 0x0009 A example.org", packet.info);
    }

    @Test
    void multicastAndLinkLocalNameServices() {
        byte[] mdns = concat(dnsHeader(0, 0, 1, 0, 0, 0), concat(dnsName("printer.local"), u16(1), u16(0x8001)));
        Dissected multicast = Dissected.ethernet(udpFromA(5353, 5353, mdns));
        assertEquals(ProtocolKind.MDNS, multicast.kind());
        assertEquals("Standard query 0x0000 A printer.local, \"QU\" question", multicast.info);

        Dissected llmnr = Dissected.ethernet(udpFromA(50001, 5355, dnsQuery(0x42, "desktop")));
        assertEquals(ProtocolKind.LLMNR, llmnr.kind());
        assertEquals(List.of("desktop"), llmnr.reported(FieldKey.DNS_QRY_NAME));

        byte[] netbiosName = concat(u8(32), ascii("FEEFFDFEEFCACACACACACACACACACAAA"), u8(0));
        byte[] nbns = concat(dnsHeader(0x8001, 0x0110, 1, 0, 0, 0), netbiosName, u16(32), u16(1));
        Dissected netbios = Dissected.ethernet(udpFromA(137, 137, nbns));
        assertEquals(ProtocolKind.NBNS, netbios.kind());
        assertTrue(netbios.info.startsWith("Name query"), netbios.info);
        assertTrue(netbios.reported(FieldKey.DNS_QRY_NAME).isEmpty(), "NBNS is not dns.qry.name");
    }

    private static byte[] dhcpDiscover(boolean withEnd) {
        byte[] fixed = concat(u8(1), u8(1), u8(6), u8(0), u32(0x3903f326L), u16(0), u16(0x8000), new byte[16],
                mac(MAC_A), new byte[10], new byte[64], new byte[128]);
        byte[] options = concat(u32(0x63825363L), hex("350101"), hex("3204c0a8012a"), withEnd ? u8(255) : new byte[0]);
        return concat(fixed, options);
    }

    @Test
    void dhcpDiscover() {
        Dissected packet = Dissected.ethernet(ethernet(BROADCAST, MAC_A, 0x0800, ipv4("0.0.0.0",
                "255.255.255.255", 17, udp(68, 67, dhcpDiscover(true)))));
        assertEquals(ProtocolKind.DHCP, packet.kind());
        assertEquals("DHCP Discover - Transaction ID 0x3903f326", packet.info);
        Dissected withoutEnd = Dissected.ethernet(udpFromA(68, 67, dhcpDiscover(false)));
        assertEquals(ProtocolKind.DHCP, withoutEnd.kind());
    }

    @Test
    void ntpClientRequest() {
        byte[] ntp = concat(u8(0x23), new byte[47]);
        Dissected packet = Dissected.ethernet(udpFromA(50123, 123, ntp));
        assertEquals(ProtocolKind.NTP, packet.kind());
        assertEquals("NTP Version 4, client", packet.info);
    }

    @Test
    void ssdpSearchOverUdp() {
        byte[] search = ascii("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n"
                + "MX: 1\r\nST: ssdp:all\r\n\r\n");
        Dissected packet = Dissected.ethernet(ethernet4(ipv4(HOST_A, "239.255.255.250", 17,
                udp(50000, 1900, search))));
        assertEquals(ProtocolKind.SSDP, packet.kind());
        assertEquals("M-SEARCH * HTTP/1.1", packet.info);
    }

    @Test
    void httpRequestAndErrorResponse() {
        byte[] request = ascii("GET /index.html HTTP/1.1\r\nHost: example.com\r\nUser-Agent: test\r\n\r\n");
        Dissected get = Dissected.ethernet(tcpFromA(80, 1, 1, PSH | ACK, request));
        assertEquals(ProtocolKind.HTTP, get.kind());
        assertEquals("GET /index.html HTTP/1.1", get.info);
        assertEquals(List.of("example.com"), get.reported(FieldKey.HTTP_HOST));
        assertEquals(List.of("GET"), get.reported(FieldKey.HTTP_REQUEST_METHOD));
        assertEquals("http.host == \"example.com\"", get.field("Hypertext Transfer Protocol", "Host")
                .filterExpression());

        byte[] response = ascii("HTTP/1.1 404 Not Found\r\nContent-Type: text/html; charset=utf-8\r\n\r\n<h1>");
        Dissected notFound = Dissected.ethernet(tcpFromB(80, 1, 72, PSH | ACK, response));
        assertEquals("HTTP/1.1 404 Not Found (text/html)", notFound.info);
        assertEquals(Set.of(PacketNote.HTTP_ERROR), notFound.notes());
        assertEquals(List.of("404"), notFound.reported(FieldKey.HTTP_RESPONSE_CODE));
    }

    @Test
    void httpHeadThatGoesOnInTheNextSegmentIsNotMalformed() {
        byte[] request = ascii("POST /login HTTP/1.1\r\nHost: example.com\r\nContent-Le");
        Dissected packet = Dissected.ethernet(tcpFromA(80, 1, 1, PSH | ACK, request));
        assertEquals(ProtocolKind.HTTP, packet.kind());
        assertFalse(packet.notes().contains(PacketNote.MALFORMED));
    }

    @Test
    void textWithoutLineEndIsNotHttp() {
        Dissected packet = Dissected.ethernet(tcpFromA(80, 1, 1, PSH | ACK, ascii("GET / HTTP/1.1 and no end")));
        assertEquals(ProtocolKind.TCP, packet.kind());
    }

    static byte[] clientHello(String serverName) {
        byte[] name = ascii(serverName);
        byte[] sni = concat(u16(0), u16(name.length + 5), u16(name.length + 3), u8(0), u16(name.length), name);
        byte[] versions = concat(u16(43), u16(5), u8(4), u16(0x0304), u16(0x0303));
        byte[] extensions = concat(sni, versions);
        byte[] body = concat(u16(0x0303), new byte[32], u8(0), u16(4), u16(0x1301), u16(0xc02f), u8(1), u8(0),
                u16(extensions.length), extensions);
        byte[] handshake = concat(u8(1), u8(0), u16(body.length), body);
        return concat(u8(22), u16(0x0301), u16(handshake.length), handshake);
    }

    @Test
    void tlsClientHelloNamesTheServer() {
        Dissected packet = Dissected.ethernet(tcpFromA(443, 1, 1, PSH | ACK, clientHello("example.com")));
        assertEquals(ProtocolKind.TLS, packet.kind());
        assertEquals("Client Hello (SNI=example.com)", packet.info);
        assertEquals(List.of("example.com"), packet.reported(FieldKey.TLS_SERVER_NAME));
        assertEquals(List.of("1"), packet.reported(FieldKey.TLS_HANDSHAKE_TYPE));
        assertEquals(ProtocolFamily.SECURE, packet.layer("Transport Layer Security").family());
    }

    @Test
    void tlsServerHelloAndApplicationData() {
        byte[] extensions = concat(u16(43), u16(2), u16(0x0304));
        byte[] body = concat(u16(0x0303), new byte[32], u8(0), u16(0x1301), u8(0), u16(extensions.length),
                extensions);
        byte[] hello = concat(u8(22), u16(0x0303), u16(body.length + 4), u8(2), u8(0), u16(body.length), body);
        byte[] data = concat(u8(23), u16(0x0303), u16(5), new byte[5]);
        Dissected packet = Dissected.ethernet(tcpFromB(443, 1, 1, PSH | ACK, concat(hello, data)));
        assertEquals("Server Hello, Application Data", packet.info);
    }

    @Test
    void tlsRecordLongerThanThePacketContinues() {
        byte[] record = concat(u8(23), u16(0x0303), u16(16000), new byte[100]);
        Dissected packet = Dissected.ethernet(tcpFromB(443, 1, 1, ACK, record));
        assertEquals(ProtocolKind.TLS, packet.kind());
        assertFalse(packet.notes().contains(PacketNote.MALFORMED));
    }

    @Test
    void quicInitialIsRecognisedWithoutDecrypting() {
        byte[] initial = concat(u8(0xc3), u32(1), u8(8), hex("0102030405060708"), u8(0), u8(0), hex("4050"),
                new byte[80]);
        Dissected packet = Dissected.ethernet(udpFromA(50000, 443, initial));
        assertEquals(ProtocolKind.QUIC, packet.kind());
        assertTrue(packet.info.startsWith("Initial"), packet.info);
    }

    @Test
    void shortHeaderQuicNeedsAKnownConversation() {
        byte[] shortHeader = concat(u8(0x43), new byte[40]);
        byte[] bytes = udpFromA(50000, 443, shortHeader);
        assertEquals(ProtocolKind.UDP, Dissected.ethernet(bytes).kind());
        Frame frame = new Frame();
        Dissector.scanHeaders(frame, bytes, bytes.length, bytes.length, Dissector.LINK_ETHERNET, null);
        Dissector.scanPayload(frame, true);
        assertEquals(ProtocolKind.QUIC, frame.kind());
    }

    @Test
    void sshBanner() {
        Dissected packet = Dissected.ethernet(tcpFromB(22, 1, 1, PSH | ACK, ascii("SSH-2.0-OpenSSH_9.6\r\n")));
        assertEquals(ProtocolKind.SSH, packet.kind());
        assertEquals("Server: Protocol (SSH-2.0-OpenSSH_9.6)", packet.info);
    }

    @Test
    void longBannerWithoutLineEndKeepsTheInfoShort() {
        byte[] banner = concat(ascii("SSH-2.0-"), ascii("x".repeat(3000)));
        Dissected packet = Dissected.ethernet(tcpFromB(22, 1, 1, PSH | ACK, banner));
        assertEquals(ProtocolKind.SSH, packet.kind());
        assertTrue(packet.info.length() <= Dissector.LONGEST_INFO, "info of " + packet.info.length());
    }

    @Test
    void loopbackCarriesIpv4AndIpv6() {
        Dissected four = Dissected.loopback(loopback(2, ipv4("127.0.0.1", "127.0.0.1", 6,
                tcp(50000, 8080, 1, 0, SYN, 65535, new byte[0]))));
        assertEquals(List.of("Null/Loopback", "Internet Protocol Version 4", "Transmission Control Protocol"),
                four.layerNames());
        assertEquals(ProtocolKind.TCP, four.kind());
        assertFalse(four.frame.hasMac());
        Dissected six = Dissected.loopback(loopback(23, ipv6("::1", "::1", 17, udp(1, 2, new byte[0]))));
        assertEquals(ProtocolKind.UDP, six.kind());
    }

    @Test
    void unknownEtherTypeIsData() {
        Dissected packet = Dissected.ethernet(ethernet(MAC_B, MAC_A, 0x88cc, new byte[20]));
        assertEquals(ProtocolKind.OTHER, packet.kind());
        assertEquals("Ethernet II, type LLDP (0x88cc)", packet.info);
        assertEquals(List.of("Ethernet II", "Data"), packet.layerNames());
    }

    @Test
    void vlanTaggedFrame() {
        byte[] tagged = ethernet(MAC_B, MAC_A, 0x8100, concat(u16(0x0064), u16(0x0800),
                ipv4(HOST_A, HOST_B, 17, udp(1, 2, new byte[2]))));
        Dissected packet = Dissected.ethernet(tagged);
        assertEquals(List.of("Ethernet II", "802.1Q Virtual LAN", "Internet Protocol Version 4",
                "User Datagram Protocol", "Data"), packet.layerNames());
        assertEquals(ProtocolKind.UDP, packet.kind());
    }

    @Test
    void emptyAndTinyPacketsNeverThrow() {
        assertEquals("Empty frame", Dissected.ethernet(new byte[0]).info);
        Dissected oneByte = Dissected.ethernet(new byte[1]);
        assertTrue(oneByte.notes().contains(PacketNote.MALFORMED));
        assertEquals(ProtocolKind.OTHER, oneByte.kind());
        assertEquals(ProtocolKind.OTHER, Dissected.loopback(new byte[3]).kind());
    }

    @Test
    void packetCutInsideEveryHeaderIsSafe() {
        List<byte[]> packets = List.of(
                tcpFromA(443, 1, 1, PSH | ACK, clientHello("example.com")),
                udpFromA(50000, 53, dnsQuery(1, "example.com")),
                tcpFromA(80, 1, 1, PSH | ACK, ascii("GET / HTTP/1.1\r\nHost: a\r\n\r\n")),
                ethernet6(ipv6(HOST6_A, HOST6_B, 58, icmp(128, 0, hex("00010001")))),
                udpFromA(68, 67, dhcpDiscover(true)));
        for (byte[] whole : packets) {
            for (int length = 0; length < whole.length; length++) {
                Dissected cutByCapture = Dissected.truncated(cut(whole, length), whole.length);
                assertTrue(length == 0 || cutByCapture.notes().contains(PacketNote.TRUNCATED));
                assertFalse(cutByCapture.notes().contains(PacketNote.MALFORMED),
                        "a packet the capture cut short is not malformed, length " + length);
                Dissected.ethernet(cut(whole, length));
            }
        }
    }
}
