package com.terrascope.capture.store;

import com.terrascope.capture.TestStores;
import com.terrascope.capture.dissect.Dissector;
import com.terrascope.capture.filter.DisplayFilter;
import com.terrascope.model.capture.PacketDetail;
import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.service.CaptureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.terrascope.capture.TestPackets.ACK;
import static com.terrascope.capture.TestPackets.FIN;
import static com.terrascope.capture.TestPackets.HOST_A;
import static com.terrascope.capture.TestPackets.HOST_B;
import static com.terrascope.capture.TestPackets.PSH;
import static com.terrascope.capture.TestPackets.SYN;
import static com.terrascope.capture.TestPackets.ascii;
import static com.terrascope.capture.TestPackets.concat;
import static com.terrascope.capture.TestPackets.dnsHeader;
import static com.terrascope.capture.TestPackets.dnsQuestion;
import static com.terrascope.capture.TestPackets.ethernet4;
import static com.terrascope.capture.TestPackets.ipv4;
import static com.terrascope.capture.TestPackets.tcp;
import static com.terrascope.capture.TestPackets.hex;
import static com.terrascope.capture.TestPackets.tcpFromA;
import static com.terrascope.capture.TestPackets.tcpFromB;
import static com.terrascope.capture.TestPackets.u32;
import static com.terrascope.capture.TestPackets.u8;
import static com.terrascope.capture.TestPackets.udpFromA;
import static com.terrascope.capture.TestPackets.udpFromB;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PacketsTest {

    @TempDir
    Path folder;

    /** A short HTTP exchange: handshake, request, response, a retransmitted response, close. */
    static List<byte[]> httpExchange() {
        byte[] request = ascii("GET / HTTP/1.1\r\nHost: example.com\r\n\r\n");
        byte[] response = ascii("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nhi");
        return List.of(
                tcpFromA(80, 1000, 0, SYN, new byte[0]),
                tcpFromB(80, 5000, 1001, SYN | ACK, new byte[0]),
                tcpFromA(80, 1001, 5001, ACK, new byte[0]),
                tcpFromA(80, 1001, 5001, PSH | ACK, request),
                tcpFromB(80, 5001, 1001 + request.length, PSH | ACK, response),
                tcpFromB(80, 5001, 1001 + request.length, PSH | ACK, response),
                tcpFromA(80, 1001 + request.length, 5001 + response.length, FIN | ACK, new byte[0]));
    }

    @Test
    void summariesComeFromTheColumnsAndOneDecode() {
        try (Packets packets = TestStores.ethernet(folder, httpExchange())) {
            assertEquals(7, packets.size());
            PacketSummary syn = packets.summary(0);
            assertEquals(1, syn.number());
            assertEquals(TestStores.START, syn.timestampNanos());
            assertEquals(HOST_A, syn.source());
            assertEquals(HOST_B, syn.destination());
            assertEquals(51000, syn.sourcePort());
            assertEquals(80, syn.destinationPort());
            assertEquals(ProtocolKind.TCP, syn.protocol());
            assertEquals("51000 → 80 [SYN] Seq=0 Win=64240 Len=0", syn.info());
            assertEquals(Set.of(PacketNote.TCP_SYN), syn.notes());

            PacketSummary request = packets.summary(3);
            assertEquals(ProtocolKind.HTTP, request.protocol());
            assertEquals("GET / HTTP/1.1", request.info());
            assertTrue(packets.summary(4).notes().isEmpty());
            assertTrue(packets.summary(5).notes().contains(PacketNote.TCP_RETRANSMISSION));
            assertTrue(packets.summary(5).problem());
            assertEquals(packets.summary(2), packets.summary(2), "a summary is the same each time");
            assertEquals(packets.wireBytes(), httpExchange().stream().mapToLong(bytes -> bytes.length).sum());
        }
    }

    @Test
    void relativeSequenceNumbersInTheMiddleOfTheStream() {
        try (Packets packets = TestStores.ethernet(folder, httpExchange())) {
            assertEquals("80 → 51000 [SYN, ACK] Seq=0 Ack=1 Win=65535 Len=0", packets.summary(1).info());
            assertTrue(packets.summary(2).info().startsWith("51000 → 80 [ACK] Seq=1 Ack=1"), packets.summary(2).info());
        }
    }

    @Test
    void bytesAreACopyAndDetailDecodesOnDemand() {
        List<byte[]> exchange = httpExchange();
        try (Packets packets = TestStores.ethernet(folder, exchange)) {
            byte[] first = packets.bytes(3);
            assertArrayEquals(exchange.get(3), first);
            first[0] = 42;
            assertArrayEquals(exchange.get(3), packets.bytes(3));
            assertNotSame(packets.bytes(3), packets.bytes(3));
            PacketDetail detail = packets.detail(3);
            assertEquals(packets.summary(3), detail.summary());
            assertEquals(List.of("Ethernet II", "Internet Protocol Version 4", "Transmission Control Protocol",
                    "Hypertext Transfer Protocol"), detail.layers().stream().map(PacketLayer::name).toList());
            PacketField stream = detail.layers().get(2).fields().stream()
                    .filter(field -> field.name().equals("[Stream index]")).findFirst().orElseThrow();
            assertEquals("tcp.stream == 0", stream.filterExpression());
        }
    }

    @Test
    void conversationsAreNumberedPerTransportAndANewSynRestartsTheStream() throws Exception {
        List<byte[]> list = new ArrayList<>(httpExchange());
        list.add(udpFromA(50000, 53, concat(dnsHeader(1, 0x0100, 1, 0, 0, 0), dnsQuestion("example.com", 1))));
        list.add(udpFromB(53, 50000, concat(dnsHeader(1, 0x8180, 1, 0, 0, 0), dnsQuestion("example.com", 1))));
        list.add(tcpFromA(80, 777_000, 0, SYN, new byte[0]));
        try (Packets packets = TestStores.ethernet(folder, list)) {
            assertEquals(0, packets.conversation(packets.conversationId(0)).stream());
            assertEquals(packets.conversationId(0), packets.conversationId(6));
            assertTrue(packets.sentByA(0));
            assertFalse(packets.sentByA(1));
            assertEquals(0, packets.conversation(packets.conversationId(7)).stream(), "first UDP stream");
            assertEquals(packets.conversationId(7), packets.conversationId(8));
            assertFalse(packets.sentByA(8));
            assertEquals(1, packets.conversation(packets.conversationId(9)).stream(), "a new SYN opens stream 1");
            assertEquals(7, count(packets, "tcp.stream == 0"));
            assertEquals(1, count(packets, "tcp.stream == 1"));
            assertEquals(2, count(packets, "udp.stream == 0"));
        }
    }

    @Test
    void duplicateAcknowledgementsAndZeroWindowsAreNoted() {
        byte[] data = ascii("payload");
        try (Packets packets = TestStores.ethernet(folder, List.of(
                tcpFromA(80, 1000, 0, SYN, new byte[0]),
                tcpFromB(80, 5000, 1001, SYN | ACK, new byte[0]),
                tcpFromB(80, 5001, 1001, PSH | ACK, data),
                tcpFromA(80, 1001, 5001, ACK, new byte[0]),
                tcpFromA(80, 1001, 5001, ACK, new byte[0]),
                ethernet4(ipv4(HOST_A, HOST_B, 6, tcp(51000, 80, 1001, 5001 + data.length, ACK, 0, new byte[0])))))) {
            assertFalse(packets.summary(3).notes().contains(PacketNote.TCP_DUPLICATE_ACK));
            assertTrue(packets.summary(4).notes().contains(PacketNote.TCP_DUPLICATE_ACK));
            assertTrue(packets.summary(5).notes().contains(PacketNote.TCP_ZERO_WINDOW));
            assertEquals(1, count(packets, "problem && tcp.flags.ack == 1 && tcp.len == 0 && frame.number == 6"));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void quicShortHeadersCountOnceTheConversationOpenedWithALongHeader() {
        byte[] initial = concat(u8(0xc3), u32(1), u8(8), hex("0102030405060708"), u8(0), u8(0), hex("4050"),
                new byte[80]);
        byte[] shortHeader = concat(u8(0x43), new byte[40]);
        try (Packets packets = TestStores.ethernet(folder, List.of(udpFromA(50000, 443, shortHeader),
                udpFromA(50000, 443, initial), udpFromB(443, 50000, shortHeader)))) {
            assertEquals(ProtocolKind.UDP, packets.kind(0));
            assertEquals(ProtocolKind.QUIC, packets.kind(1));
            assertEquals(ProtocolKind.QUIC, packets.kind(2));
            assertEquals(ProtocolKind.QUIC, packets.summary(2).protocol());
            assertEquals("QUIC", packets.detail(2).layers().getLast().name());
        }
    }

    @Test
    void everyFieldFilterExpressionSelectsItsOwnPacket() throws Exception {
        List<byte[]> list = new ArrayList<>(httpExchange());
        list.addAll(FilterEquivalenceTest.samples());
        try (Packets packets = TestStores.ethernet(folder, list)) {
            PacketFields fields = packets.fields();
            for (int index = 0; index < packets.size(); index++) {
                for (PacketLayer layer : packets.detail(index).layers()) {
                    for (PacketField field : flatten(layer.fields())) {
                        if (field.filterExpression() == null) {
                            continue;
                        }
                        DisplayFilter filter = DisplayFilter.compile(field.filterExpression());
                        assertTrue(filter.matches(fields.at(index)),
                                "packet " + (index + 1) + " must match its own " + field.filterExpression());
                    }
                }
            }
        }
    }

    private static List<PacketField> flatten(List<PacketField> fields) {
        List<PacketField> all = new ArrayList<>();
        for (PacketField field : fields) {
            all.add(field);
            all.addAll(flatten(field.children()));
        }
        return all;
    }

    static int count(Packets packets, String filter) throws Exception {
        DisplayFilter compiled = DisplayFilter.compile(filter);
        PacketFields fields = packets.fields();
        int count = 0;
        for (int index = 0; index < packets.size(); index++) {
            if (compiled.matches(fields.at(index))) {
                count++;
            }
        }
        return count;
    }

    @Test
    void filterEvaluationTable() throws Exception {
        List<byte[]> list = new ArrayList<>(httpExchange());
        list.addAll(FilterEquivalenceTest.samples());
        try (Packets packets = TestStores.ethernet(folder, list)) {
            assertEquals(9, count(packets, "tcp.port == 80"));
            assertEquals(11, count(packets, "ip.addr == " + HOST_B + " && tcp"));
            assertEquals(9, count(packets, "tcp.port == 80 && ip.addr == 192.168.1.0/24"));
            assertEquals(0, count(packets, "tcp.port == 80 && ip.addr != " + HOST_A));
            assertEquals(2, count(packets, "tcp.flags.syn == 1"));
            assertEquals(1, count(packets, "tcp.flags.syn == 1 && tcp.flags.ack == 0 && tcp.port == 80"));
            assertEquals(5, count(packets, "tcp.port == 80 && tcp.len > 0"));
            assertEquals(2, count(packets, "http.host == \"EXAMPLE.com\""));
            assertEquals(2, count(packets, "http.request.method == get"));
            assertEquals(2, count(packets, "http.response.code == 200"));
            assertEquals(1, count(packets, "http.response.code >= 400"));
            assertEquals(1, count(packets, "problem && frame.number <= 7"));
            assertEquals(count(packets, "frame.number <= 7"), 7);
            assertEquals(1, count(packets, "frame.number == 4"));
            assertEquals(count(packets, "dns.qry.name contains \"example\""), count(packets, "dns.qry.name == www.example.com"));
            assertEquals(count(packets, "!tcp"), packets.size() - count(packets, "tcp"));
            assertEquals(count(packets, "dns || !dns"), packets.size());
        }
    }

    @Test
    void invalidFilterOnAViewIsACaptureException() {
        try (Packets packets = TestStores.ethernet(folder, httpExchange())) {
            CaptureException e = assertThrows(CaptureException.class, () -> packets.view("tcp.port = 1", null));
            assertEquals(CaptureException.Kind.INVALID_DISPLAY_FILTER, e.kind());
        }
    }

    @Test
    void capacityIsRespected() throws Exception {
        try (Packets packets = Packets.create(folder.resolve("small.packets"), Dissector.LINK_ETHERNET, 3)) {
            List<RawPacket> batch = new ArrayList<>();
            for (byte[] bytes : httpExchange()) {
                batch.add(new RawPacket(0, bytes.length, bytes));
            }
            assertEquals(3, packets.append(batch));
            assertEquals(0, packets.append(batch));
            assertTrue(packets.full());
            assertEquals(3, packets.size());
        }
    }

    @Test
    void closingDeletesTheWorkingFileAndReadsFailPlainly() {
        Packets packets = TestStores.ethernet(folder, httpExchange());
        Path file = packets.workingFile();
        assertTrue(Files.exists(file));
        packets.close();
        packets.close();
        assertFalse(Files.exists(file), "the working file is gone after close");
        assertThrows(IllegalStateException.class, () -> packets.bytes(0));
        assertThrows(IllegalStateException.class, () -> packets.summary(0));
        assertThrows(IllegalStateException.class, () -> packets.detail(0));
        assertThrows(IllegalStateException.class, () -> packets.view("", null));
        assertThrows(IndexOutOfBoundsException.class, () -> TestStores.ethernet(folder, httpExchange()).summary(7));
    }

    @Test
    void workingFolderWithSpacesAndNonAsciiCharacters() throws Exception {
        Path odd = Files.createDirectories(folder.resolve("Captures von Jürgen – 捕获"));
        try (Packets packets = TestStores.ethernet(odd, httpExchange())) {
            assertEquals("GET / HTTP/1.1", packets.summary(3).info());
            assertTrue(packets.workingFile().startsWith(odd));
        }
        try (var leftovers = Files.list(odd)) {
            assertEquals(0, leftovers.count());
        }
    }
}
