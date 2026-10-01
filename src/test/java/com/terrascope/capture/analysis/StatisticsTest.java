package com.terrascope.capture.analysis;

import com.terrascope.capture.TestStores;
import com.terrascope.capture.filter.DisplayFilter;
import com.terrascope.capture.store.Packets;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.EndpointStat;
import com.terrascope.model.capture.IoBucket;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.ProtocolNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.terrascope.capture.TestPackets.ACK;
import static com.terrascope.capture.TestPackets.BROADCAST;
import static com.terrascope.capture.TestPackets.FIN;
import static com.terrascope.capture.TestPackets.HOST_A;
import static com.terrascope.capture.TestPackets.HOST_B;
import static com.terrascope.capture.TestPackets.MAC_A;
import static com.terrascope.capture.TestPackets.MAC_B;
import static com.terrascope.capture.TestPackets.PSH;
import static com.terrascope.capture.TestPackets.SYN;
import static com.terrascope.capture.TestPackets.ascii;
import static com.terrascope.capture.TestPackets.concat;
import static com.terrascope.capture.TestPackets.dnsHeader;
import static com.terrascope.capture.TestPackets.dnsQuestion;
import static com.terrascope.capture.TestPackets.ethernet;
import static com.terrascope.capture.TestPackets.ethernet4;
import static com.terrascope.capture.TestPackets.hex;
import static com.terrascope.capture.TestPackets.icmp;
import static com.terrascope.capture.TestPackets.ip4;
import static com.terrascope.capture.TestPackets.ipv4;
import static com.terrascope.capture.TestPackets.mac;
import static com.terrascope.capture.TestPackets.tcpFromA;
import static com.terrascope.capture.TestPackets.tcpFromB;
import static com.terrascope.capture.TestPackets.u16;
import static com.terrascope.capture.TestPackets.u8;
import static com.terrascope.capture.TestPackets.udpFromA;
import static com.terrascope.capture.TestPackets.udpFromB;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatisticsTest {

    @TempDir
    Path folder;

    /** 5 TCP (2 carrying HTTP), 2 DNS, 1 ARP, 1 ICMP: nine packets one millisecond apart. */
    private static List<byte[]> capture() {
        byte[] request = ascii("GET / HTTP/1.1\r\nHost: a\r\n\r\n");
        byte[] response = ascii("HTTP/1.1 200 OK\r\n\r\n");
        return List.of(
                tcpFromA(80, 100, 0, SYN, new byte[0]),
                tcpFromB(80, 500, 101, SYN | ACK, new byte[0]),
                tcpFromA(80, 101, 501, PSH | ACK, request),
                tcpFromB(80, 501, 101 + request.length, PSH | ACK, response),
                tcpFromA(80, 101 + request.length, 501 + response.length, FIN | ACK, new byte[0]),
                udpFromA(50000, 53, concat(dnsHeader(1, 0x0100, 1, 0, 0, 0), dnsQuestion("a.example", 1))),
                udpFromB(53, 50000, concat(dnsHeader(1, 0x8180, 1, 0, 0, 0), dnsQuestion("a.example", 1))),
                ethernet(BROADCAST, MAC_A, 0x0806, concat(u16(1), u16(0x0800), u8(6), u8(4), u16(1), mac(MAC_A),
                        ip4(HOST_A), new byte[6], ip4("192.168.1.1"))),
                ethernet4(ipv4(HOST_A, HOST_B, 1, icmp(8, 0, hex("00010001")))));
    }

    private static long bytes(List<byte[]> packets, int... indexes) {
        long sum = 0;
        for (int index : indexes) {
            sum += packets.get(index).length;
        }
        return sum;
    }

    private static ProtocolNode child(ProtocolNode node, String name) {
        return node.children().stream().filter(child -> child.name().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("no " + name + " below " + node.name()));
    }

    @Test
    void protocolHierarchyNestsByLayer() {
        List<byte[]> packets = capture();
        try (Packets store = TestStores.ethernet(folder, packets)) {
            ProtocolNode root = Statistics.protocolHierarchy(store, DisplayFilter.ALL);
            assertEquals("Frames", root.name());
            assertEquals(9, root.packets());
            assertEquals(bytes(packets, 0, 1, 2, 3, 4, 5, 6, 7, 8), root.bytes());
            ProtocolNode ethernet = child(root, "Ethernet");
            assertEquals(9, ethernet.packets());
            assertEquals(1, child(ethernet, "ARP").packets());
            ProtocolNode ip = child(ethernet, "IPv4");
            assertEquals(8, ip.packets());
            ProtocolNode tcp = child(ip, "TCP");
            assertEquals(5, tcp.packets());
            assertEquals(2, child(tcp, "HTTP").packets());
            assertEquals(bytes(packets, 2, 3), child(tcp, "HTTP").bytes());
            assertEquals(2, child(child(ip, "UDP"), "DNS").packets());
            assertEquals(1, child(ip, "ICMP").packets());
        }
    }

    @Test
    void conversationsAndEndpoints() throws Exception {
        List<byte[]> packets = capture();
        try (Packets store = TestStores.ethernet(folder, packets)) {
            List<ConversationStat> conversations = Statistics.conversations(store, DisplayFilter.ALL, 10);
            assertEquals(4, conversations.size());
            ConversationStat tcp = conversations.getFirst();
            assertEquals(HOST_A, tcp.addressA());
            assertEquals(51000, tcp.portA());
            assertEquals(HOST_B, tcp.addressB());
            assertEquals(80, tcp.portB());
            assertEquals(ProtocolKind.HTTP, tcp.protocol());
            assertEquals(3, tcp.packetsAToB());
            assertEquals(2, tcp.packetsBToA());
            assertEquals(bytes(packets, 0, 2, 4), tcp.bytesAToB());
            assertEquals(bytes(packets, 1, 3), tcp.bytesBToA());
            assertEquals(TestStores.START, tcp.firstSeenNanos());
            assertEquals(TestStores.START + 4 * TestStores.SPACING, tcp.lastSeenNanos());
            for (int i = 1; i < conversations.size(); i++) {
                assertTrue(conversations.get(i - 1).bytes() >= conversations.get(i).bytes(), "largest first");
            }
            ConversationStat arp = conversations.stream().filter(c -> c.protocol() == ProtocolKind.ARP)
                    .findFirst().orElseThrow();
            assertEquals(MAC_A, arp.addressA());
            assertEquals(BROADCAST, arp.addressB());
            assertEquals(-1, arp.portA());
            assertEquals(1, Statistics.conversations(store, DisplayFilter.ALL, 1).size());
            assertEquals(List.of(ProtocolKind.DNS), Statistics.conversations(store, DisplayFilter.compile("udp"), 10)
                    .stream().map(ConversationStat::protocol).toList());

            List<EndpointStat> endpoints = Statistics.endpoints(store, DisplayFilter.ALL, 10);
            EndpointStat a = endpoints.stream().filter(e -> e.address().equals(HOST_A)).findFirst().orElseThrow();
            assertEquals(5, a.packetsSent());
            assertEquals(3, a.packetsReceived());
            assertEquals(bytes(packets, 0, 2, 4, 5, 8), a.bytesSent());
            assertEquals(HOST_A, endpoints.getFirst().address());
            assertTrue(endpoints.stream().noneMatch(e -> e.address().equals(MAC_B)));
        }
    }

    @Test
    void ioGraphIncludesEmptyBucketsAndWidensWhenNeeded() throws Exception {
        List<byte[]> packets = new ArrayList<>(capture());
        try (Packets store = TestStores.ethernet(folder, packets)) {
            List<IoBucket> buckets = Statistics.ioGraph(store, DisplayFilter.ALL, TestStores.SPACING);
            assertEquals(9, buckets.size());
            assertEquals(TestStores.START, buckets.getFirst().startNanos());
            assertTrue(buckets.stream().allMatch(bucket -> bucket.packets() == 1));

            List<IoBucket> sparse = Statistics.ioGraph(store, DisplayFilter.compile("udp || arp"), TestStores.SPACING);
            assertEquals(3, sparse.size(), "from the first to the last selected packet");
            assertEquals(List.of(1L, 1L, 1L), sparse.stream().map(IoBucket::packets).toList());

            List<IoBucket> fine = Statistics.ioGraph(store, DisplayFilter.ALL, 1);
            assertTrue(fine.size() <= Statistics.MAX_BUCKETS);
            long width = fine.getFirst().widthNanos();
            assertEquals(0, width & (width - 1), "the width doubled from 1 ns: " + width);
            assertTrue((8 * TestStores.SPACING) / width + 1 <= Statistics.MAX_BUCKETS);
            assertTrue(8 * TestStores.SPACING / (width / 2) + 1 > Statistics.MAX_BUCKETS, "the narrowest that fits");
            assertEquals(9, fine.stream().mapToLong(IoBucket::packets).sum());
            for (int i = 1; i < fine.size(); i++) {
                assertEquals(fine.get(i - 1).startNanos() + width, fine.get(i).startNanos());
            }
            assertEquals(List.of(), Statistics.ioGraph(store, DisplayFilter.compile("quic"), 1000));
        }
    }

    @Test
    void protocolCountsForTheSummary() {
        try (Packets store = TestStores.ethernet(folder, capture())) {
            Map<ProtocolKind, long[]> counts = Statistics.byProtocol(store);
            assertEquals(3, counts.get(ProtocolKind.TCP)[0]);
            assertEquals(2, counts.get(ProtocolKind.HTTP)[0]);
            assertEquals(2, counts.get(ProtocolKind.DNS)[0]);
            assertEquals(1, counts.get(ProtocolKind.ARP)[0]);
            assertEquals(1, counts.get(ProtocolKind.ICMP)[0]);
        }
    }
}
