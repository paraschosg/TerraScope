package com.terrascope.scan;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.model.net.Neighbor;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.scan.builtin.Reachability;
import com.terrascope.scan.net.LocalNetworkReader;
import com.terrascope.service.ScanJob;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The built-in engine through the scan service, against listeners started on 127.0.0.1 and, for
 * discovery, against a world of fakes in which nothing is sent.
 */
class BuiltInScanTest {

    private static final Duration PATIENCE = Duration.ofSeconds(60);

    @TempDir
    Path certificates;

    private final EventBus events = new EventBus();
    private final List<Events.AppEvent> published = Collections.synchronizedList(new ArrayList<>());
    private final LoopbackServices services = new LoopbackServices();
    private final TestWorld world = new TestWorld();
    private ScanModule module;

    {
        events.subscribe(Events.AppEvent.class, published::add);
    }

    @AfterEach
    void closeEverything() {
        if (module != null) {
            module.close();
        }
        services.close();
        events.close();
    }

    private ScanModule module() {
        module = world.module(events, TestAccounts.acknowledged(), new TestSettings());
        return module;
    }

    private static ScanRequest request(String targets, String ports, boolean discover, boolean services,
                                       boolean os, ScanTiming timing) {
        return new ScanRequest(targets, ports, ScanProfile.CUSTOM, ScanEngineKind.BUILT_IN, discover,
                !ports.isEmpty(), services, os, timing, List.of(), false);
    }

    private static PortResult port(Host host, int number) {
        return host.ports().stream().filter(port -> port.port() == number).findFirst()
                .orElseThrow(() -> new AssertionError("port " + number + " is not listed: " + host.ports()));
    }

    private List<Events.AppEvent> announcements() {
        events.drain(Duration.ofSeconds(5));
        synchronized (published) {
            return List.copyOf(published);
        }
    }

    @Test
    void fullScanOfLoopbackListeners() throws Exception {
        int ssh = services.banner("SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5\r\n");
        int web = services.http("nginx/1.24.0", "Test page");
        int secure = services.https(LoopbackServices.selfSigned(certificates, false), "Secure page");
        int outdated = services.https(LoopbackServices.selfSigned(certificates, true), "Old page");
        int closing = services.closing();
        int closed = LoopbackServices.closedPort();
        String ports = IntStream.of(ssh, web, secure, outdated, closing, closed).sorted().mapToObj(String::valueOf)
                .collect(Collectors.joining(","));
        RecordingListener listener = new RecordingListener();
        long started = System.nanoTime();

        ScanJob job = module().scans().start(request("127.0.0.1", ports, true, true, true, ScanTiming.POLITE),
                listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        double seconds = (System.nanoTime() - started) / 1e9;

        assertEquals(result, job.result().get(5, TimeUnit.SECONDS));
        assertEquals(ScanState.COMPLETED, result.state(), String.valueOf(result.error()));
        assertEquals("TerraScope 0.1.0", result.engineVersion());
        assertEquals(1, result.hostsScanned());
        assertEquals(1, result.hosts().size());
        Host host = result.hosts().getFirst();
        assertEquals("127.0.0.1", host.address());
        assertEquals(Host.Status.UP, host.status());
        assertEquals("localhost-response", host.statusReason());
        assertEquals("java", host.engine());
        assertFalse(host.gateway());
        assertEquals(6, host.probedPortCount());

        PortResult sshPort = port(host, ssh);
        assertEquals(PortState.OPEN, sshPort.state());
        assertEquals("syn-ack", sshPort.reason());
        assertEquals("ssh", sshPort.service().name());
        assertEquals("OpenSSH", sshPort.service().product());
        assertEquals("http", port(host, web).service().name());
        assertEquals("nginx", port(host, web).service().product());
        assertEquals("https", port(host, secure).service().name());
        assertTrue(port(host, secure).service().tls().selfSigned());
        assertFalse(port(host, secure).service().tls().expired());
        assertTrue(port(host, outdated).service().tls().expired());
        assertEquals(PortState.OPEN, port(host, closing).state());
        assertEquals("unknown", port(host, closing).service().name());
        assertEquals(PortState.CLOSED, port(host, closed).state());
        assertEquals("conn-refused", port(host, closed).reason());
        assertNull(port(host, closed).service());
        assertEquals("Linux/Unix", host.osGuesses().getFirst().family(), "the SSH banner names Ubuntu");
        assertEquals("heuristic", host.osGuesses().getFirst().source());

        List<String> findings = result.findings().stream().map(f -> f.code() + "@" + f.port()).toList();
        assertTrue(findings.contains("tls-expired@" + outdated), findings.toString());
        assertTrue(findings.contains("tls-self-signed@" + secure), findings.toString());
        assertFalse(findings.contains("tls-expired@" + secure), findings.toString());
        assertTrue(result.findings().stream().map(Finding::code).noneMatch(code -> code.equals("tls-handshake-failed")),
                findings.toString());

        assertFalse(listener.contractBroken.get(), listener.problems.toString());
        assertEquals(1, listener.finishedCalls.get());
        assertEquals("finished", listener.calls.getLast());
        assertEquals(host, listener.lastSnapshotOf("127.0.0.1"), "the last snapshot is the host of the result");
        List<ScanProgress> progress = List.copyOf(listener.progress);
        for (int i = 1; i < progress.size(); i++) {
            assertTrue(progress.get(i).fraction() >= progress.get(i - 1).fraction());
        }
        assertTrue(progress.size() <= seconds * 10 + 3, progress.size() + " snapshots in " + seconds + " s");
        assertEquals(1.0, progress.getLast().fraction());
        assertTrue(listener.logs.stream().anyMatch(line -> line.contains("Polite") || line.contains("polite")));

        List<Events.AppEvent> announced = announcements();
        assertTrue(announced.getFirst() instanceof Events.ScanStarted announced0 && announced0.jobId().equals(job.id()));
        assertEquals(1, announced.stream().filter(Events.HostDiscovered.class::isInstance).count());
        assertTrue(announced.getLast() instanceof Events.ScanFinished finished && finished.result().equals(result));
        assertTrue(module.scans().running().isEmpty());
    }

    @Test
    void cancelMidwayEndsSoonAndKeepsWhatWasFound() throws Exception {
        int open = services.closing();
        RecordingListener listener = new RecordingListener();
        ScanJob job = module().scans().start(request("127.0.0.1", "1-65535", false, false, false,
                ScanTiming.POLITE), listener);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (job.progress().probesDone() < 20 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(job.progress().probesDone() >= 20, "the scan got going");
        long cancelled = System.nanoTime();
        job.cancel();
        ScanResult result = listener.awaitFinished(PATIENCE);
        long millis = (System.nanoTime() - cancelled) / 1_000_000;
        assertEquals(ScanState.CANCELLED, result.state());
        assertTrue(millis < 3_000, "ended " + millis + " ms after cancel()");
        assertEquals(1, listener.finishedCalls.get());
        assertTrue(listener.failures.isEmpty());
        assertTrue(result.hosts().getFirst().probedPortCount() < 65_535);
        assertTrue(result.hosts().getFirst().probedPortCount() > 0);
        assertTrue(open > 0);
        assertTrue(announcements().getLast() instanceof Events.ScanFinished);
    }

    @Test
    void signingOutCancelsTheRunningScan() throws Exception {
        RecordingListener listener = new RecordingListener();
        ScanJob job = module().scans().start(request("127.0.0.1", "1-65535", false, false, false,
                ScanTiming.POLITE), listener);
        events.publish(new Events.SignedOut(TestAccounts.acknowledged().current().orElseThrow().user()));
        assertEquals(ScanState.CANCELLED, listener.awaitFinished(PATIENCE).state());
        assertEquals(ScanState.CANCELLED, job.state());
    }

    @Test
    void closingTheModuleCancelsTheRunningScan() throws Exception {
        RecordingListener listener = new RecordingListener();
        module().scans().start(request("127.0.0.1", "1-65535", false, false, false, ScanTiming.POLITE), listener);
        module.close();
        assertEquals(ScanState.CANCELLED, listener.awaitFinished(Duration.ofSeconds(1)).state(),
                "close() waits for the job to end");
        module.close();
    }

    @Test
    void politePaceMatchesItsDocumentedNumber() throws Exception {
        int first = 40_000 + (int) (ProcessHandle.current().pid() % 5_000);
        String ports = first + "-" + (first + 99);
        RecordingListener listener = new RecordingListener();
        module().scans().start(request("127.0.0.1", ports, false, false, false, ScanTiming.POLITE), listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertEquals(ScanState.COMPLETED, result.state());
        assertEquals(100, result.hosts().getFirst().probedPortCount());
        Duration scanning = scanningTime(listener.progress);
        double perSecond = 100 / (scanning.toMillis() / 1000.0);
        assertTrue(perSecond <= 50 * 1.15, "POLITE allows 50 new connections per second to one device, measured "
                + perSecond);
        assertTrue(perSecond >= 50 * 0.5, "and is not needlessly slower: " + perSecond);
    }

    /** From the first to the last progress snapshot of the port scan, which covers the connections. */
    private static Duration scanningTime(List<ScanProgress> progress) {
        List<ScanProgress> scanning = progress.stream()
                .filter(snapshot -> snapshot.phase() == com.terrascope.model.scan.ScanPhase.SCANNING_PORTS)
                .toList();
        ScanProgress firstWithProbes = scanning.stream().filter(s -> s.probesDone() > 0).findFirst().orElseThrow();
        ScanProgress last = scanning.getLast();
        long probes = last.probesDone() - firstWithProbes.probesDone();
        Duration between = last.elapsed().minus(firstWithProbes.elapsed());
        return Duration.ofMillis(between.toMillis() * 100 / Math.max(1, probes));
    }

    @Test
    void discoveryTrustsTheNeighbourTableAndMarksTheGateway() throws Exception {
        List<String> asked = Collections.synchronizedList(new ArrayList<>());
        world.reachability = new Reachability() {
            @Override
            public Optional<Answer> echo(InetAddress address, int timeoutMillis) {
                asked.add("echo " + address.getHostAddress());
                return address.getHostAddress().equals("10.255.255.1")
                        ? Optional.of(new Answer("echo-reply", 900)) : Optional.empty();
            }

            @Override
            public Optional<Answer> tcpPing(InetAddress address, int[] ports, int timeoutMillis) {
                asked.add("tcp " + address.getHostAddress());
                return address.getHostAddress().equals("10.255.255.2")
                        ? Optional.of(new Answer("tcp-response:80", 1200)) : Optional.empty();
            }
        };
        world.neighbors = () -> List.of(
                new Neighbor("10.255.255.1", "D8:21:DA:00:00:01", "REACHABLE", "Ethernet"),
                new Neighbor("10.255.255.3", "64:07:F6:00:00:01", "STALE", "Ethernet"),
                new Neighbor("10.255.255.4", "64:07:F6:00:00:02", "PERMANENT", "Ethernet"),
                new Neighbor("10.255.255.5", "00:00:00:00:00:00", "UNREACHABLE", "Ethernet"),
                new Neighbor("10.9.9.9", "64:07:F6:00:00:03", "REACHABLE", "Ethernet"));
        world.configuration = () -> new LocalNetworkReader.Snapshot(List.of(TestWorld.LOOPBACK_ADAPTER),
                List.of(new LocalNetworkReader.DefaultRoute("10.255.255.1", "10.255.255.6", 25)), List.of());
        world.reverseNames = address -> address.getHostAddress().equals("10.255.255.2") ? "nas.lan" : null;
        world.ttl = (address, timeout) -> OptionalInt.of(64);
        RecordingListener listener = new RecordingListener();

        ScanRequest sweep = ScanRequest.of(ScanProfile.byId(ScanProfile.PING_SWEEP), "10.255.255.0/29",
                ScanEngineKind.BUILT_IN, ScanTiming.FAST);
        module().scans().start(sweep, listener);
        ScanResult result = listener.awaitFinished(PATIENCE);

        assertEquals(ScanState.COMPLETED, result.state());
        assertEquals(6, result.hostsScanned());
        assertEquals(3, result.hostsUp(), result.hosts().toString());
        Map<String, Host> byAddress = result.hosts().stream().collect(Collectors.toMap(Host::address, h -> h));
        Host gateway = byAddress.get("10.255.255.1");
        assertTrue(gateway.gateway());
        assertEquals("neighbor-table", gateway.statusReason(), "the neighbour table is trusted most");
        assertEquals("D8:21:DA:00:00:01", gateway.mac());
        assertEquals(900, gateway.rttMicros(), "the ping still gave the round-trip time");
        Host nas = byAddress.get("10.255.255.2");
        assertEquals("tcp-response:80", nas.statusReason());
        assertEquals(List.of("nas.lan"), nas.hostnames());
        assertFalse(nas.gateway());
        Host quiet = byAddress.get("10.255.255.3");
        assertEquals(Host.Status.UP, quiet.status(), "a device that answers nothing is found through the table");
        assertEquals("neighbor-table", quiet.statusReason());
        assertEquals(Host.Status.UNKNOWN, byAddress.get("10.255.255.4").status(), "a static entry proves nothing");
        assertEquals(Host.Status.UNKNOWN, byAddress.get("10.255.255.5").status());
        assertFalse(byAddress.containsKey("10.9.9.9"), "neighbours outside the targets are not reported");
        assertTrue(result.hosts().stream().allMatch(h -> h.ports().isEmpty()));
        assertTrue(asked.contains("echo 10.255.255.6") && !asked.contains("tcp 10.255.255.1"),
                "a TCP ping only follows a missing echo reply: " + asked);
        assertEquals(3, announcements().stream().filter(Events.HostDiscovered.class::isInstance).count());
        assertTrue(result.findings().isEmpty());
    }

    @Test
    void withoutDiscoveryAPortThatAnswersProvesTheHost() throws Exception {
        int open = services.closing();
        RecordingListener listener = new RecordingListener();
        module().scans().start(request("127.0.0.1", String.valueOf(open), false, false, false, ScanTiming.FAST),
                listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        Host host = result.hosts().getFirst();
        assertEquals(Host.Status.UP, host.status());
        assertEquals("tcp-response:" + open, host.statusReason());
        assertEquals(PortState.OPEN, port(host, open).state());
        assertNull(port(host, open).service(), "no table knows this port, and nobody asked it");
    }

    @Test
    void ipv6LoopbackIsScannedLikeIpv4() throws Exception {
        int closed = LoopbackServices.closedPort();
        RecordingListener listener = new RecordingListener();
        module().scans().start(request("::1", String.valueOf(closed), true, false, false, ScanTiming.FAST), listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        Host host = result.hosts().getFirst();
        assertEquals("::1", host.address());
        assertEquals("ipv6", host.addressType());
        assertEquals(PortState.CLOSED, port(host, closed).state());
    }
}
