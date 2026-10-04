package com.terrascope.ui.capture;

import com.terrascope.model.capture.CaptureStats;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.FilterField;
import com.terrascope.model.capture.PacketDetail;
import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.ui.kit.Formats;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaptureTextTest {

    private static final String T = Formats.THIN;

    private static PacketSummary packet(Set<PacketNote> notes, int srcPort, int dstPort) {
        return new PacketSummary(1204, 1_000_000_000L, 66, 66, "192.168.1.42", "142.250.7.3", srcPort, dstPort,
                ProtocolKind.TCP, "443 → 51544 [ACK]", notes);
    }

    @Test
    void relativeTimeCountsFromTheFirstPacket() {
        assertEquals("1.204118", CaptureText.relativeTime(5_204_118_000L, 4_000_000_000L));
        assertEquals("0.000000", CaptureText.relativeTime(7, 7));
    }

    @Test
    void onlyProblemNotesAreBracketedReasons() {
        Set<PacketNote> notes = Set.of(PacketNote.TCP_SYN, PacketNote.TCP_RETRANSMISSION, PacketNote.TCP_RESET);
        assertEquals("[Connection reset] [Retransmission]", CaptureText.problemLabels(notes));
        assertEquals("", CaptureText.problemLabels(Set.of(PacketNote.TCP_FIN)));
        assertEquals("", CaptureText.problemLabels(Set.of(PacketNote.TCP_SYN, PacketNote.TRUNCATED)));
        for (PacketNote note : PacketNote.values()) {
            assertEquals(note.problem(), !CaptureText.problemLabels(Set.of(note)).isEmpty(), note.name());
        }
    }

    @Test
    void plainNotesAreNeverAPrefix() {
        PacketSummary opening = packet(Set.of(PacketNote.TCP_SYN), 1, 2);
        String row = CaptureText.rowText(opening, opening.timestampNanos());
        assertFalse(row.contains("[Connection opening]"), row);
        assertTrue(row.endsWith(", " + opening.info()), row);
        PacketSummary retransmitted = packet(Set.of(PacketNote.TCP_SYN, PacketNote.TCP_RETRANSMISSION), 1, 2);
        String problem = CaptureText.rowText(retransmitted, retransmitted.timestampNanos());
        assertTrue(problem.contains("[Retransmission], " + retransmitted.info()), problem);
        assertFalse(problem.contains("Connection opening"), problem);
    }

    @Test
    void onlyPacketsWithPortsCanBeFollowed() {
        assertTrue(CaptureText.followable(packet(Set.of(), 443, 51544)));
        assertFalse(CaptureText.followable(packet(Set.of(), -1, -1)));
    }

    @Test
    void statusLineReadsAsInTheWireframe() {
        assertEquals("Capturing on Wi-Fi  12" + T + "482 packets",
                CaptureText.status("Wi-Fi", true, true, null, 12_482));
        assertEquals("Stopped · Wi-Fi  1 packet", CaptureText.status("Wi-Fi", true, false,
                CaptureStopReason.STOPPED_BY_USER, 1));
        assertEquals("Stopped at the packet or time limit · Wi-Fi  0 packets",
                CaptureText.status("Wi-Fi", true, false, CaptureStopReason.LIMIT_REACHED, 0));
        assertEquals("Reading office.pcap  10 packets", CaptureText.status("office.pcap", false, true, null, 10));
        assertEquals("office.pcap  10 packets", CaptureText.status("office.pcap", false, false,
                CaptureStopReason.END_OF_FILE, 10));
    }

    @Test
    void droppedPacketsAreNamed() {
        assertEquals("", CaptureText.dropped(null));
        assertEquals("", CaptureText.dropped(CaptureStats.none()));
        assertEquals("12 dropped", CaptureText.dropped(new CaptureStats(100, 1000, 10, 2, Duration.ZERO, 0, 0)));
    }

    @Test
    void shownCountSaysWhenTheFilterIsStillWorking() {
        assertEquals("312 shown", CaptureText.shown(312, true));
        assertEquals("1" + T + "200 shown so far", CaptureText.shown(1200, false));
    }

    @Test
    void titlesOfTheTree() {
        PacketSummary full = packet(Set.of(), 1, 2);
        assertEquals("Frame 1204: 66 bytes on wire", CaptureText.frameTitle(full));
        PacketSummary cut = new PacketSummary(3, 0, 64, 1500, "a", "b", -1, -1, ProtocolKind.OTHER, "", Set.of());
        assertEquals("Frame 3: 1" + T + "500 bytes on wire, 64 captured", CaptureText.frameTitle(cut));
        PacketLayer layer = new PacketLayer("Ethernet II", "", 0, 14, ProtocolFamily.LINK, false, List.of());
        assertEquals("Ethernet II", CaptureText.layerTitle(layer));
        assertEquals("Source port: 443", CaptureText.fieldText(PacketField.of("Source port", "443", 34, 2)));
    }

    @Test
    void aByteSelectsTheNarrowestFieldAroundIt() {
        PacketField port = PacketField.of("Source port", "443", 34, 2, "tcp.srcport", "tcp.srcport == 443");
        PacketField flagBit = PacketField.of("SYN", "Set", 47, 1);
        PacketField flags = new PacketField("Flags", "0x002", 46, 2, null, null, List.of(flagBit));
        PacketLayer tcp = new PacketLayer("TCP", "", 34, 20, ProtocolFamily.TCP, false, List.of(port, flags));
        PacketLayer eth = new PacketLayer("Ethernet II", "", 0, 14, ProtocolFamily.LINK, false, List.of());
        PacketDetail detail = new PacketDetail(packet(Set.of(), 1, 2), List.of(eth, tcp));
        assertSame(port, CaptureText.narrowestAt(detail, 35));
        assertSame(flagBit, CaptureText.narrowestAt(detail, 47));
        assertSame(flags, CaptureText.narrowestAt(detail, 46));
        assertSame(tcp, CaptureText.narrowestAt(detail, 40));
        assertSame(eth, CaptureText.narrowestAt(detail, 3));
        assertNull(CaptureText.narrowestAt(detail, 99));
    }

    @Test
    void hexPieces() {
        assertEquals("0010", CaptureText.hexOffset(16));
        assertEquals("1a2b0", CaptureText.hexOffset(0x1a2b0));
        assertEquals("0e", CaptureText.hexByte((byte) 0x0e));
        assertEquals("ff", CaptureText.hexByte((byte) 0xff));
        assertEquals('A', CaptureText.printable((byte) 'A'));
        assertEquals('.', CaptureText.printable((byte) 0x0a));
        assertEquals('.', CaptureText.printable((byte) 0xc3));
        assertEquals(0, CaptureText.hexLines(0, 16));
        assertEquals(2, CaptureText.hexLines(17, 16));
        assertEquals(3, CaptureText.hexLines(17, 8));
    }

    @Test
    void conversationsNameBothEnds() {
        ConversationStat c = new ConversationStat("192.168.1.42", 51544, "142.250.7.3", 443, ProtocolKind.TLS,
                12, 11, 1_000, 17_400, 0, 1);
        assertEquals("192.168.1.42:51544 ⇄ 142.250.7.3:443", CaptureText.conversation(c));
        assertEquals("TLS · 23 packets (12 from A, 11 from B) · 18.4" + T + "kB", CaptureText.conversationDetail(c));
        ConversationStat icmp = new ConversationStat("fe80::1", -1, "fe80::2", -1, ProtocolKind.ICMPV6, 1, 1, 1, 1, 0, 0);
        assertEquals("fe80::1 ⇄ fe80::2", CaptureText.conversation(icmp));
    }

    @Test
    void completionFindsTheFieldBeingTyped() {
        assertEquals("tcp.po", CaptureText.completionToken("ip.addr == 1.2.3.4 && tcp.po", 28));
        assertEquals("", CaptureText.completionToken("tcp.port == 44", 14));
        assertEquals("ip", CaptureText.completionToken("!ip", 3));
        assertEquals("", CaptureText.completionToken("", 0));
        List<FilterField> fields = List.of(
                new FilterField("tcp.port", "TCP port", "tcp.port == 443"),
                new FilterField("tcp.srcport", "TCP source port", "tcp.srcport == 443"),
                new FilterField("udp.port", "UDP port", "udp.port == 53"),
                new FilterField("tcp", "TCP", "tcp"));
        assertEquals(List.of("tcp", "tcp.port", "tcp.srcport"),
                CaptureText.complete(fields, "tcp").stream().map(FilterField::name).toList());
        assertEquals(List.of("tcp.port", "tcp.srcport", "udp.port"),
                CaptureText.complete(fields, "port").stream().map(FilterField::name).toList());
        assertEquals(List.of("tcp.port"), CaptureText.complete(fields, "tcp.po").stream().map(FilterField::name).toList());
        assertTrue(CaptureText.complete(fields, "udp.port").isEmpty(), "an exact single match offers nothing");
        assertTrue(CaptureText.complete(fields, " ").isEmpty());
        assertEquals("ip.addr == 1 && tcp.port", CaptureText.insertCompletion("ip.addr == 1 && tcp.po", 22, "tcp.port"));
        assertEquals("tcp.port == 1", CaptureText.insertCompletion("tc == 1", 2, "tcp.port"));
    }
}
