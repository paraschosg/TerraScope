package com.terrascope.capture;

import com.terrascope.capture.dissect.Dissector;
import com.terrascope.capture.npcap.NpcapDriver;
import com.terrascope.capture.store.Packets;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.CaptureStats;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.PacketNote;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.StreamChunk;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureException.Kind;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureService;
import com.terrascope.service.CaptureSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static com.terrascope.capture.TestPackets.concat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Real capture through Npcap, on the loopback adapter only, of traffic this test makes itself
 * between its own server and client on 127.0.0.1. Skipped when Npcap is not available.
 */
class LiveLoopbackTest {

    @TempDir
    Path home;

    private EventBus bus;
    private CaptureModule module;
    private CaptureService service;
    private CaptureInterface loopback;
    private final List<Events.AppEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws CaptureException {
        assumeTrue(new NpcapDriver().availability().available(), "Npcap is not available");
        bus = new EventBus();
        bus.subscribe(Events.AppEvent.class, events::add);
        TestAccounts accounts = TestAccounts.acknowledged();
        module = CaptureModule.create(new AppPaths(home), bus, accounts, accounts.settings());
        service = module.captures();
        loopback = service.interfaces().stream().filter(CaptureInterface::loopback).findFirst().orElse(null);
        assumeTrue(loopback != null, "Npcap has no loopback adapter");
    }

    @AfterEach
    void tearDown() {
        if (module != null) {
            module.close();
            bus.close();
        }
    }

    @Test
    void capturesItsOwnTcpExchangeOnLoopback() throws Exception {
        assertTrue(service.availability().title().startsWith("Npcap"), service.availability().title());
        assertTrue(loopback.up());
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            int port = server.getLocalPort();
            CountDownLatch stopped = new CountDownLatch(1);
            CaptureStopReason[] reason = new CaptureStopReason[1];
            List<CaptureStats> stats = new CopyOnWriteArrayList<>();
            CaptureOptions options = CaptureOptions.defaults(loopback.id(), 10_000)
                    .withCaptureFilter("tcp port " + port);
            CaptureSession session = service.start(options, new CaptureListener() {
                @Override
                public void onStats(CaptureStats value) {
                    stats.add(value);
                }

                @Override
                public void onStopped(CaptureStopReason stopReason, CaptureException error) {
                    reason[0] = stopReason;
                    stopped.countDown();
                }
            });
            Thread.sleep(300);
            exchange(server, port);
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (session.packets().size() < 8 && System.nanoTime() < end) {
                Thread.sleep(50);
            }
            Thread.sleep(300);
            session.stop();
            assertTrue(stopped.await(5, TimeUnit.SECONDS));
            assertEquals(CaptureStopReason.STOPPED_BY_USER, reason[0]);
            assertFalse(session.running());

            Packets store = ((PacketSession) session).store();
            assertEquals(Dissector.LINK_LOOPBACK, store.linkType());
            assertTrue(session.packets().size() >= 8, "packets: " + session.packets().size());
            PacketSummary first = session.packets().summary(0);
            assertEquals("127.0.0.1", first.source());
            assertEquals(port, first.destinationPort());
            assertTrue(first.notes().contains(PacketNote.TCP_SYN), first.info());
            assertTrue(first.timestampNanos() > 1_700_000_000_000_000_000L);
            for (int i = 0; i < session.packets().size(); i++) {
                PacketSummary summary = session.packets().summary(i);
                assertTrue(summary.protocol() == ProtocolKind.TCP, summary.info());
                assertTrue(summary.sourcePort() == port || summary.destinationPort() == port);
                assertFalse(summary.notes().contains(PacketNote.MALFORMED), summary.info());
            }
            List<StreamChunk> chunks = session.analysis().followStream(0, 1000).chunks();
            assertEquals("hello", new String(chunks.get(0).data(), StandardCharsets.US_ASCII));
            assertTrue(chunks.get(0).fromA());
            assertEquals("world", new String(chunks.get(1).data(), StandardCharsets.US_ASCII));
            assertEquals(session.packets().size(), session.stats().packets());
            assertEquals(0, session.stats().droppedByApp());

            assertTrue(bus.drain(Duration.ofSeconds(5)));
            assertTrue(events.stream().anyMatch(event -> event instanceof Events.CaptureStarted started
                    && started.options() != null && started.sessionId().equals(session.id())));
            assertTrue(events.stream().anyMatch(event -> event instanceof Events.TrafficTick));
            assertTrue(events.stream().anyMatch(event -> event instanceof Events.CaptureStopped stoppedEvent
                    && stoppedEvent.summary().packets() == session.packets().size()));
            session.close();
        }
        module.close();
        try (Stream<Path> files = Files.list(new AppPaths(home).captures())) {
            assertEquals(0, files.count(), "the working file is gone");
        }
    }

    private static void exchange(ServerSocket server, int port) throws Exception {
        Thread serving = Thread.ofPlatform().start(() -> {
            try (Socket accepted = server.accept()) {
                InputStream in = accepted.getInputStream();
                byte[] question = in.readNBytes(5);
                if (new String(question, StandardCharsets.US_ASCII).equals("hello")) {
                    accepted.getOutputStream().write("world".getBytes(StandardCharsets.US_ASCII));
                    accepted.getOutputStream().flush();
                }
                in.read();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        try (Socket client = new Socket(InetAddress.getLoopbackAddress(), port)) {
            OutputStream out = client.getOutputStream();
            out.write("hello".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            assertEquals("world", new String(client.getInputStream().readNBytes(5), StandardCharsets.US_ASCII));
        }
        serving.join(5_000);
    }

    @Test
    void adaptersComeWithFriendlyNamesAndTheDefaultRouteFirst() throws CaptureException {
        List<CaptureInterface> adapters = service.interfaces();
        adapters.forEach(adapter -> System.out.printf("adapter: %-30s up=%-5s route=%-5s loopback=%-5s %d addresses%n",
                adapter.name(), adapter.up(), adapter.carriesDefaultRoute(), adapter.loopback(),
                adapter.addresses().size()));
        if (adapters.stream().anyMatch(CaptureInterface::carriesDefaultRoute)) {
            assertTrue(adapters.getFirst().carriesDefaultRoute());
        }
        assertEquals("Loopback", loopback.name());
        assertTrue(adapters.stream().allMatch(adapter -> !adapter.name().isBlank() && !adapter.id().isBlank()));
    }

    @Test
    void refusalsComeFromTheRealDriver() {
        assertTrue(service.checkCaptureFilter("tcp port 443").isEmpty());
        assertTrue(service.checkCaptureFilter("tcp port").isPresent());
        assertEquals(Kind.INVALID_CAPTURE_FILTER, assertThrows(CaptureException.class,
                () -> service.start(CaptureOptions.defaults(loopback.id(), 10).withCaptureFilter("tcp port"), null))
                .kind());
        assertEquals(Kind.INTERFACE_NOT_FOUND, assertThrows(CaptureException.class,
                () -> service.start(CaptureOptions.defaults("\\Device\\NPF_{00000000-0000-0000-0000-000000000000}", 10),
                        null)).kind());
    }

    @Test
    void startAndStopManyTimesOnLoopback() throws Exception {
        for (int i = 0; i < 6; i++) {
            CountDownLatch stopped = new CountDownLatch(1);
            CaptureSession session = service.start(CaptureOptions.defaults(loopback.id(), 100)
                    .withCaptureFilter("tcp port 9"), new CaptureListener() {
                        @Override
                        public void onStopped(CaptureStopReason reason, CaptureException error) {
                            stopped.countDown();
                        }
                    });
            session.stop();
            assertTrue(stopped.await(5, TimeUnit.SECONDS));
            session.close();
        }
    }

    @Test
    void pcapngOpensThroughNpcap() throws Exception {
        byte[] packet = TestPackets.udpFromA(5000, 6000, "ping".getBytes(StandardCharsets.US_ASCII));
        Path file = home.resolve("trace – ü.pcapng");
        Files.write(file, pcapng(packet));
        CountDownLatch stopped = new CountDownLatch(1);
        CaptureSession session = service.open(file, new CaptureListener() {
            @Override
            public void onStopped(CaptureStopReason reason, CaptureException error) {
                stopped.countDown();
            }
        });
        assertTrue(stopped.await(5, TimeUnit.SECONDS));
        assertEquals(1, session.packets().size());
        assertEquals(ProtocolKind.UDP, session.packets().summary(0).protocol());
        assertEquals(1_700_000_000_123_456_000L, session.packets().summary(0).timestampNanos());
    }

    /** A section header, one Ethernet interface and one enhanced packet block, little-endian. */
    private static byte[] pcapng(byte[] packet) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(block(0x0a0d0d0a, ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(0x1a2b3c4d)
                .putShort((short) 1).putShort((short) 0).putLong(-1).array()));
        out.writeBytes(block(1, ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 1)
                .putShort((short) 0).putInt(65535).array()));
        long micros = 1_700_000_000_123_456L;
        int padded = (packet.length + 3) / 4 * 4;
        ByteBuffer body = ByteBuffer.allocate(20 + padded).order(ByteOrder.LITTLE_ENDIAN).putInt(0)
                .putInt((int) (micros >>> 32)).putInt((int) micros).putInt(packet.length).putInt(packet.length)
                .put(packet);
        out.writeBytes(block(6, body.array()));
        return out.toByteArray();
    }

    private static byte[] block(int type, byte[] body) {
        int length = 12 + body.length;
        byte[] head = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(type).putInt(length).array();
        byte[] tail = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(length).array();
        return concat(head, body, tail);
    }
}
