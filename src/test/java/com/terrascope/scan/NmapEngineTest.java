package com.terrascope.scan;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPhase;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.scan.nmap.FakeNmap;
import com.terrascope.scan.nmap.NmapLocator;
import com.terrascope.scan.nmap.NmapProcess;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanJob;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The nmap engine through the scan service, with a stand-in for nmap.exe that prints recorded
 * output. Everything about the process is real: the argument list, the reader threads, the
 * classification of the end, the ending of the process tree.
 */
class NmapEngineTest {

    private static final Duration PATIENCE = Duration.ofSeconds(30);

    @TempDir
    Path installation;

    private final EventBus events = new EventBus();
    private final List<Events.AppEvent> published = Collections.synchronizedList(new ArrayList<>());
    private final TestWorld world = new TestWorld();
    private final TestSettings settings = new TestSettings();
    private final List<List<String>> commands = Collections.synchronizedList(new ArrayList<>());
    private volatile List<String> fakeArguments = List.of("-", "-", "0", "0");
    private Path nmapExe;
    private ScanModule module;

    {
        events.subscribe(Events.AppEvent.class, published::add);
    }

    @BeforeEach
    void installAFakeNmap() throws Exception {
        nmapExe = Files.createFile(installation.resolve("nmap.exe"));
        Files.createDirectories(installation.resolve("scripts"));
        Files.writeString(installation.resolve("scripts").resolve("script.db"),
                "Entry { filename = \"http-title.nse\", categories = { \"default\", \"discovery\", \"safe\", } }\n");
        Files.writeString(installation.resolve("nmap-services"), "http\t80/tcp\t0.48\nssh\t22/tcp\t0.18\n");
        Files.writeString(installation.resolve("nmap-mac-prefixes"), "D821DA Example Vendor\n");
        settings.update(UserSettings.defaults().toBuilder().nmapPath(nmapExe.toString()).build());
        world.nmapLocator = new NmapLocator(variable -> null, executable -> executable.getFileName().toString()
                .equalsIgnoreCase("nmap.exe") ? Optional.of("Nmap version 7.99 ( https://nmap.org )") : Optional.empty());
        String java = Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
        String classes = Path.of(FakeNmap.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        world.nmapLauncher = (command, parser, sink) -> {
            commands.add(command);
            List<String> fake = new ArrayList<>(List.of(java, "-cp", classes, FakeNmap.class.getName()));
            fake.addAll(fakeArguments);
            return NmapProcess.start(fake, parser, sink);
        };
    }

    @AfterEach
    void closeEverything() {
        if (module != null) {
            module.close();
        }
        events.close();
    }

    private ScanModule module() {
        module = world.module(events, TestAccounts.acknowledged(), settings);
        return module;
    }

    private void nmapWill(String xml, String errors, int exitCode, long pauseMillis) {
        fakeArguments = List.of(xml, errors, String.valueOf(exitCode), String.valueOf(pauseMillis));
    }

    private static ScanRequest request(String targets, String profile, List<String> extra) {
        ScanRequest base = ScanRequest.of(ScanProfile.byId(profile), targets, ScanEngineKind.NMAP, ScanTiming.POLITE);
        return new ScanRequest(base.targets(), base.ports(), base.profileId(), base.engine(), base.discoverHosts(),
                base.scanPorts(), base.detectServices(), base.detectOs(), base.timing(), extra, false);
    }

    /**
     * The Java processes this JVM started that are still alive: the fake nmaps (Windows does not
     * show the command line of another process, so the program has to do).
     */
    private static List<ProcessHandle> fakesAlive() {
        return ProcessHandle.current().descendants()
                .filter(handle -> handle.info().command().orElse("").toLowerCase(java.util.Locale.ROOT)
                        .endsWith("java.exe"))
                .filter(ProcessHandle::isAlive).toList();
    }

    @Test
    void availabilityNamesTheVersion() {
        assertTrue(module().scans().availability(ScanEngineKind.NMAP).available());
        assertEquals("Nmap 7.99", module.scans().availability(ScanEngineKind.NMAP).title());
    }

    @Test
    void aCompletedRunReportsHostsProgressAndWarnings() throws Exception {
        nmapWill("nmap/nmap-sT-sV-v-listeners-localhost.xml", "nmap/privileges/unpriv-PE.stderr.txt", 0, 0);
        RecordingListener listener = new RecordingListener();
        ScanRequest request = request("localhost", ScanProfile.STANDARD, List.of("--open"));
        ScanPlan plan = module().scans().plan(request);
        ScanJob job = module.scans().start(request, listener);
        ScanResult result = listener.awaitFinished(PATIENCE);

        assertEquals(ScanState.COMPLETED, result.state(), String.valueOf(result.error()));
        assertEquals("Nmap 7.99", result.engineVersion());
        assertEquals(plan.commandLine(), commands.getFirst(), "nmap runs exactly the command the plan showed");
        assertEquals(nmapExe.toRealPath().toString(), commands.getFirst().getFirst());
        assertEquals("127.0.0.1/32", commands.getFirst().getLast(), "the name was replaced by its address");
        Host host = result.hosts().getFirst();
        assertEquals("127.0.0.1", host.address());
        assertEquals("nmap", host.engine());
        assertEquals(List.of("localhost"), host.hostnames(), "the typed name and nmap's name are one");
        assertTrue(host.openPortCount() > 5);
        assertEquals(1, result.hostsScanned());
        assertTrue(listener.warnings.contains("Nmap: Warning: Npcap not detected -- using TCP pingscan rather than ICMP"),
                listener.warnings.toString());
        assertTrue(listener.logs.contains("Nmap: Connect Scan started."), listener.logs.toString());
        assertTrue(listener.logs.contains("Nmap: Service scan started."), listener.logs.toString());
        assertEquals(1.0, listener.progress.getLast().fraction());
        List<ScanProgress> progress = List.copyOf(listener.progress);
        for (int i = 1; i < progress.size(); i++) {
            assertTrue(progress.get(i).fraction() >= progress.get(i - 1).fraction());
        }
        assertFalse(listener.contractBroken.get(), listener.problems.toString());
        events.drain(Duration.ofSeconds(5));
        assertTrue(published.stream().anyMatch(e -> e instanceof Events.HostDiscovered found
                && found.jobId().equals(job.id())));
        assertTrue(fakesAlive().isEmpty());
    }

    @Test
    void refusedPrivilegesFailTheJobWithAdvice() throws Exception {
        nmapWill("-", "nmap/privileges/unpriv-sS.stderr.txt", 1, 0);
        RecordingListener listener = new RecordingListener();
        module().scans().start(request("127.0.0.1", ScanProfile.QUICK, List.of("-sS")), listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertEquals(ScanState.FAILED, result.state());
        ScanException problem = listener.failures.getFirst();
        assertEquals(ScanException.Kind.NEEDS_ADMINISTRATOR, problem.kind());
        assertEquals(problem.getMessage(), result.error());
        assertTrue(problem.getMessage().contains("requires root privileges"), problem.getMessage());
        assertTrue(problem.advice().contains("connect scan"), problem.advice());
        assertEquals(List.of("failed", "finished"),
                listener.calls.subList(listener.calls.size() - 2, listener.calls.size()));
    }

    @Test
    void anErrorDocumentWithAPrivilegeMessageIsAPrivilegeFailure() throws Exception {
        nmapWill("nmap/nmap-error-traceroute-unprivileged.xml", "nmap/privileges/unpriv-traceroute.stderr.txt", 1, 0);
        RecordingListener listener = new RecordingListener();
        module().scans().start(request("127.0.0.1", ScanProfile.QUICK, List.of("--traceroute")), listener);
        assertEquals(ScanState.FAILED, listener.awaitFinished(PATIENCE).state());
        assertEquals(ScanException.Kind.NEEDS_ADMINISTRATOR, listener.failures.getFirst().kind());
    }

    @Test
    void aCommandLineNmapRejectsIsAnEngineFailure() throws Exception {
        nmapWill("-", "nmap/privileges/bad-option.stderr.txt", -1, 0);
        RecordingListener listener = new RecordingListener();
        module().scans().start(request("127.0.0.1", ScanProfile.QUICK, List.of()), listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertEquals(ScanState.FAILED, result.state());
        assertEquals(ScanException.Kind.ENGINE_FAILED, listener.failures.getFirst().kind());
        assertTrue(result.error().contains("unrecognized option"), result.error());
    }

    @Test
    void outputThatIsNoResultFailsTheJob() throws Exception {
        nmapWill("garbage", "-", 0, 0);
        RecordingListener listener = new RecordingListener();
        module().scans().start(request("127.0.0.1", ScanProfile.QUICK, List.of()), listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertEquals(ScanState.FAILED, result.state());
        assertEquals(ScanException.Kind.ENGINE_FAILED, listener.failures.getFirst().kind());
    }

    @Test
    void floodedErrorOutputIsBoundedAndClean() throws Exception {
        nmapWill("nmap/nmap-sn-localhost.xml", "flood", 0, 0);
        RecordingListener listener = new RecordingListener();
        module().scans().start(request("127.0.0.1", ScanProfile.PING_SWEEP, List.of()), listener);
        assertEquals(ScanState.COMPLETED, listener.awaitFinished(PATIENCE).state());
        assertTrue(listener.warnings.size() <= 20, listener.warnings.size() + " warnings");
        for (String warning : listener.warnings) {
            assertTrue(warning.length() <= 320, "" + warning.length());
            assertTrue(warning.chars().noneMatch(Character::isISOControl), warning);
        }
    }

    @Test
    void cancellingEndsNmapAndEverythingItStarted() throws Exception {
        nmapWill("nmap/nmap-sT-sV-v-listeners-localhost.xml", "-", 0, 30_000);
        RecordingListener listener = new RecordingListener();
        ScanJob job = module().scans().start(request("127.0.0.1", ScanProfile.STANDARD, List.of()), listener);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (listener.logs.stream().noneMatch(line -> line.contains("Service scan")) && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertFalse(fakesAlive().isEmpty(), "nmap is running and has reported progress");
        Thread.sleep(300);
        assertEquals(ScanPhase.DETECTING_SERVICES, job.progress().phase(), "the phase follows nmap's tasks");
        assertTrue(job.progress().fraction() >= 0.85, String.valueOf(job.progress()));
        long cancelled = System.nanoTime();
        job.cancel();
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertTrue((System.nanoTime() - cancelled) / 1_000_000 < 3_000);
        assertEquals(ScanState.CANCELLED, result.state());
        assertTrue(listener.failures.isEmpty());
        assertTrue(listener.warnings.stream().noneMatch(w -> w.contains("ended before")),
                "a cut-off output after cancel() is normal");
        long gone = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!fakesAlive().isEmpty() && System.nanoTime() < gone) {
            Thread.sleep(20);
        }
        assertTrue(fakesAlive().isEmpty(), "no nmap survives the job");
    }

    @Test
    void aRunThatTakesTooLongIsEnded() throws Exception {
        world.nmapLimit = plan -> Duration.ofSeconds(2);
        nmapWill("nmap/nmap-sT-sV-v-listeners-localhost.xml", "-", 0, 30_000);
        RecordingListener listener = new RecordingListener();
        module().scans().start(request("127.0.0.1", ScanProfile.STANDARD, List.of()), listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertEquals(ScanState.FAILED, result.state());
        assertEquals(ScanException.Kind.ENGINE_FAILED, listener.failures.getFirst().kind());
        assertTrue(result.error().contains("did not finish in time"), result.error());
        assertTrue(fakesAlive().isEmpty());
    }

    @Test
    void nmapThatDisappearedIsUnavailable() throws Exception {
        assertTrue(module().scans().availability(ScanEngineKind.NMAP).available());
        Files.delete(nmapExe);
        ScanException refused = assertThrows(ScanException.class,
                () -> module.scans().start(request("127.0.0.1", ScanProfile.QUICK, List.of()), new RecordingListener()));
        assertEquals(ScanException.Kind.ENGINE_UNAVAILABLE, refused.kind());
        assertTrue(module.scans().running().isEmpty());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (module.scans().availability(ScanEngineKind.NMAP).available() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertFalse(module.scans().availability(ScanEngineKind.NMAP).available(), "nmap was looked for again");
    }

    @Test
    void settingsChangesLeadToANewDetection() throws Exception {
        assertTrue(module().scans().availability(ScanEngineKind.NMAP).available());
        UserSettings elsewhere = settings.current().toBuilder().nmapPath(installation.resolve("gone.exe").toString())
                .build();
        settings.update(elsewhere);
        events.publish(new Events.SettingsChanged(elsewhere));
        events.drain(Duration.ofSeconds(5));
        assertFalse(module.scans().availability(ScanEngineKind.NMAP).available());
        assertEquals("Nmap was not found", module.scans().availability(ScanEngineKind.NMAP).title());
    }

    @Test
    void nmapDataFilesAnswerNamesAndVendors() throws Exception {
        module();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (module.network().vendorOf("D8:21:DA:00:00:01").isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(Optional.of("Example Vendor"), module.network().vendorOf("D8:21:DA:00:00:01"));
        assertEquals(Optional.of("http"),
                module.network().serviceName(80, com.terrascope.model.scan.TransportProtocol.TCP));
        assertEquals(Optional.of("https"),
                module.network().serviceName(443, com.terrascope.model.scan.TransportProtocol.TCP),
                "what nmap's file lacks comes from the built-in table");
    }
}
