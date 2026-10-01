package com.terrascope.scan;

import com.terrascope.core.EventBus;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.service.InvalidSpecException;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** plan() and the refusals of start(), in a world where nothing is sent unless a test says so. */
class ScanServiceTest {

    private static final Duration PATIENCE = Duration.ofSeconds(30);

    private final EventBus events = new EventBus();
    private final TestWorld world = new TestWorld();
    private final TestAccounts accounts = TestAccounts.acknowledged();
    private final TestSettings settings = new TestSettings();
    private ScanModule module;

    {
        world.names.put("printer.lan", List.of(InetAddress.ofLiteral("192.168.1.50")));
        world.names.put("far.example", List.of(InetAddress.ofLiteral("203.0.113.7")));
        world.names.put("dual.lan", List.of(InetAddress.ofLiteral("fd00::7"), InetAddress.ofLiteral("192.168.1.7"),
                InetAddress.ofLiteral("192.168.1.8")));
    }

    @AfterEach
    void closeEverything() {
        if (module != null) {
            module.close();
        }
        events.close();
    }

    private ScanService scans() {
        if (module == null) {
            module = world.module(events, accounts, settings);
        }
        return module.scans();
    }

    private static ScanRequest builtIn(String targets, String profile, ScanTiming timing) {
        return ScanRequest.of(ScanProfile.byId(profile), targets, ScanEngineKind.BUILT_IN, timing);
    }

    private static ScanRequest withPorts(String targets, String ports) {
        return new ScanRequest(targets, ports, ScanProfile.CUSTOM, ScanEngineKind.BUILT_IN, true, true, false, false,
                ScanTiming.POLITE, List.of(), false);
    }

    private static ScanRequest nmap(String targets, String profile, List<String> extra) {
        ScanRequest base = ScanRequest.of(ScanProfile.byId(profile), targets, ScanEngineKind.NMAP, ScanTiming.POLITE);
        return new ScanRequest(base.targets(), base.ports(), base.profileId(), base.engine(), base.discoverHosts(),
                base.scanPorts(), base.detectServices(), base.detectOs(), base.timing(), extra, false);
    }

    @Test
    void enginesAndProfiles() {
        assertTrue(scans().availability(ScanEngineKind.BUILT_IN).available());
        assertEquals("TerraScope 0.1.0", scans().availability(ScanEngineKind.BUILT_IN).title());
        assertFalse(scans().availability(ScanEngineKind.NMAP).available());
        assertFalse(scans().availability(ScanEngineKind.NMAP).advice().isBlank());
        assertEquals(ScanProfile.builtIn(), scans().profiles());
        assertTrue(scans().running().isEmpty());
    }

    @Test
    void countsAndEstimates() throws Exception {
        ScanPlan quick = scans().plan(builtIn("127.0.0.1", ScanProfile.QUICK, ScanTiming.POLITE));
        assertEquals(1, quick.hostCount());
        assertEquals(100, quick.portCount());
        assertEquals(100, quick.probeCount());
        assertTrue(quick.publicTargets().isEmpty());
        assertTrue(quick.commandLine().isEmpty());
        assertTrue(quick.estimatedDuration().compareTo(Duration.ZERO) > 0);
        assertTrue(quick.warnings().stream().anyMatch(w -> w.contains("ranked by judgement")), quick.warnings().toString());

        ScanPlan polite = scans().plan(builtIn("192.168.1.0/24", ScanProfile.STANDARD, ScanTiming.POLITE));
        ScanPlan normal = scans().plan(builtIn("192.168.1.0/24", ScanProfile.STANDARD, ScanTiming.NORMAL));
        ScanPlan fast = scans().plan(builtIn("192.168.1.0/24", ScanProfile.STANDARD, ScanTiming.FAST));
        assertEquals(254, polite.hostCount());
        assertEquals(1000, polite.portCount());
        assertTrue(polite.estimatedDuration().compareTo(normal.estimatedDuration()) > 0, polite + " / " + normal);
        assertTrue(normal.estimatedDuration().compareTo(fast.estimatedDuration()) > 0, normal + " / " + fast);

        ScanPlan sweep = scans().plan(builtIn("10.0.0.0/22", ScanProfile.PING_SWEEP, ScanTiming.POLITE));
        assertEquals(1022, sweep.hostCount());
        assertEquals(0, sweep.portCount());
        assertEquals(1022, sweep.probeCount());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "8.8.8.8, 10.0.0.1, 100.64.0.1, 169.254.1.1, 127.0.0.1 | 8.8.8.8",
            "fd00::1, ::1, fe80::1, 2001:db8::1                    | 2001:db8::1",
            "172.31.255.250-172.32.0.10                            | 172.32.0.0-172.32.0.10",
            "192.168.1.0/24, !192.168.1.1                          | ",
            "224.0.0.251                                           | 224.0.0.251",
            "far.example, printer.lan                              | far.example (203.0.113.7)"})
    void publicTargets(String targets, String expected) throws Exception {
        ScanPlan plan = scans().plan(builtIn(targets, ScanProfile.PING_SWEEP, ScanTiming.POLITE));
        List<String> wanted = expected == null ? List.of() : List.of(expected);
        assertEquals(wanted, plan.publicTargets());
        assertEquals(!wanted.isEmpty(), plan.needsPublicConfirmation());
    }

    @Test
    void namesAreLookedUpAndShownWithTheirAddress() throws Exception {
        ScanPlan plan = scans().plan(builtIn("printer.lan, dual.lan, 192.168.1.50", ScanProfile.PING_SWEEP,
                ScanTiming.POLITE));
        assertEquals(2, plan.hostCount(), "printer.lan and 192.168.1.50 are one address; dual.lan is IPv4 first");
        assertTrue(plan.warnings().stream().anyMatch(w -> w.startsWith("dual.lan has 2 addresses; 192.168.1.7")),
                plan.warnings().toString());
    }

    @Test
    void localhostThroughTheSystemResolver() throws Exception {
        world.resolver = name -> List.of(InetAddress.getAllByName(name));
        ScanPlan plan = scans().plan(builtIn("localhost", ScanProfile.QUICK, ScanTiming.POLITE));
        assertEquals(1, plan.hostCount());
        assertTrue(plan.publicTargets().isEmpty());
    }

    @Test
    void aNameWithoutAnswerIsAnInvalidTargetAtItsPosition() {
        InvalidSpecException unknown = assertThrows(InvalidSpecException.class,
                () -> scans().plan(builtIn("10.0.0.1, nosuch.lan", ScanProfile.QUICK, ScanTiming.POLITE)));
        assertEquals(InvalidSpecException.Field.TARGETS, unknown.field());
        assertEquals(10, unknown.position());
        assertEquals("nosuch.lan", unknown.token());
        assertFalse(unknown.advice().isBlank());
    }

    @Test
    void aSlowNameServiceCostsAtMostTwoSecondsAndItsLateAnswerIsKept() throws Exception {
        world.resolver = name -> {
            try {
                Thread.sleep(2_600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return List.of(InetAddress.ofLiteral("192.168.1.9"));
        };
        long started = System.nanoTime();
        InvalidSpecException slow = assertThrows(InvalidSpecException.class,
                () -> scans().plan(builtIn("slow.lan", ScanProfile.QUICK, ScanTiming.POLITE)));
        long millis = (System.nanoTime() - started) / 1_000_000;
        assertTrue(millis >= 1_900 && millis < 2_500, millis + " ms");
        assertTrue(slow.getMessage().contains("did not answer"), slow.getMessage());
        Thread.sleep(1_000);
        started = System.nanoTime();
        assertEquals(1, scans().plan(builtIn("slow.lan", ScanProfile.QUICK, ScanTiming.POLITE)).hostCount());
        assertTrue((System.nanoTime() - started) / 1_000_000 < 200, "the remembered answer is used at once");
    }

    @Test
    void exclusionsApplyToWhatNamesStandFor() throws Exception {
        ScanPlan plan = scans().plan(builtIn("printer.lan, 10.0.0.1, !192.168.1.50", ScanProfile.PING_SWEEP,
                ScanTiming.POLITE));
        assertEquals(1, plan.hostCount());
        assertTrue(plan.warnings().stream().anyMatch(w -> w.contains("excluded")), plan.warnings().toString());
        InvalidSpecException nothingLeft = assertThrows(InvalidSpecException.class,
                () -> scans().plan(builtIn("printer.lan !192.168.1.0/24", ScanProfile.PING_SWEEP, ScanTiming.POLITE)));
        assertEquals(InvalidSpecException.Field.TARGETS, nothingLeft.field());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "10.0.0.0/8          | 22        | TARGETS | 0  | 10.0.0.0/8",
            "fe80::1%3           | 22        | TARGETS | 0  | fe80::1%3",
            "10.0.0.1;rm -rf     | 22        | TARGETS | 12 | -rf",
            "-iL                 | 22        | TARGETS | 0  | -iL",
            "                    | 22        | TARGETS | -1 | ",
            "10.0.0.1            | 22,70000  | PORTS   | 3  | 70000",
            "10.0.0.1            | 0         | PORTS   | 0  | 0",
            "10.0.0.1            | 100-1     | PORTS   | 0  | 100-1",
            "10.0.0.1            | 80 -oX x  | PORTS   | 0  | 80 -oX x",
            "10.0.0.1            |           | PORTS   | -1 | "})
    void invalidRequestsNameTheFieldAndThePlace(String targets, String ports, InvalidSpecException.Field field,
                                                int position, String token) {
        InvalidSpecException problem = assertThrows(InvalidSpecException.class,
                () -> scans().plan(withPorts(targets, ports)));
        assertEquals(field, problem.field());
        assertEquals(position, problem.position());
        assertEquals(token, problem.token());
        assertFalse(problem.getMessage().isBlank());
    }

    @Test
    void warningsSayWhatLimitsTheResult() throws Exception {
        ScanRequest deep = builtIn("10.0.0.0/16", ScanProfile.DEEP, ScanTiming.FAST);
        ScanRequest withNmapOptions = new ScanRequest(deep.targets(), deep.ports(), deep.profileId(), deep.engine(),
                true, true, true, true, ScanTiming.FAST, List.of("-sS"), false);
        List<String> warnings = scans().plan(withNmapOptions).warnings();
        assertTrue(warnings.stream().anyMatch(w -> w.contains("65,534 addresses")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("operating system")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("does not use Nmap options")), warnings.toString());
    }

    @Test
    void nmapPlansShowTheCommandEvenWithoutNmap() throws Exception {
        settings.update(UserSettings.defaults().toBuilder().defaultTiming(ScanTiming.FAST).build());
        ScanRequest noTiming = new ScanRequest("printer.lan", "22,80", ScanProfile.CUSTOM, ScanEngineKind.NMAP, true,
                true, false, true, null, List.of("--open"), false);
        ScanPlan plan = scans().plan(noTiming);
        assertEquals("nmap", plan.commandLine().getFirst());
        assertTrue(plan.commandLine().contains("-T4"), "the timing of the settings: " + plan.commandLine());
        assertEquals(List.of("--open", "--", "192.168.1.50/32"),
                plan.commandLine().subList(plan.commandLine().size() - 3, plan.commandLine().size()));
        assertTrue(plan.warnings().stream().anyMatch(w -> w.startsWith("Nmap is not installed")));
        assertTrue(plan.warnings().stream().anyMatch(w -> w.contains("raw network access")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "-oN,x.txt        | 0",
            "-sT,--datadir=x  | 1",
            "--,-oX,-         | 0",
            "@args.txt        | 0",
            "-sT,--scr        | 1",
            "–oX              | 0",
            "-p,1-100         | 0",
            "-T5              | 0"})
    void nmapOptionsOutsideTheAllowListAreInvalid(String options, int index) {
        InvalidSpecException problem = assertThrows(InvalidSpecException.class,
                () -> scans().plan(nmap("127.0.0.1", ScanProfile.QUICK, List.of(options.split(",")))));
        assertEquals(InvalidSpecException.Field.NMAP_ARGUMENTS, problem.field());
        assertEquals(index, problem.position());
        assertEquals(options.split(",")[index], problem.token());
    }

    @Test
    void nmapCannotMixAddressFamilies() {
        InvalidSpecException mixed = assertThrows(InvalidSpecException.class,
                () -> scans().plan(nmap("127.0.0.1, ::1", ScanProfile.QUICK, List.of())));
        assertEquals(InvalidSpecException.Field.TARGETS, mixed.field());
    }

    // Refusals of start()

    @Test
    void scanningNeedsTheAcknowledgement() {
        accounts.signOutQuietly();
        ScanException nobody = assertThrows(ScanException.class,
                () -> scans().start(builtIn("127.0.0.1", ScanProfile.QUICK, ScanTiming.POLITE), new RecordingListener()));
        assertEquals(ScanException.Kind.NOT_ACKNOWLEDGED, nobody.kind());
        accounts.signInAs(false);
        ScanException notYet = assertThrows(ScanException.class,
                () -> scans().start(builtIn("127.0.0.1", ScanProfile.QUICK, ScanTiming.POLITE), new RecordingListener()));
        assertEquals(ScanException.Kind.NOT_ACKNOWLEDGED, notYet.kind());
        assertTrue(scans().running().isEmpty());
    }

    @Test
    void publicTargetsNeedConfirmation() throws Exception {
        ScanRequest request = builtIn("203.0.113.9", ScanProfile.PING_SWEEP, ScanTiming.FAST);
        ScanException refused = assertThrows(ScanException.class, () -> scans().start(request, new RecordingListener()));
        assertEquals(ScanException.Kind.PUBLIC_TARGETS_NOT_CONFIRMED, refused.kind());
        assertTrue(refused.getMessage().contains("203.0.113.9"), refused.getMessage());
        assertTrue(scans().running().isEmpty());

        RecordingListener listener = new RecordingListener();
        scans().start(request.withPublicTargetsConfirmed(), listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertEquals(ScanState.COMPLETED, result.state());
        assertEquals(Host.Status.UNKNOWN, result.hosts().getFirst().status(), "nobody answers in this world");
    }

    @Test
    void theJobScansWhatThePlanLookedUp() throws Exception {
        ScanRequest request = builtIn("printer.lan", ScanProfile.PING_SWEEP, ScanTiming.FAST);
        assertTrue(scans().plan(request).publicTargets().isEmpty());
        world.names.put("printer.lan", List.of(InetAddress.ofLiteral("203.0.113.66")));
        RecordingListener listener = new RecordingListener();
        scans().start(request, listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertEquals("192.168.1.50", result.hosts().getFirst().address());
        assertEquals(List.of("printer.lan"), result.hosts().getFirst().hostnames());
    }

    @Test
    void oneScanAtATime() throws Exception {
        RecordingListener first = new RecordingListener();
        ScanJob running = scans().start(withPortsNoDiscovery("127.0.0.1", "1-65535"), first);
        ScanException refused = assertThrows(ScanException.class,
                () -> scans().start(builtIn("127.0.0.1", ScanProfile.QUICK, ScanTiming.POLITE), new RecordingListener()));
        assertEquals(ScanException.Kind.ALREADY_RUNNING, refused.kind());
        assertEquals(ScanState.RUNNING, running.state());
        assertEquals(running, scans().running().orElseThrow());
        running.cancel();
        assertEquals(ScanState.CANCELLED, first.awaitFinished(PATIENCE).state());
    }

    @Test
    void anUnavailableNmapRefusesToStart() {
        ScanException refused = assertThrows(ScanException.class,
                () -> scans().start(nmap("127.0.0.1", ScanProfile.QUICK, List.of()), new RecordingListener()));
        assertEquals(ScanException.Kind.ENGINE_UNAVAILABLE, refused.kind());
        assertFalse(refused.advice().isBlank());
    }

    @Test
    void invalidRequestsDoNotStart() {
        assertThrows(InvalidSpecException.class, () -> scans().start(withPorts("10.0.0.0/8", "22"), new RecordingListener()));
        assertTrue(scans().running().isEmpty());
    }

    @Test
    void aListenerIsOptional() throws Exception {
        ScanJob job = scans().start(builtIn("10.0.0.1", ScanProfile.PING_SWEEP, ScanTiming.FAST), null);
        ScanResult result = job.result().get(30, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(ScanState.COMPLETED, result.state());
        assertNull(result.error());
    }

    private static ScanRequest withPortsNoDiscovery(String targets, String ports) {
        return new ScanRequest(targets, ports, ScanProfile.CUSTOM, ScanEngineKind.BUILT_IN, false, true, false, false,
                ScanTiming.POLITE, List.of(), false);
    }
}
