package com.terrascope.capture;

import com.terrascope.capture.pcap.PcapWriter;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.CaptureStats;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureException.Kind;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureService;
import com.terrascope.service.CaptureSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static com.terrascope.capture.TestPackets.ACK;
import static com.terrascope.capture.TestPackets.BROADCAST;
import static com.terrascope.capture.TestPackets.HOST_A;
import static com.terrascope.capture.TestPackets.MAC_A;
import static com.terrascope.capture.TestPackets.PSH;
import static com.terrascope.capture.TestPackets.SYN;
import static com.terrascope.capture.TestPackets.ascii;
import static com.terrascope.capture.TestPackets.concat;
import static com.terrascope.capture.TestPackets.ethernet;
import static com.terrascope.capture.TestPackets.ip4;
import static com.terrascope.capture.TestPackets.mac;
import static com.terrascope.capture.TestPackets.tcpFromA;
import static com.terrascope.capture.TestPackets.tcpFromB;
import static com.terrascope.capture.TestPackets.u16;
import static com.terrascope.capture.TestPackets.u8;
import static com.terrascope.capture.TestPackets.udpFromA;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaptureServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-01T12:00:00Z");

    @TempDir
    Path home;

    private EventBus bus;
    private TestAccounts accounts;
    private CaptureModule module;
    private final List<Events.AppEvent> events = new CopyOnWriteArrayList<>();

    private static List<byte[]> packets() {
        byte[] request = ascii("GET / HTTP/1.1\r\nHost: example.com\r\n\r\n");
        return List.of(
                tcpFromA(80, 1000, 0, SYN, new byte[0]),
                tcpFromB(80, 5000, 1001, SYN | ACK, new byte[0]),
                tcpFromA(80, 1001, 5001, PSH | ACK, request),
                udpFromA(50000, 53, new byte[12]),
                ethernet(BROADCAST, MAC_A, 0x0806, concat(u16(1), u16(0x0800), u8(6), u8(4), u16(1), mac(MAC_A),
                        ip4(HOST_A), new byte[6], ip4("192.168.1.1"))));
    }

    @BeforeEach
    void setUp() {
        bus = new EventBus();
        bus.subscribe(Events.AppEvent.class, events::add);
        accounts = TestAccounts.acknowledged();
        module = module(new FakeDriver(true, packets(), 200_000, -1));
    }

    private CaptureModule module(CaptureDriver driver) {
        return CaptureModule.create(new AppPaths(home), bus, accounts, accounts.settings(), driver,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        module.close();
        bus.close();
    }

    private CaptureService service() {
        return module.captures();
    }

    /** Remembers every listener call in order. */
    private static final class Recorder implements CaptureListener {
        final List<String> calls = new CopyOnWriteArrayList<>();
        final CountDownLatch stopped = new CountDownLatch(1);
        final List<Long> packetTimes = new CopyOnWriteArrayList<>();
        volatile CaptureStopReason reason;
        volatile CaptureException error;
        volatile String callerThread;

        @Override
        public void onPackets(int packetCount) {
            calls.add("packets " + packetCount);
            packetTimes.add(System.nanoTime());
            callerThread = Thread.currentThread().getName();
        }

        @Override
        public void onStats(CaptureStats stats) {
            calls.add("stats");
        }

        @Override
        public void onStopped(CaptureStopReason stopReason, CaptureException failure) {
            calls.add("stopped");
            reason = stopReason;
            error = failure;
            stopped.countDown();
        }

        void await() throws InterruptedException {
            assertTrue(stopped.await(20, TimeUnit.SECONDS), "the session stops; calls " + calls);
        }
    }

    private Path pcap(List<byte[]> packets) throws IOException {
        Path file = Files.createTempFile(home, "capture", ".pcap");
        try (PcapWriter writer = new PcapWriter(Files.newOutputStream(file), 1)) {
            for (int i = 0; i < packets.size(); i++) {
                writer.write(1_700_000_000_000_000_000L + i * 1_000_000L, packets.get(i).length, packets.get(i));
            }
        }
        return file;
    }

    private <T extends Events.AppEvent> List<T> events(Class<T> type) {
        assertTrue(bus.drain(Duration.ofSeconds(5)));
        return events.stream().filter(type::isInstance).map(type::cast).toList();
    }

    private Path workingFolder() {
        return new AppPaths(home).captures();
    }

    private long workingFiles() throws IOException {
        try (Stream<Path> files = Files.list(workingFolder())) {
            return files.count();
        }
    }

    @Test
    void openedFileIsReadToTheEndAndAnnounced() throws Exception {
        Path file = pcap(packets());
        Recorder recorder = new Recorder();
        CaptureSession session = service().open(file, recorder);
        recorder.await();
        assertEquals(CaptureStopReason.END_OF_FILE, recorder.reason);
        assertNull(recorder.error);
        assertEquals("stopped", recorder.calls.getLast());
        assertEquals(1, recorder.calls.stream().filter("stopped"::equals).count());
        assertEquals("packets 5", recorder.calls.get(recorder.calls.size() - 3));
        assertNotEquals(Thread.currentThread().getName(), recorder.callerThread);
        assertFalse(session.running());
        assertFalse(session.live());
        assertTrue(session.options().isEmpty());
        assertEquals(file.toAbsolutePath(), session.file().orElseThrow());
        assertEquals(file.getFileName().toString(), session.sourceName());
        assertEquals(NOW, session.startedAt());
        assertEquals(5, session.packets().size());
        assertEquals(ProtocolKind.HTTP, session.packets().summary(2).protocol());

        Events.CaptureStarted started = events(Events.CaptureStarted.class).getFirst();
        assertEquals(session.id(), started.sessionId());
        assertNull(started.options());
        assertTrue(events(Events.TrafficTick.class).isEmpty(), "no traffic ticks for files");
        CaptureSummary summary = events(Events.CaptureStopped.class).getFirst().summary();
        assertTrue(events.indexOf(started) < events.indexOf(events(Events.CaptureStopped.class).getFirst()));
        assertEquals(5, summary.packets());
        assertEquals(CaptureStopReason.END_OF_FILE, summary.stopReason());
        assertFalse(summary.live());
        assertEquals(Instant.ofEpochSecond(1_700_000_000L), summary.firstPacketAt());
        assertEquals(Duration.ofMillis(4), summary.duration());
        assertEquals(1, summary.packetsByProtocol().get(ProtocolKind.HTTP));
        assertEquals(2, summary.packetsByProtocol().get(ProtocolKind.TCP));
        assertEquals(HOST_A, summary.topTalkers().getFirst().address());
        assertTrue(summary.topConversations().size() <= 10);
        assertEquals(summary.packets(), session.analysis().summary().packets());
    }

    @Test
    void analysisOfASession() throws Exception {
        Recorder recorder = new Recorder();
        CaptureSession session = service().open(pcap(packets()), recorder);
        recorder.await();
        assertEquals("tcp.stream == 0", session.analysis().streamFilter(2));
        assertEquals("udp.stream == 0", session.analysis().streamFilter(3));
        assertEquals("eth.addr == " + MAC_A + " && eth.addr == " + BROADCAST, session.analysis().streamFilter(4));
        assertEquals(Kind.NO_STREAM, assertThrows(CaptureException.class,
                () -> session.analysis().followStream(4, 100)).kind());
        assertEquals(Kind.NO_STREAM, assertThrows(CaptureException.class,
                () -> session.analysis().followStream(99, 100)).kind());
        assertTrue(new String(session.analysis().followStream(0, 1000).chunks().getFirst().data()).startsWith("GET"));
        assertEquals(Kind.INVALID_DISPLAY_FILTER, assertThrows(CaptureException.class,
                () -> session.analysis().conversations("tcp.port = 1", 5)).kind());
        assertEquals(3, session.analysis().protocolHierarchy("tcp").packets());
        assertEquals(5, session.analysis().ioGraph(Duration.ofMillis(1), "").size());
        assertEquals(5, session.analysis().ioGraph(Duration.ZERO, "").stream().mapToLong(b -> b.packets()).sum());
        assertEquals(1, session.analysis().endpoints("arp", 10).stream().filter(e -> e.address().equals(MAC_A)).count());
    }

    @Test
    void saveAsWritesTheSelectedPacketsAndAnnouncesIt() throws Exception {
        Path source = pcap(packets());
        Recorder recorder = new Recorder();
        CaptureSession session = service().open(source, recorder);
        recorder.await();
        Path target = home.resolve("saved with spaces – ü.pcap");
        assertEquals(3, session.saveAs(target, "tcp"));
        assertEquals(target.toAbsolutePath(), session.file().orElseThrow());
        Events.CaptureSaved saved = events(Events.CaptureSaved.class).getFirst();
        assertEquals(session.id(), saved.sessionId());
        assertEquals(3, saved.packets());
        assertEquals(target.toAbsolutePath(), saved.file());
        assertEquals(target.toAbsolutePath().toString(), session.analysis().summary().savedFile());

        Recorder reread = new Recorder();
        CaptureSession again = service().open(target, reread);
        reread.await();
        assertEquals(3, again.packets().size());
        assertEquals(session.packets().summary(2), again.packets().summary(2));

        assertEquals(1, session.saveAs(source, "arp"), "saving over the file the session came from");
        Recorder third = new Recorder();
        CaptureSession overwritten = service().open(source, third);
        third.await();
        assertEquals(1, overwritten.packets().size());
        assertEquals(5, session.packets().size(), "the session keeps its packets");
        try (Stream<Path> files = Files.list(home)) {
            assertTrue(files.noneMatch(path -> path.getFileName().toString().endsWith(".part")));
        }
    }

    @Test
    void saveAsReportsWhatCannotBeWritten() throws Exception {
        Recorder recorder = new Recorder();
        CaptureSession session = service().open(pcap(packets()), recorder);
        recorder.await();
        assertEquals(Kind.FILE_NOT_WRITABLE, assertThrows(CaptureException.class,
                () -> session.saveAs(home.resolve("missing").resolve("x.pcap"), "")).kind());
        assertEquals(Kind.FILE_NOT_WRITABLE, assertThrows(CaptureException.class,
                () -> session.saveAs(home, "")).kind());
        assertEquals(Kind.INVALID_DISPLAY_FILTER, assertThrows(CaptureException.class,
                () -> session.saveAs(home.resolve("y.pcap"), "((")).kind());
        assertTrue(events(Events.CaptureSaved.class).isEmpty());
    }

    @Test
    void unreadableFilesAreRefusedAtOnce() throws Exception {
        Path empty = Files.createFile(home.resolve("empty.pcap"));
        Path text = Files.writeString(home.resolve("notes.pcap"), "not a capture");
        Path pcapng = Files.write(home.resolve("trace.pcapng"),
                ByteBuffer.allocate(28).putInt(0x0a0d0d0a).array());
        for (Path file : List.of(empty, text, pcapng, home.resolve("missing.pcap"), home)) {
            CaptureException e = assertThrows(CaptureException.class, () -> service().open(file, null));
            assertEquals(Kind.FILE_NOT_READABLE, e.kind(), file.toString());
            assertFalse(e.advice().isEmpty());
        }
        assertEquals(0, workingFiles(), "no working file is left by a refused open");
    }

    @Test
    void damagedFileKeepsThePacketsBeforeTheDamage() throws Exception {
        Path file = pcap(packets());
        byte[] bad = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(0).putInt(0x7000_0000)
                .putInt(0x7000_0000).array();
        Files.write(file, concat(Files.readAllBytes(file), bad));
        Recorder recorder = new Recorder();
        CaptureSession session = service().open(file, recorder);
        recorder.await();
        assertEquals(CaptureStopReason.ERROR, recorder.reason);
        assertEquals(Kind.FILE_NOT_READABLE, recorder.error.kind());
        assertEquals(5, session.packets().size());
    }

    @Test
    void closeReturnsAtOnceAndTheWorkingFileGoes() throws Exception {
        Recorder recorder = new Recorder();
        CaptureSession session = service().open(pcap(packets()), recorder);
        recorder.await();
        assertEquals(1, workingFiles());
        assertTimeoutPreemptively(Duration.ofMillis(200), session::close);
        session.close();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (workingFiles() > 0 && System.nanoTime() < end) {
            Thread.sleep(10);
        }
        assertEquals(0, workingFiles());
        assertThrows(IllegalStateException.class, () -> session.packets().summary(0));
    }

    @Test
    void moduleDeletesLeftoversAtStartAndEverythingAtClose() throws Exception {
        module.close();
        Path leftover = Files.writeString(workingFolder().resolve("crashed.packets"), "x");
        Path userFile = Files.writeString(workingFolder().resolve("keep.txt"), "x");
        module = module(new FakeDriver(true, packets(), 200_000, -1));
        assertFalse(Files.exists(leftover));
        assertTrue(Files.exists(userFile));
        Files.delete(userFile);
        Recorder fileRecorder = new Recorder();
        service().open(pcap(packets()), fileRecorder);
        service().start(CaptureOptions.defaults(FakeDriver.ADAPTER, 1_000_000), new Recorder());
        fileRecorder.await();
        assertEquals(2, workingFiles());
        module.close();
        module.close();
        assertEquals(0, workingFiles());
        assertEquals(Kind.FAILED, assertThrows(CaptureException.class,
                () -> service().open(pcap(packets()), null)).kind());
    }

    @Test
    void liveCaptureNeedsAnAcknowledgedAccountAndTheDriver() {
        CaptureOptions options = CaptureOptions.defaults(FakeDriver.ADAPTER, 100);
        accounts.signOutQuietly();
        assertEquals(Kind.NOT_ACKNOWLEDGED, assertThrows(CaptureException.class,
                () -> service().start(options, null)).kind());
        accounts.signIn(false);
        assertEquals(Kind.NOT_ACKNOWLEDGED, assertThrows(CaptureException.class,
                () -> service().start(options, null)).kind());
        accounts.signIn(true);
        assertEquals(Kind.INTERFACE_NOT_FOUND, assertThrows(CaptureException.class,
                () -> service().start(CaptureOptions.defaults("nope", 100), null)).kind());
        assertEquals(Kind.INVALID_CAPTURE_FILTER, assertThrows(CaptureException.class,
                () -> service().start(options.withCaptureFilter("bogus ((("), null)).kind());

        module.close();
        module = module(new FakeDriver(false, packets(), 0, -1));
        assertFalse(service().availability().available());
        assertEquals(Kind.DRIVER_MISSING, assertThrows(CaptureException.class,
                () -> service().start(options, null)).kind());
        assertEquals(Kind.DRIVER_MISSING, assertThrows(CaptureException.class, () -> service().interfaces()).kind());
    }

    @Test
    void liveCaptureStopsAtThePacketLimitWithTrafficTicks() throws Exception {
        Recorder recorder = new Recorder();
        long start = System.nanoTime();
        CaptureSession session = service().start(CaptureOptions.defaults(FakeDriver.ADAPTER, 3_000), recorder);
        assertTrue(session.live());
        assertEquals("Fake", session.sourceName());
        recorder.await();
        double seconds = (System.nanoTime() - start) / 1e9;
        assertEquals(CaptureStopReason.LIMIT_REACHED, recorder.reason);
        assertEquals(3_000, session.packets().size());
        assertEquals(3_000, session.stats().packets());
        Events.CaptureStarted started = events(Events.CaptureStarted.class).getFirst();
        assertEquals(FakeDriver.ADAPTER, started.options().interfaceId());
        List<Events.TrafficTick> ticks = events(Events.TrafficTick.class);
        assertFalse(ticks.isEmpty());
        assertTrue(ticks.size() <= seconds * 1000 / PacketSession.TICK_MILLIS + 2,
                ticks.size() + " ticks in " + seconds + " s");
        assertTrue(ticks.stream().allMatch(tick -> !tick.flows().isEmpty() && tick.sessionId().equals(session.id())));
        long ticked = ticks.stream().flatMap(tick -> tick.flows().stream()).mapToLong(flow -> flow.packets()).sum();
        assertEquals(3_000, ticked, "every packet with addresses is in exactly one tick");
        for (int i = 1; i < recorder.packetTimes.size() - 1; i++) {
            assertTrue(recorder.packetTimes.get(i) - recorder.packetTimes.get(i - 1)
                    >= TimeUnit.MILLISECONDS.toNanos(PacketSession.PACKETS_PAUSE_MILLIS - 5));
        }
        assertEquals(CaptureStopReason.LIMIT_REACHED,
                events(Events.CaptureStopped.class).getFirst().summary().stopReason());
    }

    @Test
    void settingsLimitTheCaptureToo() throws Exception {
        accounts.settings().update(accounts.settings().current().toBuilder().maxPacketsPerCapture(1_000).build());
        Recorder recorder = new Recorder();
        CaptureSession session = service().start(CaptureOptions.defaults(FakeDriver.ADAPTER, 1_000_000), recorder);
        recorder.await();
        assertEquals(1_000, session.packets().size());
    }

    @Test
    void liveCaptureStopsAtTheTimeLimit() throws Exception {
        Recorder recorder = new Recorder();
        CaptureOptions options = new CaptureOptions(FakeDriver.ADAPTER, "", true, 65535, 5_000_000,
                Duration.ofMillis(300));
        CaptureSession session = service().start(options, recorder);
        recorder.await();
        assertEquals(CaptureStopReason.LIMIT_REACHED, recorder.reason);
        assertTrue(session.stats().elapsed().toMillis() >= 300);
        assertTrue(session.stats().elapsed().toMillis() < 3_000);
    }

    @Test
    void stopIsIdempotentAndReturnsOnceStopped() throws Exception {
        Recorder recorder = new Recorder();
        CaptureSession session = service().start(CaptureOptions.defaults(FakeDriver.ADAPTER, 5_000_000), recorder);
        Thread.sleep(150);
        session.stop();
        assertFalse(session.running());
        assertEquals(1, recorder.stopped.getCount() == 0 ? 1 : 0);
        session.stop();
        assertEquals(CaptureStopReason.STOPPED_BY_USER, recorder.reason);
        int size = session.packets().size();
        Thread.sleep(100);
        assertEquals(size, session.packets().size(), "nothing arrives after stop");
        assertEquals(1, recorder.calls.stream().filter("stopped"::equals).count());
    }

    @Test
    void lostAdapterEndsTheCaptureWithTheReason() throws Exception {
        module.close();
        module = module(new FakeDriver(true, packets(), 100_000, 50));
        Recorder recorder = new Recorder();
        CaptureSession session = service().start(CaptureOptions.defaults(FakeDriver.ADAPTER, 1_000), recorder);
        recorder.await();
        assertEquals(CaptureStopReason.INTERFACE_LOST, recorder.reason);
        assertTrue(recorder.error.getMessage().contains("went away"));
        assertEquals(50, session.packets().size());
    }

    @Test
    void signingOutStopsRunningCaptures() throws Exception {
        Recorder recorder = new Recorder();
        CaptureSession session = service().start(CaptureOptions.defaults(FakeDriver.ADAPTER, 5_000_000), recorder);
        bus.publish(new Events.SignedOut(accounts.current().orElseThrow().user()));
        recorder.await();
        assertEquals(CaptureStopReason.STOPPED_BY_USER, recorder.reason);
        assertFalse(session.running());
    }

    @Test
    void startAndStopManyTimesReleasesEveryHandle() throws Exception {
        FakeDriver driver = new FakeDriver(true, packets(), 50_000, -1);
        module.close();
        module = module(driver);
        List<CaptureSession> sessions = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            Recorder recorder = new Recorder();
            CaptureSession session = service().start(CaptureOptions.defaults(FakeDriver.ADAPTER, 1 + i * 37L),
                    recorder);
            if (i % 2 == 0) {
                session.stop();
            }
            session.close();
            sessions.add(session);
            recorder.await();
            assertEquals(1, recorder.calls.stream().filter("stopped"::equals).count());
        }
        module.close();
        assertEquals(0, driver.open.get(), "every adapter handle is closed");
        assertEquals(0, workingFiles());
    }

    @Test
    void listenerFailuresDoNotStopTheCapture() throws Exception {
        CountDownLatch stopped = new CountDownLatch(1);
        CaptureSession session = service().start(CaptureOptions.defaults(FakeDriver.ADAPTER, 500),
                new CaptureListener() {
                    @Override
                    public void onPackets(int packetCount) {
                        throw new IllegalStateException("listener bug");
                    }

                    @Override
                    public void onStopped(CaptureStopReason reason, CaptureException error) {
                        stopped.countDown();
                    }
                });
        assertTrue(stopped.await(10, TimeUnit.SECONDS));
        assertEquals(500, session.packets().size());
    }

    @Test
    void stopFromInsideTheListenerDoesNotDeadlock() throws Exception {
        CaptureSession[] holder = new CaptureSession[1];
        CountDownLatch stopped = new CountDownLatch(1);
        holder[0] = service().start(CaptureOptions.defaults(FakeDriver.ADAPTER, 5_000_000), new CaptureListener() {
            @Override
            public void onPackets(int packetCount) {
                if (holder[0] != null) {
                    holder[0].stop();
                }
            }

            @Override
            public void onStopped(CaptureStopReason reason, CaptureException error) {
                stopped.countDown();
            }
        });
        assertTrue(stopped.await(10, TimeUnit.SECONDS));
    }

    @Test
    void filtersAndFieldsPassThrough() {
        assertTrue(service().checkDisplayFilter("tcp.port == 443").isEmpty());
        assertEquals(9, service().checkDisplayFilter("tcp.port = 443").orElseThrow().position());
        assertTrue(service().checkCaptureFilter("").isEmpty());
        assertTrue(service().checkCaptureFilter("bogus").isPresent());
        assertTrue(service().displayFilterFields().size() > 40);
        assertEquals("ip.addr == 10.0.0.1", service().hostFilter("10.0.0.1"));
    }

    @Test
    void activityWatchReportsAboutOncePerSecondUntilClosed() throws Exception {
        FakeDriver driver = new FakeDriver(true, packets(), 1_000_000, -1);
        module.close();
        module = module(driver);
        List<List<com.terrascope.model.capture.InterfaceActivity>> reports = new CopyOnWriteArrayList<>();
        AutoCloseable watch = service().watchActivity(reports::add);
        Thread.sleep(2_300);
        watch.close();
        int count = reports.size();
        assertTrue(count >= 1 && count <= 3, count + " reports");
        assertEquals(FakeDriver.ADAPTER, reports.getFirst().getFirst().interfaceId());
        assertTrue(reports.getLast().getFirst().packetsPerSecond() > 10);
        Thread.sleep(1_200);
        assertEquals(count, reports.size(), "no reports after close");
        assertEquals(0, driver.open.get());
    }
}
