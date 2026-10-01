package com.terrascope.demo;

import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.insights.DailyActivity;
import com.terrascope.model.insights.InsightsSummary;
import com.terrascope.model.insights.Period;
import com.terrascope.model.insights.ProtocolShare;
import com.terrascope.model.insights.Totals;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.Severity;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SampleWorldTest {

    private static SampleFixture fixture;
    private static Instant now;

    @BeforeAll
    static void build() {
        fixture = new SampleFixture(true);
        now = fixture.time.now();
    }

    @AfterAll
    static void close() {
        fixture.close();
    }

    @Test
    void networkHasTheAgreedMix() {
        List<Device> devices = fixture.services.inventory().devices("");
        assertEquals(31, devices.size());
        assertEquals(3, devices.stream().filter(Device::recent).count(), "new this week");
        assertEquals(4, devices.stream().filter(device -> !device.online()).count(), "offline");
        assertEquals(1, devices.stream().filter(Device::gateway).count());
        long named = devices.stream().filter(device -> device.hostname() != null).count();
        assertTrue(named >= 18 && named <= 24, "about two thirds have host names: " + named);
        assertTrue(devices.stream().anyMatch(device -> device.vendor() == null && device.mac() != null),
                "randomised MACs without vendor");
        assertTrue(devices.stream().anyMatch(device -> device.address().contains(":")), "an IPv6-only device");
        assertTrue(devices.stream().filter(device -> device.label() != null).count() >= 4, "labels on a few");
        assertTrue(devices.stream().anyMatch(device -> !device.notes().isEmpty()), "notes on a few");
        assertTrue(devices.stream().anyMatch(device -> device.displayName().length() > 30), "long names");
        for (Device device : devices) {
            if (device.recent()) {
                assertTrue(device.firstSeen().isAfter(now.minus(Duration.ofDays(7))));
            }
        }
    }

    @Test
    void historyHasTheAgreedScans() {
        List<ScanRecord> scans = fixture.services.history().scans("", 100, 0);
        long lastMonth = scans.stream().filter(scan -> scan.startedAt().isAfter(now.minus(Duration.ofDays(30)))).count();
        assertTrue(lastMonth >= 12 && lastMonth <= 16, "about 14 scans in 30 days: " + lastMonth);
        assertEquals(1, scans.stream().filter(scan -> scan.state() == ScanState.CANCELLED).count());
        ScanRecord failed = scans.stream().filter(scan -> scan.state() == ScanState.FAILED).findFirst().orElseThrow();
        assertFalse(fixture.services.history().scan(failed.id()).orElseThrow().error().isBlank());
        assertTrue(scans.stream().anyMatch(scan -> scan.engine() == ScanEngineKind.NMAP));
        assertEquals(5, scans.stream().map(ScanRecord::profileName).distinct().count(),
                "Ping sweep, Quick, Standard, Deep and Custom");
        for (int i = 1; i < scans.size(); i++) {
            assertFalse(scans.get(i).startedAt().isAfter(scans.get(i - 1).startedAt()), "newest first");
        }
    }

    @Test
    void everyFindingPointsAtAnExistingHostAndPort() {
        Set<Severity> severities = EnumSet.noneOf(Severity.class);
        for (ScanRecord record : fixture.services.history().scans("", 100, 0)) {
            ScanResult result = fixture.services.history().scan(record.id()).orElseThrow();
            assertEquals(record.findings(), result.findings().size());
            for (Finding finding : result.findings()) {
                severities.add(finding.severity());
                Host host = result.hosts().stream().filter(h -> h.address().equals(finding.hostAddress()))
                        .findFirst().orElseThrow(() -> new AssertionError("no host for " + finding));
                if (finding.port() != null) {
                    assertTrue(host.ports().stream().anyMatch(port -> port.port() == finding.port()),
                            "no port for " + finding);
                }
                assertFalse(finding.advice().isBlank());
            }
        }
        assertEquals(EnumSet.allOf(Severity.class), severities, "findings of every severity");
    }

    @Test
    void tlsDetailsIncludeExpiredSelfSignedAndFine() {
        ScanRecord latest = fixture.services.history().scans("", 1, 0).getFirst();
        List<com.terrascope.model.scan.TlsInfo> certificates = fixture.services.history().scan(latest.id()).orElseThrow()
                .hosts().stream().flatMap(host -> host.ports().stream())
                .filter(port -> port.service() != null && port.service().tls() != null)
                .map(port -> port.service().tls()).toList();
        assertTrue(certificates.stream().anyMatch(com.terrascope.model.scan.TlsInfo::expired));
        assertTrue(certificates.stream().anyMatch(com.terrascope.model.scan.TlsInfo::selfSigned));
        assertTrue(certificates.stream().anyMatch(tls -> !tls.expired() && !tls.selfSigned()));
    }

    @Test
    void comparingPairsShowsChanges() {
        List<ScanRecord> scans = fixture.services.history().scans("", 100, 0);
        ScanRecord latestSubnet = scans.stream()
                .filter(scan -> scan.targets().equals(SampleNetwork.SUBNET) && scan.profileName().equals("Standard"))
                .findFirst().orElseThrow();
        ScanRecord previous = fixture.services.history().previousOf(latestSubnet.id()).orElseThrow();
        ScanDiff diff = fixture.services.history().diff(previous.id(), latestSubnet.id()).orElseThrow();
        assertFalse(diff.newHosts().isEmpty(), "new hosts");
        assertFalse(diff.goneHosts().isEmpty(), "gone hosts");
        assertTrue(diff.portChanges().stream().anyMatch(change -> change.opened()), "newly opened ports");
        assertTrue(diff.portChanges().stream().anyMatch(change -> change.serviceBefore() != null
                && change.serviceAfter() != null && !change.serviceBefore().equals(change.serviceAfter())),
                "changed services");

        ScanRecord nas = scans.stream().filter(scan -> scan.targets().equals(SampleNetwork.NAS)).findFirst().orElseThrow();
        ScanDiff nasDiff = fixture.services.history()
                .diff(fixture.services.history().previousOf(nas.id()).orElseThrow().id(), nas.id()).orElseThrow();
        assertTrue(nasDiff.portChanges().stream().anyMatch(change -> change.closed()), "closed ports");

        ScanRecord cameras = scans.stream().filter(scan -> scan.targets().equals(SampleScans.CAMERAS)).findFirst()
                .orElseThrow();
        ScanDiff cameraDiff = fixture.services.history()
                .diff(fixture.services.history().previousOf(cameras.id()).orElseThrow().id(), cameras.id()).orElseThrow();
        assertTrue(cameraDiff.portChanges().stream().anyMatch(change -> change.port() == 23 && change.opened()));
    }

    @Test
    void capturesAreVariedAndCounted() {
        List<CaptureRecord> captures = fixture.services.history().captures(100, 0);
        assertEquals(9, captures.size());
        assertTrue(captures.stream().anyMatch(record -> !record.summary().live()), "opened files");
        assertTrue(captures.stream().anyMatch(record -> record.summary().savedFile() != null), "a saved file");
        assertTrue(captures.stream().anyMatch(record -> record.summary().stopReason() == CaptureStopReason.LIMIT_REACHED));
        for (CaptureRecord record : captures) {
            CaptureSummary summary = record.summary();
            assertEquals(summary.packets(), summary.packetsByProtocol().values().stream().mapToLong(Long::longValue).sum());
            assertEquals(summary.bytes(), summary.bytesByProtocol().values().stream().mapToLong(Long::longValue).sum());
            assertTrue(summary.topTalkers().size() <= 10 && !summary.topTalkers().isEmpty());
            assertTrue(summary.topConversations().size() <= 10);
            assertFalse(summary.stoppedAt().isBefore(summary.startedAt()));
        }
    }

    @Test
    void dashboardTotalsAddUp() {
        for (Period period : Period.values()) {
            InsightsSummary summary = fixture.services.insights().summary(period);
            Totals totals = summary.totals();
            Instant start = period.length() == null ? Instant.MIN : now.minus(period.length());
            List<ScanRecord> scans = fixture.services.history().scans("", 1000, 0).stream()
                    .filter(scan -> !scan.startedAt().isBefore(start)).toList();
            assertEquals(scans.size(), totals.scans(), period + " scans");
            List<CaptureRecord> captures = fixture.services.history().captures(1000, 0).stream()
                    .filter(record -> !record.summary().startedAt().isBefore(start)).toList();
            assertEquals(captures.size(), totals.captureSessions());
            assertEquals(captures.stream().mapToLong(record -> record.summary().packets()).sum(), totals.packets());
            assertEquals(captures.stream().mapToLong(record -> record.summary().bytes()).sum(), totals.bytes());
            assertEquals(summary.newDevices().size(), totals.newDevices());
            assertEquals(summary.protocolMix().stream().mapToLong(ProtocolShare::packets).sum(), totals.packets());
            int dailyScans = summary.activity().stream().mapToInt(DailyActivity::scans).sum();
            int dailyCaptures = summary.activity().stream().mapToInt(DailyActivity::captures).sum();
            assertEquals(totals.scans(), dailyScans, period + " daily scans");
            assertEquals(totals.captureSessions(), dailyCaptures);
            assertEquals(totals.terminalSessions(), summary.activity().stream().mapToInt(DailyActivity::terminalSessions).sum());
            Set<String> distinct = new HashSet<>();
            for (ScanRecord scan : scans) {
                fixture.services.history().scan(scan.id()).orElseThrow().findings()
                        .forEach(f -> distinct.add(f.code() + "|" + f.hostAddress() + "|" + f.port()));
            }
            assertEquals(distinct.size(), totals.findings(), period + " findings");
            assertTrue(totals.devices() >= totals.newDevices());
            assertFalse(summary.toolUsage().isEmpty());
            assertFalse(summary.topServices().isEmpty());
            assertFalse(summary.topPorts().isEmpty());
        }
        InsightsSummary week = fixture.services.insights().summary(Period.LAST_7_DAYS);
        assertEquals(7, week.activity().size());
        assertEquals(3, week.totals().newDevices());
        assertTrue(week.totals().newlyOpenPorts() > 0);
        assertEquals(30, fixture.services.insights().summary(Period.LAST_30_DAYS).activity().size());
    }

    @Test
    void activityMatchesTheRecords() {
        List<ActivityEntry> activity = fixture.services.insights().recentActivity(10_000);
        Map<ActivityKind, Long> kinds = activity.stream().collect(Collectors.groupingBy(ActivityEntry::kind,
                Collectors.counting()));
        assertEquals(fixture.services.history().scans("", 1000, 0).size(), kinds.get(ActivityKind.SCAN));
        assertEquals(fixture.services.history().captures(1000, 0).size(), kinds.get(ActivityKind.CAPTURE));
        assertEquals(31, kinds.get(ActivityKind.NEW_DEVICE));
        assertEquals(fixture.services.insights().summary(Period.ALL_TIME).totals().terminalSessions(),
                kinds.get(ActivityKind.TERMINAL));
        assertTrue(kinds.containsKey(ActivityKind.SIGNED_IN) && kinds.containsKey(ActivityKind.EXPORT));
        for (int i = 1; i < activity.size(); i++) {
            assertFalse(activity.get(i).at().isAfter(activity.get(i - 1).at()), "newest first");
        }
        for (ActivityEntry entry : activity) {
            if (entry.kind() == ActivityKind.SCAN) {
                assertTrue(fixture.services.history().scan(entry.referenceId()).isPresent());
            }
            if (entry.kind() == ActivityKind.CAPTURE) {
                assertTrue(fixture.services.history().capture(entry.referenceId()).isPresent());
            }
        }
    }

    @Test
    void searchesFindWhatTheyShould() {
        assertFalse(fixture.services.history().scans("jellyfin", 10, 0).isEmpty(), "by service");
        assertFalse(fixture.services.history().scans("fritz.box", 10, 0).isEmpty(), "by host name");
        assertEquals(2, fixture.services.history().scans(SampleScans.CAMERAS, 10, 0).size(), "by targets");
        assertEquals(1, fixture.services.inventory().devices("toner").size(), "by notes");
        assertEquals(1, fixture.services.inventory().devices("synology").size(), "by vendor");
        assertTrue(fixture.services.inventory().deviceOf(SampleNetwork.NAS, null).isPresent());
        Device nas = fixture.services.inventory().deviceByAddress(SampleNetwork.NAS).orElseThrow();
        assertEquals(nas.timesSeen(), fixture.services.inventory().sightings(nas.id(), 100).size());
    }

    @Test
    void worldIsDeterministic() {
        try (SampleFixture other = new SampleFixture(true)) {
            assertEquals(fixture.services.history().scans("", 100, 0).stream().map(ScanRecord::jobId).toList(),
                    other.services.history().scans("", 100, 0).stream().map(ScanRecord::jobId).toList());
            assertEquals(fixture.services.insights().summary(Period.LAST_30_DAYS).totals(),
                    other.services.insights().summary(Period.LAST_30_DAYS).totals());
        }
    }
}
