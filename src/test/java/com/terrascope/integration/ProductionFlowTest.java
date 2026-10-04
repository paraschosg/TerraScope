package com.terrascope.integration;

import com.terrascope.Wiring;
import com.terrascope.core.AppContext;
import com.terrascope.core.Events.AppEvent;
import com.terrascope.core.Events.CaptureStopped;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Events.ScanRecorded;
import com.terrascope.model.Availability;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.insights.Period;
import com.terrascope.model.insights.Totals;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortChange;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureSession;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The real app without its windows: {@link Wiring#production()} on a home folder of its own,
 * driven through the service contracts the screens use. Everything it sends goes to listeners it
 * starts on 127.0.0.1; the live capture runs on the Npcap loopback adapter only and is skipped
 * (the test then reports as skipped, after every other step ran) when Npcap is not installed.
 */
@Timeout(value = 90, unit = TimeUnit.SECONDS)
class ProductionFlowTest {

    private static final Duration PATIENCE = Duration.ofSeconds(30);
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();
    private static final String USERNAME = "owner";
    private static final String PASSWORD = "Integration test 4 owner!";

    @TempDir
    Path home;

    private String homeBefore;
    private AppContext context;
    private Set<Long> processesBefore;
    private final Bus bus = new Bus();

    @BeforeEach
    void startTheApp() {
        processesBefore = runningChildren();
        homeBefore = System.getProperty("terrascope.home");
        System.setProperty("terrascope.home", home.toString());
        context = Wiring.production();
        context.events().subscribe(AppEvent.class, bus::add);
    }

    @AfterEach
    void stopTheApp() {
        if (context != null) {
            context.close();
        }
        if (homeBefore == null) {
            System.clearProperty("terrascope.home");
        } else {
            System.setProperty("terrascope.home", homeBefore);
        }
    }

    @Test
    void anAccountScansCapturesSignsOutExportsAndLeavesNothingBehind() throws Exception {
        assertFalse(context.demo());
        assertEquals(home.toAbsolutePath().normalize(), context.paths().home());
        assertFalse(context.accounts().hasAnyAccount());

        // Account: register, sign in, acknowledge the authorised-use notice.
        UserAccount registered = context.accounts().register(USERNAME, "Owner", PASSWORD.toCharArray());
        assertFalse(registered.authorizedUseAcknowledged());
        Session session = context.accounts().signIn(USERNAME, PASSWORD.toCharArray());
        assertEquals(registered.id(), session.user().id());
        assertTrue(context.accounts().acknowledgeAuthorizedUse().authorizedUseAcknowledged());
        assertTrue(context.session().orElseThrow().user().authorizedUseAcknowledged());

        try (ServerSocket open = new ServerSocket(0, 50, LOOPBACK)) {
            int openPort = open.getLocalPort();
            int laterOpen = freePort();
            int closed = freePort();
            Thread accepting = acceptAndClose(open);

            // First scan: one listener open, two ports closed.
            ScanRequest request = quickStyle(openPort, laterOpen, closed);
            ScanPlan plan = context.scans().plan(request);
            assertEquals(1, plan.hostCount());
            assertEquals(3, plan.portCount());
            assertFalse(plan.needsPublicConfirmation());
            ScanResult first = scan(request);
            assertEquals(PortState.OPEN, portOf(first, openPort).state());
            assertFalse(portOf(first, laterOpen).state() == PortState.OPEN);
            long firstId = recorded(first.jobId());

            assertEquals(firstId, context.history().scanByJobId(first.jobId()).orElseThrow().id());
            List<ScanRecord> scans = context.history().scans("", 10, 0);
            assertEquals(List.of(first.jobId()), scans.stream().map(ScanRecord::jobId).toList());
            assertEquals(ScanState.COMPLETED, scans.getFirst().state());
            assertEquals(1, scans.getFirst().hostsUp());
            assertEquals(1, scans.getFirst().openPorts());
            Device device = context.inventory().deviceByAddress("127.0.0.1").orElseThrow();
            assertTrue(device.openPorts().contains(openPort), device.openPorts().toString());
            Totals totals = context.insights().summary(Period.ALL_TIME).totals();
            assertEquals(1, totals.scans());
            assertEquals(1, totals.devices());
            assertEquals(1, totals.openPorts());

            // Second scan of the same targets after one more port opened: previous scan and diff.
            long againId;
            try (ServerSocket second = new ServerSocket()) {
                second.setReuseAddress(true);
                second.bind(new InetSocketAddress(LOOPBACK, laterOpen), 50);
                Thread acceptingSecond = acceptAndClose(second);
                ScanResult again = scan(request);
                assertEquals(PortState.OPEN, portOf(again, laterOpen).state());
                againId = recorded(again.jobId());

                assertEquals(firstId, context.history().previousOf(againId).orElseThrow().id());
                ScanDiff diff = context.history().diff(firstId, againId).orElseThrow();
                assertTrue(diff.newHosts().isEmpty() && diff.goneHosts().isEmpty(), diff.toString());
                assertEquals(List.of(laterOpen), diff.portChanges().stream().filter(PortChange::opened)
                        .map(PortChange::port).toList(), diff.toString());
                assertEquals(2, context.insights().summary(Period.ALL_TIME).totals().scans());
                second.close();
                acceptingSecond.join(5_000);
            }

            // Live capture on the loopback adapter while bytes go back and forth on 127.0.0.1.
            boolean captured = captureOwnExchange();

            // A scan that is still running when its account signs out is stored for that account.
            ScanListener quiet = new ScanListener() { };
            ScanJob third = context.scans().start(request, quiet);
            context.accounts().signOut();
            ScanResult thirdResult = third.result().get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
            assertTrue(Set.of(ScanState.CANCELLED, ScanState.COMPLETED).contains(thirdResult.state()),
                    thirdResult.state().toString());
            long thirdId = recorded(thirdResult.jobId());
            assertTrue(context.session().isEmpty());
            assertTrue(context.history().scans("", 10, 0).isEmpty(), "nothing is shown while signed out");
            assertTrue(context.inventory().devices("").isEmpty());

            // Another account sees nothing of the first one.
            context.accounts().register("guest", "", PASSWORD.toCharArray());
            context.accounts().signIn("guest", PASSWORD.toCharArray());
            assertTrue(context.history().scans("", 10, 0).isEmpty());
            assertTrue(context.history().captures(10, 0).isEmpty());
            assertEquals(0, context.insights().summary(Period.ALL_TIME).totals().scans());
            context.accounts().signOut();

            context.accounts().signIn(USERNAME, PASSWORD.toCharArray());
            assertEquals(List.of(thirdId, againId, firstId),
                    context.history().scans("", 10, 0).stream().map(ScanRecord::id).toList());
            assertEquals(thirdResult.state(), context.history().scan(thirdId).orElseThrow().state());

            // Export: the account's scans, never its password hash.
            Path export = context.accounts().exportData(home.resolve("chosen"));
            String json = Files.readString(export, StandardCharsets.UTF_8);
            assertTrue(json.contains(first.jobId()), "the export holds the scan");
            assertTrue(json.contains(USERNAME));
            String hash = passwordHashOf(USERNAME);
            assertTrue(hash.length() > 20, "the hash was read");
            assertFalse(json.contains(hash), "the export holds no password hash");
            assertFalse(json.toLowerCase().contains("argon2"), "the export holds no password hash");
            assertFalse(json.contains(PASSWORD));

            open.close();
            accepting.join(5_000);
            context.accounts().signOut();

            // Closing the app leaves no working files and no programs behind.
            context.close();
            context = null;
            try (Stream<Path> left = Files.list(home.resolve("captures"))) {
                assertEquals(List.of(), left.toList(), "capture working files are gone");
            }
            List<String> files = filesUnder(home);
            assertTrue(files.stream().noneMatch(file -> file.endsWith(".part") || file.endsWith("-wal")
                    || file.endsWith("-shm") || file.endsWith("-journal")), files.toString());
            assertTrue(within(Duration.ofSeconds(10), () -> runningChildren().stream()
                    .allMatch(processesBefore::contains)), () -> "still running: " + runningChildren());

            assumeTrue(captured, "Npcap is not available: every step but the live capture ran");
        }
    }

    private static ScanRequest quickStyle(int... ports) {
        String spec = java.util.Arrays.stream(ports).sorted().mapToObj(String::valueOf)
                .collect(Collectors.joining(","));
        ScanProfile quick = ScanProfile.byId(ScanProfile.QUICK);
        return new ScanRequest("127.0.0.1", spec, quick.id(), ScanEngineKind.BUILT_IN, quick.discoverHosts(),
                quick.scanPorts(), quick.detectServices(), quick.detectOs(), ScanTiming.NORMAL, List.of(), false);
    }

    /** Runs a scan to its end through the listener the scanner screen would use. */
    private ScanResult scan(ScanRequest request) throws Exception {
        CompletableFuture<ScanResult> finished = new CompletableFuture<>();
        List<String> calls = new ArrayList<>();
        ScanJob job = context.scans().start(request, new ScanListener() {
            @Override
            public void onHost(Host host) {
                calls.add("host");
            }

            @Override
            public void onFinished(ScanResult result) {
                calls.add("finished");
                finished.complete(result);
            }
        });
        ScanResult result = finished.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
        assertEquals(result, job.result().get(5, TimeUnit.SECONDS));
        assertEquals(ScanState.COMPLETED, result.state(), String.valueOf(result.error()));
        assertEquals("finished", calls.getLast());
        assertEquals(1, result.hostsUp());
        assertEquals("127.0.0.1", result.hosts().getFirst().address());
        return result;
    }

    /** Waits until the recorder has stored the scan and announced it, and returns its id. */
    private long recorded(String jobId) {
        ScanRecorded recorded = bus.await(ScanRecorded.class, event -> event.jobId().equals(jobId));
        assertTrue(context.events().drain(PATIENCE), "the bus delivered");
        return recorded.scanId();
    }

    /** @return false when live capture is not possible here */
    private boolean captureOwnExchange() throws Exception {
        Availability availability = context.captures().availability();
        if (!availability.available()) {
            return false;
        }
        Optional<CaptureInterface> loopback = context.captures().interfaces().stream()
                .filter(CaptureInterface::loopback).findFirst();
        if (loopback.isEmpty()) {
            return false;
        }
        try (ServerSocket echo = new ServerSocket(0, 50, LOOPBACK)) {
            int port = echo.getLocalPort();
            Thread serving = echoOnce(echo);
            AtomicReference<CaptureStopReason> reason = new AtomicReference<>();
            Signal packets = new Signal();
            Signal stopped = new Signal();
            CaptureSession session = context.captures().start(
                    CaptureOptions.defaults(loopback.get().id(), 10_000).withCaptureFilter("tcp port " + port),
                    new CaptureListener() {
                        @Override
                        public void onPackets(int packetCount) {
                            packets.raise();
                        }

                        @Override
                        public void onStopped(CaptureStopReason stopReason, CaptureException error) {
                            reason.set(stopReason);
                            stopped.raise();
                        }
                    });
            try {
                // The driver may need a moment before it sees traffic: talk until it does.
                for (int attempt = 0; attempt < 20 && !packets.raised(); attempt++) {
                    talk(port);
                    packets.await(Duration.ofMillis(500));
                }
                assertTrue(packets.raised(), "the capture saw the exchange");
                session.stop();
                assertTrue(stopped.await(PATIENCE), "the capture stopped");
                assertEquals(CaptureStopReason.STOPPED_BY_USER, reason.get());
                long seen = session.packets().size();
                assertTrue(seen >= 3, "packets: " + seen);

                CaptureStopped announced = bus.await(CaptureStopped.class,
                        event -> event.sessionId().equals(session.id()));
                assertEquals(seen, announced.summary().packets());
                bus.await(RecordsChanged.class, event -> event.kind() == RecordKind.CAPTURES);
                List<CaptureRecord> captures = context.history().captures(10, 0);
                assertEquals(1, captures.size());
                assertEquals(session.id(), captures.getFirst().summary().sessionId());
                assertEquals(seen, captures.getFirst().summary().packets());
                assertTrue(captures.getFirst().summary().live());
                assertEquals(1, context.insights().summary(Period.ALL_TIME).totals().captureSessions());
            } finally {
                session.close();
                echo.close();
                serving.join(5_000);
            }
        }
        return true;
    }

    private static void talk(int port) throws IOException {
        try (Socket client = new Socket(LOOPBACK, port)) {
            client.setSoTimeout(5_000);
            client.getOutputStream().write("hello".getBytes(StandardCharsets.US_ASCII));
            client.getOutputStream().flush();
            assertEquals("hello", new String(client.getInputStream().readNBytes(5), StandardCharsets.US_ASCII));
        }
    }

    /** Echoes five bytes to every client until the server socket is closed. */
    private static Thread echoOnce(ServerSocket server) {
        return Thread.ofPlatform().daemon().start(() -> {
            while (!server.isClosed()) {
                try (Socket accepted = server.accept()) {
                    InputStream in = accepted.getInputStream();
                    accepted.getOutputStream().write(in.readNBytes(5));
                    accepted.getOutputStream().flush();
                } catch (IOException closed) {
                    return;
                }
            }
        });
    }

    /** Accepts connections (the scanner's) and closes them at once, until the socket is closed. */
    private static Thread acceptAndClose(ServerSocket server) {
        return Thread.ofPlatform().daemon().start(() -> {
            while (!server.isClosed()) {
                try (Socket ignored = server.accept()) {
                    // The scanner only connects.
                } catch (IOException closed) {
                    return;
                }
            }
        });
    }

    private static int freePort() throws IOException {
        try (ServerSocket probe = new ServerSocket(0, 1, LOOPBACK)) {
            return probe.getLocalPort();
        }
    }

    private static PortResult portOf(ScanResult result, int port) {
        return result.hosts().getFirst().ports().stream().filter(candidate -> candidate.port() == port)
                .findFirst().orElseThrow(() -> new AssertionError("port " + port + " not listed: "
                        + result.hosts().getFirst().ports()));
    }

    private String passwordHashOf(String username) throws Exception {
        String url = "jdbc:sqlite:" + context.paths().database().toString().replace('\\', '/');
        try (Connection connection = DriverManager.getConnection(url);
             PreparedStatement select = connection.prepareStatement(
                     "SELECT password_hash FROM users WHERE username = ?")) {
            select.setString(1, username);
            try (ResultSet row = select.executeQuery()) {
                assertTrue(row.next());
                String hash = row.getString(1);
                assertNotNull(hash);
                return hash;
            }
        }
    }

    private static List<String> filesUnder(Path folder) throws IOException {
        try (Stream<Path> walk = Files.walk(folder)) {
            return walk.filter(Files::isRegularFile).map(file -> folder.relativize(file).toString()).sorted()
                    .toList();
        }
    }

    private static Set<Long> runningChildren() {
        return ProcessHandle.current().descendants().filter(ProcessHandle::isAlive).map(ProcessHandle::pid)
                .collect(Collectors.toSet());
    }

    /** Waits for a condition that has no event of its own (processes ending). */
    private static boolean within(Duration patience, BooleanSupplier condition) throws InterruptedException {
        Signal never = new Signal();
        long deadline = System.nanoTime() + patience.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            never.await(Duration.ofMillis(50));
        }
        return true;
    }

    /** A flag that can be waited for. */
    private static final class Signal {
        private boolean raised;

        synchronized void raise() {
            raised = true;
            notifyAll();
        }

        synchronized boolean raised() {
            return raised;
        }

        synchronized boolean await(Duration patience) throws InterruptedException {
            long deadline = System.nanoTime() + patience.toNanos();
            while (!raised) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return false;
                }
                TimeUnit.NANOSECONDS.timedWait(this, left);
            }
            return true;
        }
    }

    /** Every event of the bus, and a wait for the first one that matches. */
    private static final class Bus {
        private final List<AppEvent> seen = new ArrayList<>();

        synchronized void add(AppEvent event) {
            seen.add(event);
            notifyAll();
        }

        synchronized <T extends AppEvent> T await(Class<T> type, Predicate<T> wanted) {
            long deadline = System.nanoTime() + PATIENCE.toNanos();
            while (true) {
                for (AppEvent event : seen) {
                    if (type.isInstance(event) && wanted.test(type.cast(event))) {
                        return type.cast(event);
                    }
                }
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    throw new AssertionError("no " + type.getSimpleName() + " arrived; seen: " + seen);
                }
                try {
                    TimeUnit.NANOSECONDS.timedWait(this, left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            }
        }
    }
}
