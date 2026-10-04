package com.terrascope.data;

import com.terrascope.core.Events.CaptureStarted;
import com.terrascope.core.Events.CaptureStopped;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortChange;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.service.HistoryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static com.terrascope.data.Samples.HostBuilder;
import static com.terrascope.data.Samples.host;
import static com.terrascope.data.Samples.quickScanOf;
import static com.terrascope.data.Samples.scanOf;
import static com.terrascope.data.Samples.service;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HistoryTest {

    @TempDir
    Path home;

    private TestModule data;
    private MutableClock clock;
    private HistoryService history;
    private int jobs;

    @BeforeEach
    void open() throws Exception {
        data = TestModule.open(home);
        clock = data.clock();
        history = data.history();
        data.registerAndSignIn("alex");
    }

    @AfterEach
    void close() {
        data.close();
    }

    /** Records a completed scan an hour after the previous one and returns its id. */
    private long scan(ScanRequest request, HostBuilder... hosts) {
        return scan(request, ScanState.COMPLETED, hosts);
    }

    private long scan(ScanRequest request, ScanState state, HostBuilder... hosts) {
        clock.advance(Duration.ofHours(1));
        jobs++;
        String jobId = "job-" + jobs;
        data.scanned(Samples.finished(jobId, request, state, clock.instant(), List.of(), hosts));
        return history.scanByJobId(jobId).orElseThrow().id();
    }

    private static ScanRequest request(String targets, String ports, ScanEngineKind engine, boolean scanPorts) {
        return new ScanRequest(targets, ports, ScanProfile.CUSTOM, engine, true, scanPorts, true, false,
                ScanTiming.POLITE, List.of(), false);
    }

    // Listing ----------------------------------------------------------------------------------

    @Test
    void scansAreListedNewestFirstInPages() {
        long first = scan(quickScanOf("10.0.0.1"));
        long second = scan(quickScanOf("10.0.0.2"));
        long third = scan(quickScanOf("10.0.0.3"));

        assertEquals(List.of(third, second, first), ids(history.scans("", 10, 0)));
        assertEquals(List.of(third, second), ids(history.scans(null, 2, 0)));
        assertEquals(List.of(first), ids(history.scans(" ", 2, 2)));
        assertEquals(List.of(), history.scans("", 0, 0));
        assertEquals(List.of(third, second, first), ids(history.scans("", 10, -5)));
    }

    @Test
    void searchLooksAtTargetsAddressesNamesAndServices() {
        long router = scan(quickScanOf("192.168.1.0/24"), host("192.168.1.1").named("fritz.box").open(80));
        long nas = scan(quickScanOf("nas.lan"), host("192.168.1.20").open(22, service("SSH", "OpenSSH", "9.6")));
        long down = scan(quickScanOf("10.9.9.9"), host("10.9.9.9").down());

        assertEquals(List.of(router), ids(history.scans("FRITZ", 10, 0)));
        assertEquals(List.of(nas), ids(history.scans("ssh", 10, 0)));
        assertEquals(List.of(nas), ids(history.scans("nas.lan", 10, 0)));
        assertEquals(List.of(nas, router), ids(history.scans("192.168.1.", 10, 0)));
        assertEquals(List.of(down), ids(history.scans("10.9.9", 10, 0)));
        assertEquals(List.of(), ids(history.scans("%", 10, 0)));
        assertEquals(List.of(), ids(history.scans("192_168", 10, 0)));
        assertEquals(List.of(), ids(history.scans("'; DROP TABLE scans; --", 10, 0)));
        assertEquals(3, history.scans("", 10, 0).size());
    }

    @Test
    void aScanIsFoundByItsJob() {
        long id = scan(quickScanOf("10.0.0.1"));

        assertEquals(id, history.scanByJobId("job-1").orElseThrow().id());
        assertTrue(history.scanByJobId("job-2").isEmpty());
        assertTrue(history.scanByJobId(null).isEmpty());
        assertTrue(history.scan(id + 1).isEmpty());
    }

    // previousOf -------------------------------------------------------------------------------

    @Nested
    class PreviousOf {

        @Test
        void isTheMostRecentEarlierCompletedScanOfTheSameRequest() {
            long oldest = scan(quickScanOf("192.168.1.0/24"));
            long older = scan(quickScanOf("192.168.1.0/24"));
            long cancelled = scan(quickScanOf("192.168.1.0/24"), ScanState.CANCELLED);
            long failed = scan(quickScanOf("192.168.1.0/24"), ScanState.FAILED);
            long latest = scan(quickScanOf("192.168.1.0/24"));

            assertEquals(older, history.previousOf(latest).orElseThrow().id());
            assertEquals(older, history.previousOf(failed).orElseThrow().id());
            assertEquals(older, history.previousOf(cancelled).orElseThrow().id());
            assertEquals(oldest, history.previousOf(older).orElseThrow().id());
            assertTrue(history.previousOf(oldest).isEmpty());
        }

        @Test
        void specificationsAreTheSameWhenTheirPartsFormTheSameSet() {
            long earlier = scan(request("10.0.0.1, Printer.LAN,10.0.0.0/24", "22,80, 443", ScanEngineKind.BUILT_IN,
                    true));
            long later = scan(request(" printer.lan ,10.0.0.0/24,10.0.0.1,10.0.0.1", "443,80,22,",
                    ScanEngineKind.BUILT_IN, true));

            assertEquals(earlier, history.previousOf(later).orElseThrow().id());
        }

        @Test
        void aDifferentEngineTargetsPortsOrPortScanningIsAnotherRequest() {
            scan(request("10.0.0.0/24", "22,80", ScanEngineKind.NMAP, true));
            scan(request("10.0.0.0/25", "22,80", ScanEngineKind.BUILT_IN, true));
            scan(request("10.0.0.0/24", "22", ScanEngineKind.BUILT_IN, true));
            scan(request("10.0.0.0/24", "22,80", ScanEngineKind.BUILT_IN, false));
            scan(request("10.0.0.0/24, 10.0.1.0/24", "22,80", ScanEngineKind.BUILT_IN, true));
            long latest = scan(request("10.0.0.0/24", "22,80", ScanEngineKind.BUILT_IN, true));

            assertTrue(history.previousOf(latest).isEmpty());
        }

        @Test
        void aLaterScanIsNeverThePreviousOne() {
            long earlier = scan(quickScanOf("10.0.0.0/24"));
            scan(quickScanOf("10.0.0.0/24"));

            assertTrue(history.previousOf(earlier).isEmpty());
        }

        @Test
        void aScanStoredLateStillFindsItsPlaceByStartTime() {
            clock.advance(Duration.ofHours(5));
            data.scanned(Samples.completed("late-news", quickScanOf("10.0.0.0/24"), clock.instant(),
                    host("10.0.0.1")));
            data.scanned(Samples.completed("old-news", quickScanOf("10.0.0.0/24"),
                    clock.instant().minus(Duration.ofHours(2)), host("10.0.0.1")));
            long newer = history.scanByJobId("late-news").orElseThrow().id();
            long older = history.scanByJobId("old-news").orElseThrow().id();

            assertEquals(older, history.previousOf(newer).orElseThrow().id());
            assertTrue(history.previousOf(older).isEmpty());
        }

        @Test
        void unknownScansAndScansOfOtherAccountsHaveNone() throws Exception {
            long mine = scan(quickScanOf("10.0.0.0/24"));
            data.register("kim");
            data.signIn("kim");
            long theirs = scan(quickScanOf("10.0.0.0/24"));

            assertTrue(history.previousOf(theirs).isEmpty());
            assertTrue(history.previousOf(mine).isEmpty());
            assertTrue(history.previousOf(-1).isEmpty());
            data.accounts().signOut();
            assertTrue(history.previousOf(theirs).isEmpty());
        }
    }

    // diff -------------------------------------------------------------------------------------

    @Nested
    class Diff {

        @Test
        void newAndGoneHostsAreUpOnOneSideOnly() {
            long older = scan(quickScanOf("10.0.0.0/24"),
                    host("10.0.0.1"), host("10.0.0.2"), host("10.0.0.3").down(), host("10.0.0.4"));
            long newer = scan(quickScanOf("10.0.0.0/24"),
                    host("10.0.0.1"), host("10.0.0.2").down(), host("10.0.0.3"), host("10.0.0.5"));

            ScanDiff diff = history.diff(older, newer).orElseThrow();

            assertEquals(older, diff.olderScanId());
            assertEquals(newer, diff.newerScanId());
            assertEquals(List.of("10.0.0.3", "10.0.0.5"), addresses(diff.newHosts()));
            assertEquals(List.of("10.0.0.2", "10.0.0.4"), addresses(diff.goneHosts()));
            assertTrue(diff.goneHosts().stream().allMatch(gone -> gone.status() == Host.Status.UP));
            assertEquals(List.of(), diff.portChanges());
        }

        @Test
        void portChangesListChangesOfStateAndServiceOnHostsUpInBoth() {
            long older = scan(scanOf("10.0.0.0/24", "1-1024", ScanEngineKind.BUILT_IN),
                    host("10.0.0.1")
                            .open(22, service("ssh", "OpenSSH", "8.9"))
                            .open(80, service("http", "nginx", "1.24"))
                            .open(443)
                            .port(8080, TransportProtocol.TCP, PortState.FILTERED, null)
                            .port(53, TransportProtocol.UDP, PortState.OPEN, service("domain", null, null)),
                    host("10.0.0.2").open(21));
            long newer = scan(scanOf("10.0.0.0/24", "1-1024", ScanEngineKind.BUILT_IN),
                    host("10.0.0.1")
                            .open(22, service("ssh", "OpenSSH", "9.6"))
                            .open(80, service("http", "nginx", "1.24"))
                            .port(443, TransportProtocol.TCP, PortState.CLOSED, null)
                            .open(8080)
                            .open(3389)
                            .port(53, TransportProtocol.UDP, PortState.OPEN, service("domain", null, null)),
                    host("10.0.0.3").open(23));

            ScanDiff diff = history.diff(older, newer).orElseThrow();

            assertEquals(List.of(
                    new PortChange("10.0.0.1", 22, TransportProtocol.TCP, PortState.OPEN, PortState.OPEN,
                            "OpenSSH 8.9", "OpenSSH 9.6"),
                    new PortChange("10.0.0.1", 443, TransportProtocol.TCP, PortState.OPEN, PortState.CLOSED,
                            null, null),
                    new PortChange("10.0.0.1", 3389, TransportProtocol.TCP, null, PortState.OPEN, null, null),
                    new PortChange("10.0.0.1", 8080, TransportProtocol.TCP, PortState.FILTERED, PortState.OPEN,
                            null, null)),
                    diff.portChanges());
            assertTrue(diff.portChanges().get(1).closed());
            assertTrue(diff.portChanges().get(2).opened());
            assertTrue(diff.portChanges().get(3).opened());
            assertEquals(List.of("10.0.0.3"), addresses(diff.newHosts()));
            assertEquals(List.of("10.0.0.2"), addresses(diff.goneHosts()));
        }

        @Test
        void aPortNoLongerListedHasNoStateAfterwards() {
            long older = scan(quickScanOf("10.0.0.1"), host("10.0.0.1").open(22, 80));
            long newer = scan(quickScanOf("10.0.0.1"), host("10.0.0.1").open(22));

            assertEquals(List.of(new PortChange("10.0.0.1", 80, TransportProtocol.TCP, PortState.OPEN, null, null,
                    null)), history.diff(older, newer).orElseThrow().portChanges());
        }

        @Test
        void portsAreComparedOnlyWhenBothScansAskedForTheSamePorts() {
            long older = scan(scanOf("10.0.0.1", "22,80", ScanEngineKind.BUILT_IN), host("10.0.0.1").open(22, 80));
            long sameSet = scan(scanOf("10.0.0.1", " 80 ,22", ScanEngineKind.BUILT_IN), host("10.0.0.1").open(22));
            long otherPorts = scan(scanOf("10.0.0.1", "1-1024", ScanEngineKind.BUILT_IN), host("10.0.0.1"),
                    host("10.0.0.2"));

            assertEquals(1, history.diff(older, sameSet).orElseThrow().portChanges().size());
            ScanDiff across = history.diff(older, otherPorts).orElseThrow();
            assertEquals(List.of(), across.portChanges());
            assertEquals(List.of("10.0.0.2"), addresses(across.newHosts()));
        }

        @Test
        void aScanComparedWithItselfIsUnchanged() {
            long scan = scan(quickScanOf("10.0.0.0/24"), host("10.0.0.1").open(22), host("10.0.0.2"));

            assertTrue(history.diff(scan, scan).orElseThrow().unchanged());
        }

        @Test
        void hostsAreMatchedByTheirAddressWhateverItsCase() {
            long older = scan(quickScanOf("fe80::/64"), host("FE80::1").open(22));
            long newer = scan(quickScanOf("fe80::/64"), host("fe80::1").open(22, 80));

            ScanDiff diff = history.diff(older, newer).orElseThrow();

            assertEquals(List.of(), diff.newHosts());
            assertEquals(List.of(), diff.goneHosts());
            assertEquals(List.of(new PortChange("fe80::1", 80, TransportProtocol.TCP, null, PortState.OPEN, null,
                    null)), diff.portChanges());
        }

        @Test
        void isEmptyWhenEitherScanIsUnknownToThisAccount() throws Exception {
            long mine = scan(quickScanOf("10.0.0.1"), host("10.0.0.1"));
            data.register("kim");
            data.signIn("kim");
            long theirs = scan(quickScanOf("10.0.0.1"), host("10.0.0.1"));

            assertTrue(history.diff(mine, theirs).isEmpty());
            assertTrue(history.diff(theirs, mine).isEmpty());
            assertTrue(history.diff(theirs, theirs + 100).isEmpty());
            assertTrue(history.diff(theirs, theirs).isPresent());
        }
    }

    // Deleting ---------------------------------------------------------------------------------

    @Test
    void deletingAScanKeepsItsDevicesAndRemovesItsLineOfActivity() {
        long kept = scan(quickScanOf("10.0.0.0/24"), host("10.0.0.1").open(22));
        long deleted = scan(quickScanOf("10.0.0.0/24"), host("10.0.0.1").open(22), host("10.0.0.2"));
        data.forgetEvents();

        history.deleteScan(deleted);

        assertEquals(List.of(kept), ids(history.scans("", 10, 0)));
        assertTrue(history.scan(deleted).isEmpty());
        assertEquals(0, data.number("SELECT COUNT(*) FROM findings WHERE scan_id = ?", deleted));
        assertEquals(0, data.number("SELECT COUNT(*) FROM scan_hosts WHERE scan_id = ?", deleted));
        assertEquals(0, data.number("SELECT COUNT(*) FROM scan_open_ports WHERE scan_id = ?", deleted));
        assertEquals(0, data.number("SELECT COUNT(*) FROM device_sightings WHERE scan_id = ?", deleted));
        assertEquals(2, data.inventory().devices("").size());
        List<ActivityEntry> activity = data.insights().recentActivity(10);
        assertEquals(List.of(kept), activity.stream().filter(entry -> entry.kind() == ActivityKind.SCAN)
                .map(ActivityEntry::referenceId).toList());
        ActivityEntry newDevice = activity.stream().filter(entry -> entry.kind() == ActivityKind.NEW_DEVICE)
                .filter(entry -> entry.title().contains("10.0.0.2")).findFirst().orElseThrow();
        assertNull(newDevice.referenceId());
        data.settle();
        assertEquals(List.of(RecordKind.SCANS, RecordKind.ACTIVITY), data.changedKinds());
    }

    @Test
    void deletingAnUnknownScanChangesNothing() throws Exception {
        long mine = scan(quickScanOf("10.0.0.0/24"));
        data.register("kim");
        data.signIn("kim");
        data.forgetEvents();

        history.deleteScan(mine);
        history.deleteScan(12345);

        assertEquals(1, data.number("SELECT COUNT(*) FROM scans"));
        data.settle();
        assertEquals(List.of(), data.changedKinds());
    }

    @Test
    void capturesAreListedNewestFirstAndCanBeDeleted() {
        for (int i = 1; i <= 3; i++) {
            String session = "capture-" + i;
            data.publish(new CaptureStarted(session, "Wi-Fi", null, clock.instant()),
                    new CaptureStopped(session, Samples.capture(session, clock.instant(), i * 10, i * 1_000)));
            clock.advance(Duration.ofMinutes(5));
        }
        List<CaptureRecord> captures = history.captures(10, 0);
        assertEquals(List.of("capture-3", "capture-2", "capture-1"), captures.stream()
                .map(capture -> capture.summary().sessionId()).toList());
        assertEquals(List.of("capture-2"), history.captures(1, 1).stream()
                .map(capture -> capture.summary().sessionId()).toList());
        CaptureRecord middle = captures.get(1);
        assertEquals(middle, history.capture(middle.id()).orElseThrow());
        data.forgetEvents();

        history.deleteCapture(middle.id());
        history.deleteCapture(middle.id());

        assertTrue(history.capture(middle.id()).isEmpty());
        assertEquals(2, history.captures(10, 0).size());
        assertEquals(2, data.insights().recentActivity(10).stream()
                .filter(entry -> entry.kind() == ActivityKind.CAPTURE).count());
        data.settle();
        assertEquals(List.of(RecordKind.CAPTURES, RecordKind.ACTIVITY), data.changedKinds());
    }

    @Test
    void nothingIsServedWhileNobodyIsSignedIn() {
        long id = scan(quickScanOf("10.0.0.0/24"), host("10.0.0.1"));
        data.publish(new CaptureStarted("capture-1", "Wi-Fi", null, clock.instant()),
                new CaptureStopped("capture-1", Samples.capture("capture-1", clock.instant(), 1, 60)));
        long captureId = history.captures(1, 0).getFirst().id();

        data.accounts().signOut();

        assertEquals(List.of(), history.scans("", 10, 0));
        assertTrue(history.scan(id).isEmpty());
        assertTrue(history.scanByJobId("job-1").isEmpty());
        assertTrue(history.diff(id, id).isEmpty());
        assertEquals(List.of(), history.captures(10, 0));
        assertTrue(history.capture(captureId).isEmpty());
        history.deleteScan(id);
        history.deleteCapture(captureId);
        assertEquals(1, data.number("SELECT COUNT(*) FROM scans"));
        assertEquals(1, data.number("SELECT COUNT(*) FROM captures"));
    }

    @Test
    void scansAndCapturesAreCountedPerAccount() throws Exception {
        assertEquals(0, history.countScans());
        assertEquals(0, history.countCaptures());
        scan(quickScanOf("10.0.0.1"));
        scan(quickScanOf("10.0.0.2"), host("10.0.0.2"));
        data.publish(new CaptureStarted("capture-1", "Wi-Fi", null, clock.instant()),
                new CaptureStopped("capture-1", Samples.capture("capture-1", clock.instant(), 1, 60)));

        assertEquals(2, history.countScans());
        assertEquals(1, history.countCaptures());
        history.deleteScan(history.scans("", 1, 0).getFirst().id());
        assertEquals(1, history.countScans());

        data.accounts().signOut();
        assertEquals(0, history.countScans());
        assertEquals(0, history.countCaptures());

        data.registerAndSignIn("sam");
        assertEquals(0, history.countScans());
        assertEquals(0, history.countCaptures());
    }

    private static List<Long> ids(List<ScanRecord> records) {
        return records.stream().map(ScanRecord::id).toList();
    }

    private static List<String> addresses(List<Host> hosts) {
        return hosts.stream().map(Host::address).toList();
    }
}
