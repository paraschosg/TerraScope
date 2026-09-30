package com.terrascope.data;

import com.terrascope.core.Events.AppEvent;
import com.terrascope.core.Events.CaptureSaved;
import com.terrascope.core.Events.CaptureStarted;
import com.terrascope.core.Events.CaptureStopped;
import com.terrascope.core.Events.DeviceFirstSeen;
import com.terrascope.core.Events.HostDiscovered;
import com.terrascope.core.Events.Notified;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Events.ScanFinished;
import com.terrascope.core.Events.ScanRecorded;
import com.terrascope.core.Events.ScanStarted;
import com.terrascope.core.Events.TerminalClosed;
import com.terrascope.core.Events.TerminalCommand;
import com.terrascope.core.Events.TerminalOpened;
import com.terrascope.core.Events.ViewHidden;
import com.terrascope.core.Events.ViewShown;
import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.insights.Period;
import com.terrascope.model.insights.ToolUsage;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.Severity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.terrascope.data.Samples.completed;
import static com.terrascope.data.Samples.host;
import static com.terrascope.data.Samples.quickScanOf;
import static com.terrascope.data.Samples.service;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecorderTest {

    @TempDir
    Path home;

    private TestModule data;
    private MutableClock clock;

    @BeforeEach
    void open() {
        data = TestModule.open(home);
        clock = data.clock();
    }

    @AfterEach
    void close() {
        data.close();
    }

    private ScanResult homeScan(String jobId) {
        return completed(jobId, quickScanOf("192.168.1.0/24"), clock.instant(),
                host("192.168.1.1").mac("aa:bb:cc:00:00:01").vendor("Router Maker").gateway().open(80, 443),
                host("192.168.1.20").named("nas.lan").open(22, service("ssh", "OpenSSH", "9.6")));
    }

    private List<AppEvent> recorderAnnouncements() {
        return data.seen().stream()
                .filter(event -> event instanceof DeviceFirstSeen || event instanceof ScanRecorded
                        || event instanceof RecordsChanged)
                .toList();
    }

    private List<ScanRecord> scansOf(String username) throws Exception {
        data.signIn(username);
        return data.history().scans("", 100, 0);
    }

    // Scans ------------------------------------------------------------------------------------

    @Test
    void aFinishedScanIsStoredWholeAndAnnounced() throws Exception {
        data.registerAndSignIn("alex");
        data.forgetEvents();
        ScanResult result = homeScan("job-1");

        data.scanned(result);

        List<ScanRecord> scans = data.history().scans("", 10, 0);
        assertEquals(1, scans.size());
        ScanRecord record = scans.getFirst();
        assertEquals("job-1", record.jobId());
        assertEquals(result.startedAt(), record.startedAt());
        assertEquals(Samples.SCAN_TIME, record.duration());
        assertEquals("192.168.1.0/24", record.targets());
        assertEquals("Quick", record.profileName());
        assertEquals(ScanState.COMPLETED, record.state());
        assertEquals(2, record.hostsUp());
        assertEquals(3, record.openPorts());
        assertEquals(result, data.history().scan(record.id()).orElseThrow());

        List<AppEvent> announced = recorderAnnouncements();
        assertEquals(7, announced.size(), announced.toString());
        assertTrue(announced.get(0) instanceof DeviceFirstSeen);
        assertTrue(announced.get(1) instanceof DeviceFirstSeen);
        assertEquals(new ScanRecorded("job-1", record.id()), announced.get(2));
        assertEquals(List.of(new RecordsChanged(RecordKind.SCANS), new RecordsChanged(RecordKind.DEVICES),
                new RecordsChanged(RecordKind.ACTIVITY), new RecordsChanged(RecordKind.ACTIVITY)),
                announced.subList(3, 7));
        assertEquals(List.of("192.168.1.1", "192.168.1.20"), data.seen(DeviceFirstSeen.class).stream()
                .map(event -> event.device().address()).toList());
    }

    @Test
    void theScanAndItsNewDevicesAreInTheActivityLog() throws Exception {
        data.registerAndSignIn("alex");
        data.scanned(homeScan("job-1"));
        long scanId = data.history().scans("", 1, 0).getFirst().id();

        List<ActivityEntry> activity = data.insights().recentActivity(10);

        List<ActivityKind> kinds = activity.stream().map(ActivityEntry::kind).toList();
        assertEquals(List.of(ActivityKind.NEW_DEVICE, ActivityKind.SCAN, ActivityKind.SIGNED_IN), kinds);
        ActivityEntry scan = activity.get(1);
        assertEquals("Scanned 192.168.1.0/24", scan.title());
        assertEquals("2 devices up, 3 open ports", scan.detail());
        assertEquals(scanId, scan.referenceId());
        assertEquals("Found 2 new devices", activity.getFirst().title());
    }

    @Test
    void findingsAreStoredWithTheScan() throws Exception {
        data.registerAndSignIn("alex");
        ScanResult result = Samples.finished("job-1", quickScanOf("192.168.1.0/24"), ScanState.COMPLETED,
                clock.instant(), List.of(Samples.finding(Severity.HIGH, "telnet-open", "192.168.1.1", 23),
                        Samples.finding(Severity.LOW, "many-open-ports", "192.168.1.1", null)),
                host("192.168.1.1").open(23));

        data.scanned(result);

        assertEquals(2, data.history().scans("", 1, 0).getFirst().findings());
        assertEquals(2, data.rows("findings", data.userId()));
    }

    @Test
    void aScanThatEndsAfterSignOutBelongsToWhoeverStartedIt() throws Exception {
        data.register("alex");
        data.register("kim");
        data.signIn("alex");
        ScanResult result = homeScan("job-1");
        data.publish(new ScanStarted("job-1", result.request(), result.startedAt()));

        data.accounts().signOut();
        data.publish(new ScanFinished("job-1", result));

        assertEquals(List.of("job-1"), scansOf("alex").stream().map(ScanRecord::jobId).toList());
        assertEquals(List.of(), scansOf("kim"));
    }

    @Test
    void aScanThatEndsWhileSomebodyElseIsSignedInBelongsToWhoeverStartedIt() throws Exception {
        data.register("alex");
        data.register("kim");
        data.signIn("alex");
        ScanResult result = homeScan("job-1");
        data.publish(new ScanStarted("job-1", result.request(), result.startedAt()),
                new HostDiscovered("job-1", result.hosts().getFirst()));
        data.signIn("kim");
        data.change(settings -> settings.recordScans(false).recordDevices(false));

        data.publish(new ScanFinished("job-1", result));

        assertEquals(List.of(), data.history().scans("", 10, 0));
        assertEquals(List.of(), data.inventory().devices(""));
        assertEquals(1, scansOf("alex").size());
        assertEquals(2, data.inventory().devices("").size());
    }

    @Test
    void theStartingAccountsOwnSettingsDecideNotThoseOfWhoeverIsSignedIn() throws Exception {
        data.register("alex");
        data.register("kim");
        data.signIn("alex");
        data.change(settings -> settings.recordScans(false));
        ScanResult result = homeScan("job-1");
        data.publish(new ScanStarted("job-1", result.request(), result.startedAt()));
        data.signIn("kim");

        data.publish(new ScanFinished("job-1", result));

        assertEquals(List.of(), data.history().scans("", 10, 0));
        assertEquals(List.of(), scansOf("alex"));
    }

    @Test
    void aScanStartedWhileNobodyWasSignedInIsNotStored() throws Exception {
        data.register("alex");
        ScanResult result = homeScan("job-1");
        data.publish(new ScanStarted("job-1", result.request(), result.startedAt()));
        data.signIn("alex");

        data.publish(new ScanFinished("job-1", result));

        assertEquals(List.of(), data.history().scans("", 10, 0));
        assertEquals(0, data.number("SELECT COUNT(*) FROM scans"));
        assertEquals(0, data.number("SELECT COUNT(*) FROM devices"));
    }

    @Test
    void aScanFinishedWithoutAnEarlierEventBelongsToWhoIsSignedIn() throws Exception {
        data.registerAndSignIn("alex");
        ScanResult result = homeScan("job-1");

        data.publish(new ScanFinished("job-1", result));

        assertEquals(1, data.history().scans("", 10, 0).size());
    }

    @Test
    void theSameJobFinishingTwiceIsStoredOnce() throws Exception {
        data.register("alex");
        data.register("kim");
        data.signIn("alex");
        ScanResult result = homeScan("job-1");
        data.scanned(result);
        data.signIn("kim");

        data.publish(new ScanFinished("job-1", result));

        assertEquals(List.of(), data.history().scans("", 10, 0));
        assertEquals(1, data.number("SELECT COUNT(*) FROM scans"));
        assertEquals(1, data.number("SELECT COUNT(*) FROM activity WHERE kind = 'SCAN'"));
        assertEquals(2, data.number("SELECT COUNT(*) FROM device_sightings"));
        data.signIn("alex");
        assertTrue(data.inventory().devices("").stream().allMatch(device -> device.timesSeen() == 1));
    }

    @Test
    void cancelledAndFailedScansAreStoredWithWhatTheyFound() throws Exception {
        data.registerAndSignIn("alex");
        data.scanned(Samples.finished("job-1", quickScanOf("10.0.0.0/24"), ScanState.CANCELLED, clock.instant(),
                List.of(), host("10.0.0.5").open(22)));
        data.scanned(Samples.finished("job-2", quickScanOf("10.0.1.0/24"), ScanState.FAILED,
                clock.instant().plusSeconds(60), List.of()));

        List<ScanRecord> scans = data.history().scans("", 10, 0);

        assertEquals(List.of(ScanState.FAILED, ScanState.CANCELLED), scans.stream().map(ScanRecord::state).toList());
        assertEquals("The network is unreachable", data.history().scan(scans.getFirst().id()).orElseThrow().error());
        assertEquals(1, data.inventory().devices("").size());
    }

    @Test
    void scansFinishingAtTheSameTimeAreAllStored() throws Exception {
        data.registerAndSignIn("alex");
        int jobs = 16;
        ExecutorService publishers = Executors.newFixedThreadPool(4);
        CountDownLatch go = new CountDownLatch(1);
        try {
            for (int i = 0; i < jobs; i++) {
                ScanResult result = completed("job-" + i, quickScanOf("10.0." + i + ".0/24"),
                        clock.instant().plusSeconds(i), host("10.0." + i + ".1").open(80));
                publishers.execute(() -> {
                    try {
                        go.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    data.events().publish(new ScanStarted(result.jobId(), result.request(), result.startedAt()));
                    data.events().publish(new ScanFinished(result.jobId(), result));
                });
            }
            go.countDown();
        } finally {
            publishers.shutdown();
            assertTrue(publishers.awaitTermination(10, TimeUnit.SECONDS));
        }
        data.settle();

        assertEquals(jobs, data.history().scans("", 100, 0).size());
        assertEquals(jobs, data.inventory().devices("").size());
        assertEquals(jobs, data.seen(ScanRecorded.class).size());
    }

    // The five switches ------------------------------------------------------------------------

    @Test
    void withoutRecordingScansDevicesAreStillBuiltButNoScanIsKept() throws Exception {
        data.registerAndSignIn("alex");
        data.change(settings -> settings.recordScans(false));
        data.forgetEvents();

        data.scanned(homeScan("job-1"));

        assertEquals(List.of(), data.history().scans("", 10, 0));
        assertEquals(0, data.rows("scans", data.userId()));
        assertEquals(0, data.rows("findings", data.userId()));
        assertEquals(List.of(), data.seen(ScanRecorded.class));
        List<Device> devices = data.inventory().devices("");
        assertEquals(2, devices.size());
        assertEquals(0, data.inventory().sightings(devices.getFirst().id(), 10).getFirst().scanId());
        assertEquals(List.of(RecordKind.DEVICES, RecordKind.ACTIVITY), data.changedKinds());
        assertEquals(List.of(ActivityKind.NEW_DEVICE), data.insights().recentActivity(10).stream()
                .map(ActivityEntry::kind)
                .filter(kind -> kind == ActivityKind.NEW_DEVICE || kind == ActivityKind.SCAN)
                .toList());
    }

    @Test
    void withoutRecordingDevicesTheScanIsKeptWithoutInventory() throws Exception {
        data.registerAndSignIn("alex");
        data.change(settings -> settings.recordDevices(false));
        data.forgetEvents();

        data.scanned(homeScan("job-1"));

        assertEquals(1, data.history().scans("", 10, 0).size());
        assertEquals(0, data.rows("devices", data.userId()));
        assertEquals(0, data.rows("device_sightings", data.userId()));
        assertEquals(List.of(), data.seen(DeviceFirstSeen.class));
        assertEquals(List.of(RecordKind.SCANS, RecordKind.ACTIVITY), data.changedKinds());
    }

    @Test
    void recordingScansCanBeSwitchedBackOn() throws Exception {
        data.registerAndSignIn("alex");
        data.change(settings -> settings.recordScans(false).recordDevices(false));
        data.scanned(homeScan("job-1"));
        data.change(settings -> settings.recordScans(true).recordDevices(true));

        data.scanned(homeScan("job-2"));

        assertEquals(List.of("job-2"), data.history().scans("", 10, 0).stream().map(ScanRecord::jobId).toList());
        assertEquals(2, data.inventory().devices("").size());
    }

    @Test
    void captureSummariesAreStoredOnlyWhenAllowed() throws Exception {
        data.registerAndSignIn("alex");
        data.change(settings -> settings.recordCaptureSummaries(false));
        data.publish(new CaptureStarted("capture-1", "Wi-Fi", null, clock.instant()),
                new CaptureStopped("capture-1", Samples.capture("capture-1", clock.instant(), 10, 1_000)));
        assertEquals(List.of(), data.history().captures(10, 0));
        assertEquals(0, data.rows("captures", data.userId()));

        data.change(settings -> settings.recordCaptureSummaries(true));
        data.forgetEvents();
        CaptureSummary summary = Samples.capture("capture-2", clock.instant(), 10, 1_000);
        data.publish(new CaptureStarted("capture-2", "Wi-Fi", null, clock.instant()),
                new CaptureStopped("capture-2", summary));

        List<CaptureRecord> captures = data.history().captures(10, 0);
        assertEquals(1, captures.size());
        assertEquals(summary, captures.getFirst().summary());
        assertEquals(List.of(RecordKind.CAPTURES, RecordKind.ACTIVITY), data.changedKinds());
        ActivityEntry entry = data.insights().recentActivity(1).getFirst();
        assertEquals(ActivityKind.CAPTURE, entry.kind());
        assertEquals("Captured on Wi-Fi", entry.title());
        assertEquals(captures.getFirst().id(), entry.referenceId());
    }

    @Test
    void theSavedFileIsKeptWhetherItArrivesBeforeOrAfterTheSummary() throws Exception {
        data.registerAndSignIn("alex");
        Path early = home.resolve("early.pcap");
        Path late = home.resolve("late.pcap");

        data.publish(new CaptureStarted("capture-1", "Wi-Fi", null, clock.instant()),
                new CaptureSaved("capture-1", early, 10, clock.instant()),
                new CaptureStopped("capture-1", Samples.capture("capture-1", clock.instant(), 10, 1_000)));
        data.publish(new CaptureStarted("capture-2", "Wi-Fi", null, clock.instant().plusSeconds(1)),
                new CaptureStopped("capture-2", Samples.capture("capture-2", clock.instant().plusSeconds(1), 10,
                        1_000)));
        data.forgetEvents();
        data.publish(new CaptureSaved("capture-2", late, 10, clock.instant()));

        List<CaptureRecord> captures = data.history().captures(10, 0);
        assertEquals(late.toString(), captures.get(0).summary().savedFile());
        assertEquals(early.toString(), captures.get(1).summary().savedFile());
        assertEquals(List.of(RecordKind.CAPTURES), data.changedKinds());
    }

    @Test
    void aSummaryArrivingTwiceIsOneCaptureWithOneLineOfActivity() throws Exception {
        data.registerAndSignIn("alex");
        CaptureSummary summary = Samples.capture("capture-1", clock.instant(), 10, 1_000);
        data.publish(new CaptureStarted("capture-1", "Wi-Fi", null, clock.instant()),
                new CaptureStopped("capture-1", summary),
                new CaptureStopped("capture-1", summary));

        assertEquals(1, data.history().captures(10, 0).size());
        assertEquals(1, data.number("SELECT COUNT(*) FROM activity WHERE kind = 'CAPTURE'"));
    }

    @Test
    void aCaptureThatStopsAfterSignOutBelongsToWhoeverStartedIt() throws Exception {
        data.register("alex");
        data.register("kim");
        data.signIn("alex");
        data.publish(new CaptureStarted("capture-1", "Wi-Fi", null, clock.instant()));
        data.signIn("kim");
        data.publish(new CaptureStopped("capture-1", Samples.capture("capture-1", clock.instant(), 10, 1_000)),
                new CaptureSaved("capture-1", home.resolve("saved.pcap"), 10, clock.instant()));

        assertEquals(List.of(), data.history().captures(10, 0));
        data.signIn("alex");
        List<CaptureRecord> captures = data.history().captures(10, 0);
        assertEquals(1, captures.size());
        assertEquals(home.resolve("saved.pcap").toString(), captures.getFirst().summary().savedFile());
    }

    @Test
    void usageIsStoredOnlyWhenAllowed() throws Exception {
        data.registerAndSignIn("alex");
        data.change(settings -> settings.recordUsage(false));
        Instant at = clock.instant();
        data.publish(new ViewShown("scanner", at),
                new ViewHidden("scanner", at.plusSeconds(90), Duration.ofSeconds(90)),
                new TerminalOpened("terminal-1", at),
                new TerminalCommand("terminal-1", "Get-Date", at.plusSeconds(1)),
                new TerminalClosed("terminal-1", at.plusSeconds(60), 1),
                new Notified("info", "Scan finished", "", at));
        for (String table : List.of("view_usage", "terminal_sessions", "terminal_commands")) {
            assertEquals(0, data.rows(table, data.userId()), table);
        }
        assertEquals(List.of(ActivityKind.SIGNED_IN), data.insights().recentActivity(10).stream()
                .map(ActivityEntry::kind).toList());

        data.change(settings -> settings.recordUsage(true));
        data.publish(new ViewShown("scanner", at),
                new ViewHidden("scanner", at.plusSeconds(90), Duration.ofSeconds(90)),
                new TerminalOpened("terminal-2", at),
                new TerminalCommand("terminal-2", "Get-Date", at.plusSeconds(1)),
                new TerminalClosed("terminal-2", at.plusSeconds(60), 1),
                new Notified("warning", "Nmap was not found", "Install it", at));

        assertEquals(List.of(new ToolUsage("scanner", Duration.ofSeconds(90), 1)),
                data.insights().summary(Period.ALL_TIME).toolUsage());
        assertEquals(1, data.rows("terminal_sessions", data.userId()));
        assertEquals(1, data.number("SELECT command_count FROM terminal_sessions"));
        assertEquals(0, data.rows("terminal_commands", data.userId()));
        List<ActivityKind> kinds = data.insights().recentActivity(10).stream().map(ActivityEntry::kind).toList();
        assertTrue(kinds.contains(ActivityKind.TERMINAL), kinds.toString());
        assertTrue(kinds.contains(ActivityKind.NOTICE), kinds.toString());
        assertTrue(kinds.contains(ActivityKind.SETTINGS), kinds.toString());
    }

    @Test
    void signingInIsNotedOnlyWhenUsageIsRecorded() throws Exception {
        data.registerAndSignIn("alex");
        data.change(settings -> settings.recordUsage(false));
        data.accounts().signOut();
        data.signIn("alex");
        data.settle();

        assertEquals(List.of(ActivityKind.SIGNED_IN), data.insights().recentActivity(10).stream()
                .map(ActivityEntry::kind).toList());
    }

    @Test
    void commandTextIsStoredOnlyWhenSwitchedOn() throws Exception {
        data.registerAndSignIn("alex");
        Instant at = clock.instant();
        data.publish(new TerminalOpened("terminal-1", at),
                new TerminalCommand("terminal-1", "Get-Secret hunter2", at));
        assertEquals(0, data.rows("terminal_commands", data.userId()));
        assertEquals(1, data.number("SELECT command_count FROM terminal_sessions"));
        assertFalse(data.insights().recentActivity(10).stream()
                .anyMatch(entry -> entry.title().contains("hunter2")));

        data.change(settings -> settings.recordTerminalCommands(true));
        data.publish(new TerminalCommand("terminal-1", "Get-ChildItem C:\\", at.plusSeconds(1)));

        assertEquals(List.of("Get-ChildItem C:\\"), data.column("SELECT command_line FROM terminal_commands"));
        ActivityEntry entry = data.insights().recentActivity(1).getFirst();
        assertEquals(ActivityKind.TERMINAL_COMMAND, entry.kind());
        assertEquals("Get-ChildItem C:\\", entry.title());
    }

    @Test
    void aTerminalClosedTwiceIsNotedOnce() throws Exception {
        data.registerAndSignIn("alex");
        Instant at = clock.instant();

        data.publish(new TerminalOpened("terminal-1", at), new TerminalClosed("terminal-1", at.plusSeconds(5), 0),
                new TerminalClosed("terminal-1", at.plusSeconds(9), 3));

        assertEquals(1, data.number("SELECT COUNT(*) FROM activity WHERE kind = 'TERMINAL'"));
        assertEquals(0, data.number("SELECT command_count FROM terminal_sessions"));
    }

    @Test
    void aViewHiddenWithoutBeingShownIsStoredWithTheTimeItReports() throws Exception {
        data.registerAndSignIn("alex");
        Instant hiddenAt = clock.instant();

        data.publish(new ViewHidden("capture", hiddenAt, Duration.ofMinutes(4)),
                new ViewHidden("terminal", hiddenAt, Duration.ofSeconds(-5)));

        assertEquals(List.of(String.valueOf(EpochNanos.of(hiddenAt.minus(Duration.ofMinutes(4)))), "0"),
                data.column("SELECT CASE view_id WHEN 'capture' THEN shown_at ELSE shown_for END FROM view_usage"
                        + " ORDER BY view_id"));
    }

    @Test
    void aViewShownBeforeSignOutCountsForWhoeverWasSignedIn() throws Exception {
        data.register("alex");
        data.register("kim");
        data.signIn("alex");
        Instant at = clock.instant();
        data.publish(new ViewShown("history", at));
        data.signIn("kim");
        data.publish(new ViewHidden("history", at.plusSeconds(30), Duration.ofSeconds(30)),
                new ViewShown("history", at.plusSeconds(31)),
                new ViewHidden("history", at.plusSeconds(40), Duration.ofSeconds(9)));

        assertEquals(List.of(new ToolUsage("history", Duration.ofSeconds(9), 1)),
                data.insights().summary(Period.ALL_TIME).toolUsage());
        data.signIn("alex");
        assertEquals(List.of(new ToolUsage("history", Duration.ofSeconds(30), 1)),
                data.insights().summary(Period.ALL_TIME).toolUsage());
    }

    // Unusual input ----------------------------------------------------------------------------

    @Test
    void eventsWithMissingPartsAreSkippedWithoutHarm() throws Exception {
        data.registerAndSignIn("alex");
        ScanResult withoutRequest = new ScanResult("job-1", null, ScanState.COMPLETED, clock.instant(),
                clock.instant(), List.of(), List.of(), 0, "x", null);

        data.publish(new ScanFinished("job-1", withoutRequest),
                new ScanFinished("job-2", null),
                new CaptureStopped("capture-1", null),
                new CaptureSaved("capture-1", null, 0, clock.instant()),
                new TerminalOpened(null, clock.instant()),
                new TerminalCommand("terminal-1", null, clock.instant()),
                new ViewHidden("scanner", clock.instant(), null));
        data.scanned(homeScan("job-3"));

        assertEquals(List.of("job-3"), data.history().scans("", 10, 0).stream().map(ScanRecord::jobId).toList());
    }

    @Test
    void eventsForADeletedAccountAreDropped() throws Exception {
        data.registerAndSignIn("alex");
        ScanResult result = homeScan("job-1");
        data.publish(new ScanStarted("job-1", result.request(), result.startedAt()));
        data.accounts().deleteAccount(TestModule.password());

        data.publish(new ScanFinished("job-1", result));

        assertEquals(0, data.number("SELECT COUNT(*) FROM scans"));
        assertEquals(0, data.number("SELECT COUNT(*) FROM devices"));
    }

    // Closing ----------------------------------------------------------------------------------

    @Test
    void closingStoresWhatWasPublishedJustBefore() throws Exception {
        data.registerAndSignIn("alex");
        List<ScanResult> results = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            results.add(completed("job-" + i, quickScanOf("10.1." + i + ".0/24"), clock.instant().plusSeconds(i),
                    host("10.1." + i + ".7").open(443)));
        }
        for (ScanResult result : results) {
            data.events().publish(new ScanStarted(result.jobId(), result.request(), result.startedAt()));
            data.events().publish(new ScanFinished(result.jobId(), result));
        }

        data.module().close();
        data.module().close();
        data.close();

        data = TestModule.open(home, clock);
        data.signIn("alex");
        assertEquals(20, data.history().scans("", 100, 0).size());
        assertEquals(20, data.inventory().devices("").size());
    }

    @Test
    void readingAfterCloseSaysTheDatabaseIsClosed() {
        data.close();

        StorageException closed = org.junit.jupiter.api.Assertions.assertThrows(StorageException.class,
                () -> data.accounts().hasAnyAccount());
        assertTrue(closed.getMessage().contains("closed"), closed.getMessage());
        data = TestModule.open(home, clock);
    }

    @Test
    void theDeviceOfAFirstSightingCarriesWhatTheScanSaw() throws Exception {
        data.registerAndSignIn("alex");
        data.scanned(homeScan("job-1"));

        Device router = data.seen(DeviceFirstSeen.class).getFirst().device();

        assertEquals("192.168.1.1", router.address());
        assertEquals("AA:BB:CC:00:00:01", router.mac());
        assertEquals("Router Maker", router.vendor());
        assertNull(router.hostname());
        assertEquals(List.of(80, 443), router.openPorts());
        assertTrue(router.gateway());
        assertTrue(router.online());
        assertTrue(router.recent());
        assertEquals(1, router.timesSeen());
    }
}
