package com.terrascope.demo;

import com.terrascope.core.Events.CaptureSaved;
import com.terrascope.core.Events.CaptureStarted;
import com.terrascope.core.Events.CaptureStopped;
import com.terrascope.core.Events.TrafficTick;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureStats;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.IoBucket;
import com.terrascope.model.capture.PacketNote;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.ProtocolNode;
import com.terrascope.model.capture.StreamTranscript;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureSession;
import com.terrascope.service.PacketView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaptureTest {

    private final SampleFixture fixture = new SampleFixture(true);

    @AfterEach
    void close() {
        fixture.close();
    }

    private static final class Calls implements CaptureListener {
        final List<String> order = Collections.synchronizedList(new ArrayList<>());
        final List<CaptureStopReason> stopped = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void onPackets(int packetCount) {
            order.add("packets");
        }

        @Override
        public void onStats(CaptureStats stats) {
            order.add("stats");
        }

        @Override
        public void onStopped(CaptureStopReason reason, CaptureException error) {
            order.add("stopped");
            stopped.add(reason);
        }
    }

    private CaptureSession wifi(CaptureOptions options, CaptureListener listener) throws CaptureException {
        return fixture.services.captures().start(options, listener);
    }

    private static CaptureOptions wifiOptions(long maxPackets) {
        return CaptureOptions.defaults(SampleNetwork.WIFI_ID, maxPackets);
    }

    @Test
    void aLiveCaptureStreamsAboutOneHundredFiftyPacketsPerSecond() throws Exception {
        Calls calls = new Calls();
        CaptureSession session = wifi(wifiOptions(1_000_000), calls);
        assertTrue(calls.order.isEmpty(), "no listener call before start returns");
        assertEquals(1, fixture.events(CaptureStarted.class).size());
        fixture.run(Duration.ofSeconds(1));
        int afterOne = session.packets().size();
        fixture.run(Duration.ofSeconds(19));
        int afterTwenty = session.packets().size();
        assertTrue(afterOne > 0 && afterTwenty > afterOne, "grows: " + afterOne + " then " + afterTwenty);
        double rate = afterTwenty / 20.0;
        assertTrue(rate > 90 && rate < 260, "packets per second: " + rate);
        long onPackets = calls.order.stream().filter("packets"::equals).count();
        assertTrue(onPackets <= 20 * 20 + 1, "at most 20 per second: " + onPackets);
        long ticks = fixture.events(TrafficTick.class).size();
        assertTrue(ticks > 0 && ticks <= 20 * 10, "traffic ticks: " + ticks);
        assertTrue(session.stats().packetsPerSecond() >= 0);
        assertEquals(afterTwenty, session.stats().packets());

        session.stop();
        assertFalse(session.running());
        assertEquals(List.of(CaptureStopReason.STOPPED_BY_USER), calls.stopped);
        assertEquals("stopped", calls.order.getLast());
        int frozen = session.packets().size();
        fixture.run(Duration.ofSeconds(1));
        assertEquals(frozen, session.packets().size());
        CaptureStopped event = fixture.events(CaptureStopped.class).getFirst();
        assertEquals(frozen, event.summary().packets());
        CaptureRecord recorded = fixture.services.history().captures(1, 0).getFirst();
        assertEquals(session.id(), recorded.summary().sessionId());
        session.close();
    }

    @Test
    void theStreamContainsRealConversations() throws Exception {
        CaptureSession session = wifi(wifiOptions(1_000_000), null);
        fixture.run(Duration.ofSeconds(30));
        session.stop();
        Set<ProtocolKind> kinds = EnumSet.noneOf(ProtocolKind.class);
        Set<PacketNote> notes = EnumSet.noneOf(PacketNote.class);
        for (int i = 0; i < session.packets().size(); i++) {
            PacketSummary summary = session.packets().summary(i);
            kinds.add(summary.protocol());
            notes.addAll(summary.notes());
            assertEquals(i + 1, summary.number());
            assertFalse(summary.info().isBlank(), "info of packet " + (i + 1));
        }
        assertTrue(kinds.containsAll(EnumSet.of(ProtocolKind.ARP, ProtocolKind.TCP, ProtocolKind.DNS, ProtocolKind.TLS,
                ProtocolKind.QUIC, ProtocolKind.HTTP, ProtocolKind.MDNS, ProtocolKind.SSDP, ProtocolKind.ICMP)), kinds.toString());
        assertTrue(notes.containsAll(EnumSet.of(PacketNote.TCP_SYN, PacketNote.TCP_FIN, PacketNote.TCP_RESET,
                PacketNote.TCP_RETRANSMISSION, PacketNote.DNS_ERROR, PacketNote.HTTP_ERROR)), notes.toString());
        session.close();
    }

    @Test
    void aFilteredViewFollowsTheStore() throws Exception {
        CaptureSession session = wifi(wifiOptions(1_000_000), null);
        AtomicInteger notified = new AtomicInteger();
        PacketView view = session.packets().view("dns", (rows, complete) -> notified.set(rows));
        fixture.run(Duration.ofSeconds(5));
        int first = view.size();
        fixture.run(Duration.ofSeconds(10));
        int later = view.size();
        assertTrue(first > 0 && later > first, first + " then " + later);
        assertEquals(later, notified.get());
        assertTrue(view.complete());
        for (int row = 0; row < view.size(); row++) {
            int index = view.packetIndex(row);
            assertEquals(row, view.rowOf(index));
            assertTrue(view.summary(row).protocol() == ProtocolKind.DNS || view.summary(row).protocol() == ProtocolKind.MDNS
                    || view.summary(row).protocol() == ProtocolKind.LLMNR);
        }
        int missing = 0;
        while (missing < session.packets().size() && view.rowOf(missing) >= 0) {
            missing++;
        }
        assertEquals(-1, view.rowOf(missing));
        view.close();
        assertThrows(CaptureException.class, () -> session.packets().view("dns ==", null));
        session.close();
    }

    @Test
    void limitsStopTheCapture() throws Exception {
        Calls byCount = new Calls();
        CaptureSession counted = wifi(wifiOptions(1_000), byCount);
        fixture.run(Duration.ofSeconds(20));
        assertFalse(counted.running());
        assertEquals(1_000, counted.packets().size());
        assertEquals(List.of(CaptureStopReason.LIMIT_REACHED), byCount.stopped);

        Calls byTime = new Calls();
        CaptureOptions timed = new CaptureOptions(SampleNetwork.WIFI_ID, "", true, 262_144, 1_000_000,
                Duration.ofSeconds(3));
        CaptureSession limited = wifi(timed, byTime);
        fixture.run(Duration.ofSeconds(5));
        assertEquals(List.of(CaptureStopReason.LIMIT_REACHED), byTime.stopped);
        long last = limited.packets().summary(limited.packets().size() - 1).timestampNanos();
        long first = limited.packets().summary(0).timestampNanos();
        assertTrue(last - first <= Duration.ofSeconds(3).toNanos());
    }

    @Test
    void aCaptureFilterKeepsOnlyMatchingPackets() throws Exception {
        CaptureSession session = wifi(wifiOptions(1_000_000).withCaptureFilter("udp port 53"), null);
        fixture.run(Duration.ofSeconds(10));
        assertTrue(session.packets().size() > 0);
        for (int i = 0; i < session.packets().size(); i++) {
            PacketSummary summary = session.packets().summary(i);
            assertTrue(summary.sourcePort() == 53 || summary.destinationPort() == 53);
        }
        CaptureException invalid = assertThrows(CaptureException.class,
                () -> wifi(wifiOptions(10).withCaptureFilter("port eighty"), null));
        assertEquals(CaptureException.Kind.INVALID_CAPTURE_FILTER, invalid.kind());
        assertEquals(CaptureException.Kind.INTERFACE_NOT_FOUND, assertThrows(CaptureException.class,
                () -> wifi(CaptureOptions.defaults("\\Device\\NPF_{gone}", 10), null)).kind());
    }

    @Test
    void capturingNeedsTheAcknowledgement() throws Exception {
        fixture.services.accounts().register("sam", "Sam", "Correct-Horse-7".toCharArray());
        fixture.services.accounts().signIn("sam", "Correct-Horse-7".toCharArray());
        assertEquals(CaptureException.Kind.NOT_ACKNOWLEDGED, assertThrows(CaptureException.class,
                () -> wifi(wifiOptions(10), null)).kind());
    }

    @Test
    void openingAnyPathServesTheSampleFile(@TempDir Path folder) throws Exception {
        Calls calls = new Calls();
        CaptureSession session = fixture.services.captures().open(folder.resolve("does-not-exist.pcapng"), calls);
        assertFalse(session.live());
        assertTrue(calls.order.isEmpty());
        fixture.run(Duration.ofMillis(100));
        assertEquals(SampleCaptures.FILE_PACKETS, session.packets().size());
        assertFalse(session.running());
        assertEquals(List.of(CaptureStopReason.END_OF_FILE), calls.stopped);
        assertTrue(fixture.events(CaptureStarted.class).getFirst().options() == null);
        session.close();
    }

    @Test
    void saveAsWritesAClassicPcapThatOpensAgain(@TempDir Path folder) throws Exception {
        CaptureSession session = fixture.services.captures().open(folder.resolve("sample.pcap"), null);
        fixture.run(Duration.ofMillis(100));
        Path all = folder.resolve("all.pcap");
        assertEquals(SampleCaptures.FILE_PACKETS, session.saveAs(all, ""));
        byte[] header = Files.readAllBytes(all);
        ByteBuffer buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(PcapFiles.MAGIC_NANOS, buffer.getInt(0));
        assertEquals(2, buffer.getShort(4));
        assertEquals(4, buffer.getShort(6));
        assertEquals(PcapFiles.SNAP_LENGTH, buffer.getInt(16));
        assertEquals(1, buffer.getInt(20));
        assertEquals(all, session.file().orElseThrow());
        assertEquals(1, fixture.events(CaptureSaved.class).size());

        Path dns = folder.resolve("dns.pcap");
        int written = session.saveAs(dns, "dns");
        assertTrue(written > 0 && written < SampleCaptures.FILE_PACKETS);
        CaptureSession reopened = fixture.services.captures().open(dns, null);
        fixture.run(Duration.ofMillis(100));
        assertEquals(written, reopened.packets().size());
        assertTrue(java.util.Arrays.equals(session.packets().bytes(session.packets().view("dns", null).packetIndex(0)),
                reopened.packets().bytes(0)));
        assertEquals(CaptureException.Kind.INVALID_DISPLAY_FILTER, assertThrows(CaptureException.class,
                () -> session.saveAs(folder.resolve("x.pcap"), "tcp.port = 80")).kind());
    }

    @Test
    void analysisOfTheSampleFile(@TempDir Path folder) throws Exception {
        CaptureSession session = fixture.services.captures().open(folder.resolve("x.pcap"), null);
        fixture.run(Duration.ofMillis(100));
        ProtocolNode root = session.analysis().protocolHierarchy("");
        assertEquals("Frames", root.name());
        assertEquals(SampleCaptures.FILE_PACKETS, root.packets());
        assertEquals(session.stats().bytes(), root.bytes());
        assertEquals("Ethernet", root.children().getFirst().name());

        assertFalse(session.analysis().conversations("", 10).isEmpty());
        assertTrue(session.analysis().conversations("", 10).size() <= 10);
        assertFalse(session.analysis().endpoints("tcp", 5).isEmpty());

        List<IoBucket> buckets = session.analysis().ioGraph(Duration.ofSeconds(1), "");
        assertEquals(SampleCaptures.FILE_PACKETS, buckets.stream().mapToLong(IoBucket::packets).sum());
        assertTrue(session.analysis().ioGraph(Duration.ofNanos(1_000), "").size() <= 2_000);

        int http = session.packets().view("http.request.method == \"GET\"", null).packetIndex(0);
        assertTrue(session.analysis().streamFilter(http).startsWith("tcp.stream == "));
        StreamTranscript transcript = session.analysis().followStream(http, 1 << 20);
        String text = new String(transcript.chunks().getFirst().data(), StandardCharsets.ISO_8859_1);
        assertTrue(text.startsWith("GET "), text);
        assertTrue(transcript.chunks().stream().anyMatch(chunk -> !chunk.fromA()), "the answer");
        assertTrue(session.analysis().followStream(http, 10).truncated());

        int arp = session.packets().view("arp", null).packetIndex(0);
        assertEquals(CaptureException.Kind.NO_STREAM,
                assertThrows(CaptureException.class, () -> session.analysis().followStream(arp, 100)).kind());
        assertEquals(SampleCaptures.FILE_PACKETS, session.analysis().summary().packets());
    }

    @Test
    void filtersAreCheckedWithPositions() {
        var captures = fixture.services.captures();
        assertTrue(captures.checkDisplayFilter("").isEmpty());
        assertTrue(captures.checkDisplayFilter("ip.addr == 192.168.1.10 && tcp.port == 443").isEmpty());
        assertEquals(0, captures.checkDisplayFilter("foo.bar == 1").orElseThrow().position());
        assertEquals(9, captures.checkDisplayFilter("tcp.port = 80").orElseThrow().position());
        assertTrue(captures.checkCaptureFilter("tcp port 443 and host 192.168.1.10").isEmpty());
        assertEquals(5, captures.checkCaptureFilter("port eighty").orElseThrow().position());
        assertEquals("ip.addr == 192.168.1.10", captures.hostFilter("192.168.1.10"));
        assertEquals("eth.addr == dc:39:6f:2a:b1:40", captures.hostFilter("DC:39:6F:2A:B1:40"));
        assertTrue(captures.displayFilterFields().stream().anyMatch(field -> field.name().equals("tcp.port")));
        for (var field : captures.displayFilterFields()) {
            assertTrue(captures.checkDisplayFilter(field.example()).isEmpty(), field.example());
        }
    }

    @Test
    void interfacesAndActivity() throws Exception {
        var interfaces = fixture.services.captures().interfaces();
        assertTrue(interfaces.getFirst().carriesDefaultRoute());
        assertEquals(4, interfaces.size());
        List<Integer> reports = Collections.synchronizedList(new ArrayList<>());
        AutoCloseable watch = fixture.services.captures().watchActivity(activity -> reports.add(activity.size()));
        fixture.run(Duration.ofSeconds(3));
        watch.close();
        int seen = reports.size();
        assertTrue(seen >= 3 && seen <= 5, "reports: " + seen);
        fixture.run(Duration.ofSeconds(2));
        assertEquals(seen, reports.size());
    }
}
