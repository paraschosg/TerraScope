package com.terrascope.ui.history;

import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.Talker;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.PortChange;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.ui.kit.StateMark;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HistoryLogicTest {

    private static final Instant T = Instant.parse("2026-09-30T08:00:00Z");
    private static final String S = "\u202F";

    private static Device device(long id, boolean online, boolean recent) {
        return new Device(id, "192.168.1." + id, null, null, null, null, "", null, List.of(), T, T, 1, false,
                online, recent);
    }

    private static CaptureRecord capture(long id, Map<ProtocolKind, Long> packets, String saved) {
        long total = packets.values().stream().mapToLong(Long::longValue).sum();
        return new CaptureRecord(id, new CaptureSummary("s" + id, "Wi-Fi", true, "tcp port 443", T, T.plusSeconds(60),
                T, T.plusSeconds(59), total, total * 100, 0, packets, Map.of(), List.of(new Talker("192.168.1.42", 10, 1000)),
                List.of(), saved, null));
    }

    @Test
    void deviceStatusIsShapeAndWordWithNewFirst() {
        assertEquals(NodeStatus.NEW, DeviceStatus.of(device(1, true, true)));
        assertEquals(NodeStatus.ONLINE, DeviceStatus.of(device(1, true, false)));
        assertEquals(NodeStatus.OFFLINE, DeviceStatus.of(device(1, false, false)));
        assertEquals("New", DeviceStatus.word(device(1, false, true)));
        assertEquals(StateMark.Kind.NEW, DeviceStatus.mark(device(1, true, true)));
        assertEquals(StateMark.Kind.OFF, DeviceStatus.mark(NodeStatus.UNKNOWN));
    }

    @Test
    void summaryLineCountsNewAndOffline() {
        assertEquals("3 devices, 1 new, 1 offline",
                DeviceStatus.summary(List.of(device(1, true, true), device(2, true, false), device(3, false, false))));
        assertEquals("1 device", DeviceStatus.summary(List.of(device(1, true, false))));
        assertEquals("0 devices", DeviceStatus.summary(List.of()));
    }

    @Test
    void searchMatchesAreSplitOutIgnoringCase() {
        assertEquals(List.of(new Highlight.Segment("Brother ", false), new Highlight.Segment("HL", true),
                        new Highlight.Segment("-L2350DW ", false), new Highlight.Segment("hl", true)),
                Highlight.segments("Brother HL-L2350DW hl", "hl"));
        assertEquals(List.of(new Highlight.Segment("nas", false)), Highlight.segments("nas", " "));
        assertEquals(List.of(new Highlight.Segment("NAS", true)), Highlight.segments("NAS", "nas"));
        assertTrue(Highlight.matches("192.168.1.10", "1.10"));
        assertFalse(Highlight.matches("192.168.1.10", "1.11"));
        assertTrue(Highlight.segments(null, "x").isEmpty());
    }

    @Test
    void csvQuotesWhatNeedsQuotingAndEndsLinesWithCrLf() {
        assertEquals("plain", Csv.field("plain"));
        assertEquals("\"a,b\"", Csv.field("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", Csv.field("say \"hi\""));
        assertEquals("\"two\nlines\"", Csv.field("two\nlines"));
        Device nas = new Device(10, "192.168.1.10", "00:11:32:C4:8A:2F", "Synology, Inc.", "diskstation.lan", "NAS",
                "Backups, nightly", "Linux", List.of(22, 443), T, T, 13, false, true, false);
        String csv = Csv.devices(List.of(nas));
        String[] lines = csv.split("\r\n");
        assertEquals(2, lines.length);
        assertTrue(lines[0].startsWith("name,type,address,mac"));
        assertEquals("NAS,Network storage,192.168.1.10,00:11:32:C4:8A:2F,\"Synology, Inc.\",diskstation.lan,NAS,"
                + "Online,22 443,2026-09-30T08:00:00Z,2026-09-30T08:00:00Z,13,false,\"Backups, nightly\"", lines[1]);
        ScanRecord scan = new ScanRecord(4, "job", T, Duration.ofSeconds(176), "192.168.1.0/24, 10.0.0.1", "Standard",
                ScanEngineKind.BUILT_IN, ScanState.COMPLETED, 26, 66, 20);
        assertTrue(Csv.scans(List.of(scan)).contains("4,2026-09-30T08:00:00Z,176,\"192.168.1.0/24, 10.0.0.1\",Standard,Built-in,completed,26,66,20"));
        assertTrue(Csv.captures(List.of(capture(7, Map.of(ProtocolKind.TLS, 5L), null)))
                .contains("7,2026-09-30T08:00:00Z,2026-09-30T08:01:00Z,Wi-Fi,true,tcp port 443,5,500,0,59,"));
    }

    @Test
    void protocolMixFoldsTheSmallFamiliesIntoOther() {
        CaptureRecord record = capture(1, Map.of(
                ProtocolKind.TLS, 50L, ProtocolKind.TCP, 20L, ProtocolKind.DNS, 10L, ProtocolKind.ICMP, 6L,
                ProtocolKind.HTTP, 5L, ProtocolKind.ARP, 4L, ProtocolKind.UDP, 3L, ProtocolKind.IPV4, 2L), null);
        List<HistoryText.FamilyShare> mix = HistoryText.mix(record.summary());
        assertEquals(7, mix.size(), "six families and Other");
        assertEquals(ProtocolFamily.SECURE, mix.getFirst().family());
        assertEquals(0.5, mix.getFirst().fraction(), 1e-9);
        assertEquals(ProtocolFamily.OTHER, mix.getLast().family());
        assertEquals(5, mix.getLast().packets(), "UDP (the seventh) plus IPv4");
        assertTrue(HistoryText.mix(capture(2, Map.of(), null).summary()).isEmpty());
    }

    @Test
    void summariesAndWords() {
        ScanRecord done = new ScanRecord(1, "a", T, Duration.ZERO, "x", "Quick", ScanEngineKind.NMAP,
                ScanState.COMPLETED, 1, 2, 3);
        ScanRecord failed = new ScanRecord(2, "b", T, Duration.ZERO, "y", "Quick", ScanEngineKind.NMAP,
                ScanState.FAILED, 0, 0, 0);
        assertEquals("2 scans, 3 findings", HistoryText.scanSummary(List.of(done, failed)));
        assertEquals("1 scan", HistoryText.scanSummary(List.of(failed)));
        assertEquals("2 captures, 1 saved as a file", HistoryText.captureSummary(List.of(
                capture(1, Map.of(), "C:\\c\\home.pcapng"), capture(2, Map.of(), null))));
        assertEquals("Failed", HistoryText.scanWord(ScanState.FAILED));
        assertEquals(StateMark.Kind.PROBLEM, HistoryText.scanMark(ScanState.FAILED));
        assertEquals("home.pcapng", HistoryText.fileName("C:\\c\\home.pcapng"));
        assertEquals("443/tcp open \u2192 filtered", HistoryText.portChange(new PortChange("h", 443, TransportProtocol.TCP,
                PortState.OPEN, PortState.FILTERED, null, null)));
        assertEquals("22/tcp not listed \u2192 open", HistoryText.portChange(new PortChange("h", 22, TransportProtocol.TCP,
                null, PortState.OPEN, null, "ssh")));
        assertTrue(HistoryText.matches(capture(1, Map.of(), null), "443"));
        assertTrue(HistoryText.matches(capture(1, Map.of(), null), "1.42"));
        assertFalse(HistoryText.matches(capture(1, Map.of(), null), "ethernet"));
        assertTrue(S.length() == 1);
    }
}
