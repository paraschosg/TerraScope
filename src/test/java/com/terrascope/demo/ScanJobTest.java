package com.terrascope.demo;

import com.terrascope.core.Events.HostDiscovered;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Events.ScanFinished;
import com.terrascope.core.Events.ScanRecorded;
import com.terrascope.core.Events.ScanStarted;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPhase;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.service.InvalidSpecException;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScanJobTest {

    private final SampleFixture fixture = new SampleFixture(true);

    @AfterEach
    void close() {
        fixture.close();
    }

    /** Remembers every listener call in order. */
    private static final class Calls implements ScanListener {
        final List<String> order = Collections.synchronizedList(new ArrayList<>());
        final List<ScanProgress> progress = Collections.synchronizedList(new ArrayList<>());
        final List<Host> hosts = Collections.synchronizedList(new ArrayList<>());
        final List<ScanResult> finished = Collections.synchronizedList(new ArrayList<>());
        final List<ScanException> failed = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void onProgress(ScanProgress value) {
            order.add("progress");
            progress.add(value);
        }

        @Override
        public void onHost(Host host) {
            order.add("host");
            hosts.add(host);
        }

        @Override
        public void onLog(String line) {
            order.add("log");
        }

        @Override
        public void onWarning(String message) {
            order.add("warning");
        }

        @Override
        public void onFailed(ScanException problem) {
            order.add("failed");
            failed.add(problem);
        }

        @Override
        public void onFinished(ScanResult result) {
            order.add("finished");
            finished.add(result);
        }
    }

    private static ScanRequest standard(String targets) {
        return ScanRequest.of(ScanProfile.byId(ScanProfile.STANDARD), targets, ScanEngineKind.BUILT_IN, ScanTiming.POLITE);
    }

    @Test
    void aScanRunsThroughItsPhasesAndIsRecorded() throws Exception {
        int before = fixture.services.history().scans("", 100, 0).size();
        Calls calls = new Calls();
        ScanJob job = fixture.services.scans().start(standard(SampleNetwork.SUBNET), calls);
        assertTrue(calls.order.isEmpty(), "no listener call before start returns");
        assertEquals(job, fixture.services.scans().running().orElseThrow());

        fixture.run(Duration.ofSeconds(5));
        assertEquals(ScanState.RUNNING, job.state());
        assertTrue(job.progress().fraction() > 0.3 && job.progress().fraction() < 0.7);
        assertFalse(calls.hosts.isEmpty(), "hosts appear while the scan runs");

        fixture.run(Duration.ofSeconds(8));
        assertEquals(ScanState.COMPLETED, job.state());
        ScanResult result = job.result().getNow(null);
        assertEquals(result, calls.finished.getFirst());
        assertEquals(1, calls.finished.size());
        assertEquals("finished", calls.order.getLast());
        assertTrue(result.duration().toMillis() >= 8_000 && result.duration().toMillis() <= 12_100,
                result.duration().toString());
        assertEquals(26, result.hostsUp());
        assertTrue(result.openPorts() > 40);
        assertFalse(result.findings().isEmpty());
        assertTrue(fixture.services.scans().running().isEmpty());

        int ticks = calls.progress.size();
        double seconds = result.duration().toMillis() / 1000.0;
        assertTrue(ticks >= seconds * 8 && ticks <= seconds * 11, ticks + " progress reports in " + seconds + " s");
        for (int i = 1; i < calls.progress.size(); i++) {
            assertTrue(calls.progress.get(i).fraction() >= calls.progress.get(i - 1).fraction(), "never decreases");
        }
        List<ScanPhase> phases = calls.progress.stream().map(ScanProgress::phase).distinct().toList();
        assertEquals(List.of(ScanPhase.PREPARING, ScanPhase.DISCOVERING, ScanPhase.SCANNING_PORTS,
                ScanPhase.DETECTING_SERVICES, ScanPhase.FINISHING), phases);

        Map<String, List<Host>> snapshots = calls.hosts.stream().collect(Collectors.groupingBy(Host::address));
        assertEquals(26, snapshots.size());
        Host nas = snapshots.get(SampleNetwork.NAS).getLast();
        assertTrue(snapshots.get(SampleNetwork.NAS).getFirst().ports().isEmpty(), "discovered first, ports later");
        assertTrue(nas.ports().stream().anyMatch(port -> port.service() != null), "then services");

        assertEquals(1, fixture.events(ScanStarted.class).size());
        assertEquals(26, fixture.events(HostDiscovered.class).size());
        assertEquals(1, fixture.events(ScanFinished.class).size());
        ScanRecorded recorded = fixture.events(ScanRecorded.class).getFirst();
        assertEquals(job.id(), recorded.jobId());
        assertTrue(fixture.events(RecordsChanged.class).stream().anyMatch(changed -> changed.kind() == RecordKind.SCANS));
        assertEquals(before + 1, fixture.services.history().scans("", 100, 0).size());
        ScanRecord record = fixture.services.history().scanByJobId(job.id()).orElseThrow();
        assertEquals(recorded.scanId(), record.id());
        assertTrue(fixture.services.history().previousOf(record.id()).isPresent(), "compares with the last standard scan");
    }

    @Test
    void cancellingKeepsWhatWasFound() throws Exception {
        Calls calls = new Calls();
        ScanJob job = fixture.services.scans().start(standard(SampleNetwork.SUBNET), calls);
        fixture.run(Duration.ofSeconds(1));
        job.cancel();
        fixture.run(Duration.ofMillis(300));
        assertEquals(ScanState.CANCELLED, job.state());
        ScanResult result = job.result().getNow(null);
        assertTrue(result.hostsUp() > 0 && result.hostsUp() < 26, "partial: " + result.hostsUp());
        assertEquals(ScanState.CANCELLED, calls.finished.getFirst().state());
        assertEquals("finished", calls.order.getLast());
        assertTrue(calls.failed.isEmpty());
        assertEquals(1, fixture.events(ScanFinished.class).size());
        job.cancel();
        assertTrue(fixture.services.scans().running().isEmpty());
    }

    @Test
    void theThreeRefusals() throws Exception {
        ScanRequest outside = standard("192.168.1.1, 8.8.8.8");
        ScanException publicTargets = assertThrows(ScanException.class,
                () -> fixture.services.scans().start(outside, null));
        assertEquals(ScanException.Kind.PUBLIC_TARGETS_NOT_CONFIRMED, publicTargets.kind());
        assertTrue(publicTargets.getMessage().contains("8.8.8.8"));

        ScanJob first = fixture.services.scans().start(standard(SampleNetwork.NAS), null);
        ScanException busy = assertThrows(ScanException.class,
                () -> fixture.services.scans().start(standard(SampleNetwork.PI), null));
        assertEquals(ScanException.Kind.ALREADY_RUNNING, busy.kind());
        assertEquals(ScanState.RUNNING, first.state());
        first.cancel();
        fixture.run(Duration.ofMillis(200));

        fixture.services.accounts().register("sam", "Sam Lee", "Correct-Horse-7".toCharArray());
        fixture.services.accounts().signIn("sam", "Correct-Horse-7".toCharArray());
        ScanException notAcknowledged = assertThrows(ScanException.class,
                () -> fixture.services.scans().start(standard(SampleNetwork.NAS), null));
        assertEquals(ScanException.Kind.NOT_ACKNOWLEDGED, notAcknowledged.kind());

        assertThrows(InvalidSpecException.class, () -> fixture.services.scans().start(standard("192.168.1.999"), null));
    }

    @Test
    void confirmedPublicTargetsScanToNothing() throws Exception {
        Calls calls = new Calls();
        ScanJob job = fixture.services.scans().start(standard("scanme.nmap.org").withPublicTargetsConfirmed(), calls);
        fixture.run(Duration.ofSeconds(13));
        ScanResult result = job.result().getNow(null);
        assertEquals(ScanState.COMPLETED, result.state());
        assertEquals(0, result.hostsUp());
        assertEquals(1, result.hostsScanned());
    }

    @Test
    void nmapWithoutRightsFailsBeforeItFinishes() throws Exception {
        Calls calls = new Calls();
        ScanRequest deep = ScanRequest.of(ScanProfile.byId(ScanProfile.DEEP), SampleNetwork.NAS, ScanEngineKind.NMAP,
                ScanTiming.NORMAL);
        ScanJob job = fixture.services.scans().start(deep, calls);
        fixture.run(Duration.ofSeconds(3));
        assertEquals(ScanState.FAILED, job.state());
        assertEquals(List.of("failed", "finished"), calls.order.subList(calls.order.size() - 2, calls.order.size()));
        assertEquals(1, calls.failed.size());
        assertEquals(1, calls.finished.size());
        assertEquals(ScanException.Kind.NEEDS_ADMINISTRATOR, calls.failed.getFirst().kind());
        assertEquals(calls.failed.getFirst().getMessage(), calls.finished.getFirst().error());
        fixture.drain();
        assertEquals(ScanState.FAILED, fixture.services.history().scanByJobId(job.id()).orElseThrow().state());
    }

    @Test
    void signingOutCancelsTheRunningScan() throws Exception {
        ScanJob job = fixture.services.scans().start(standard(SampleNetwork.SUBNET), null);
        fixture.run(Duration.ofSeconds(1));
        fixture.services.accounts().signOut();
        fixture.drain();
        fixture.run(Duration.ofMillis(300));
        assertEquals(ScanState.CANCELLED, job.state());
    }

    @Test
    void aPingSweepReportsHostsWithoutPorts() throws Exception {
        ScanRequest sweep = ScanRequest.of(ScanProfile.byId(ScanProfile.PING_SWEEP), SampleNetwork.SUBNET,
                ScanEngineKind.BUILT_IN, ScanTiming.POLITE);
        ScanJob job = fixture.services.scans().start(sweep, null);
        fixture.run(Duration.ofSeconds(13));
        ScanResult result = job.result().getNow(null);
        assertEquals(26, result.hostsUp());
        assertEquals(0, result.openPorts());
    }
}
