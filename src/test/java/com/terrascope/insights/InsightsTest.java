package com.terrascope.insights;

import com.terrascope.core.Events.CaptureStarted;
import com.terrascope.core.Events.CaptureStopped;
import com.terrascope.core.Events.TerminalClosed;
import com.terrascope.core.Events.TerminalCommand;
import com.terrascope.core.Events.TerminalOpened;
import com.terrascope.core.Events.ViewHidden;
import com.terrascope.core.Events.ViewShown;
import com.terrascope.data.Samples;
import com.terrascope.data.TestModule;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.Talker;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.DailyActivity;
import com.terrascope.model.insights.InsightsSummary;
import com.terrascope.model.insights.NamedCount;
import com.terrascope.model.insights.Period;
import com.terrascope.model.insights.ProtocolShare;
import com.terrascope.model.insights.ToolUsage;
import com.terrascope.model.insights.Totals;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.Severity;
import com.terrascope.service.InsightsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static com.terrascope.data.Samples.finding;
import static com.terrascope.data.Samples.host;
import static com.terrascope.data.Samples.quickScanOf;
import static com.terrascope.data.Samples.service;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Insights on a history built by hand. The clock says Tuesday 2026-09-29, 10:00 in Berlin, so
 * "last 7 days" runs from Wednesday 2026-09-23 00:00 Berlin (2026-09-22T22:00Z).
 */
class InsightsTest {

    private static final String ROUTER_MAC = "00:11:22:33:44:01";
    private static final Instant OLD = Instant.parse("2026-09-10T10:00:00Z");

    @TempDir
    Path home;

    private TestModule data;
    private InsightsService insights;

    @BeforeEach
    void open() throws Exception {
        data = TestModule.open(home);
        insights = data.insights();
        data.registerAndSignIn("alex");
        buildHistory();
    }

    @AfterEach
    void close() {
        data.close();
    }

    private void buildHistory() {
        data.scanned(Samples.finished("s0", quickScanOf("192.168.1.0/24"), ScanState.COMPLETED, OLD,
                List.of(finding(Severity.MEDIUM, "ftp-open", "192.168.1.10", 21)),
                host("192.168.1.1").mac(ROUTER_MAC).open(80),
                host("192.168.1.10").open(22).open(21)));
        data.scanned(Samples.finished("s1", quickScanOf("192.168.1.0/24"), ScanState.COMPLETED,
                Instant.parse("2026-09-24T09:00:00Z"),
                List.of(finding(Severity.HIGH, "telnet-open", "192.168.1.30", 23),
                        finding(Severity.LOW, "many-open-ports", "192.168.1.1", null)),
                host("192.168.1.1").mac(ROUTER_MAC).open(80).open(443, service("https", null, null)),
                host("192.168.1.10").open(22, service("ssh", null, null)),
                host("192.168.1.30").open(22, service("ssh", null, null)).open(23, service("telnet", null, null))));
        data.scanned(Samples.finished("s2", quickScanOf("192.168.1.0/24"), ScanState.COMPLETED,
                Instant.parse("2026-09-27T12:00:00Z"),
                List.of(finding(Severity.HIGH, "telnet-open", "192.168.1.30", 23),
                        finding(Severity.MEDIUM, "tls-self-signed", "192.168.1.1", 443)),
                host("192.168.1.1").mac(ROUTER_MAC).open(443, service("https", null, null)),
                host("192.168.1.30").open(22, service("ssh", null, null)).open(23, service("telnet", null, null))));

        capture("c-edge", Instant.parse("2026-09-22T21:59:59Z"), Map.of(ProtocolKind.UDP, 7L),
                Map.of(ProtocolKind.UDP, 700L), List.of(new Talker("10.0.0.9", 7, 700)));
        capture("c1", Instant.parse("2026-09-25T08:00:00Z"),
                Map.of(ProtocolKind.TLS, 100L, ProtocolKind.DNS, 20L, ProtocolKind.ARP, 5L),
                Map.of(ProtocolKind.TLS, 100_000L, ProtocolKind.DNS, 2_000L, ProtocolKind.ARP, 300L),
                List.of(new Talker("192.168.1.10", 80, 50_000), new Talker("192.168.1.1", 60, 40_000)));
        capture("c2", Instant.parse("2026-09-29T07:00:00Z"),
                Map.of(ProtocolKind.TCP, 10L, ProtocolKind.QUIC, 30L),
                Map.of(ProtocolKind.TCP, 1_000L, ProtocolKind.QUIC, 30_000L),
                List.of(new Talker("192.168.1.1", 30, 20_000), new Talker("8.8.8.8", 10, 5_000)));

        terminal("t0", OLD, 5);
        terminal("t1", Instant.parse("2026-09-28T09:00:00Z"), 2);

        Instant viewed = Instant.parse("2026-09-28T10:00:00Z");
        data.publish(new ViewShown("scanner", viewed.minusSeconds(120)),
                new ViewHidden("scanner", viewed, Duration.ofSeconds(120)),
                new ViewHidden("capture", viewed.plusSeconds(100), Duration.ofSeconds(60)),
                new ViewHidden("capture", viewed.plusSeconds(200), Duration.ofSeconds(60)),
                new ViewHidden("terminal", OLD, Duration.ofHours(1)));
    }

    private void capture(String sessionId, Instant startedAt, Map<ProtocolKind, Long> packets,
                         Map<ProtocolKind, Long> bytes, List<Talker> talkers) {
        CaptureSummary summary = Samples.capture(sessionId, startedAt, packets, bytes, talkers);
        data.publish(new CaptureStarted(sessionId, "Wi-Fi", null, startedAt), new CaptureStopped(sessionId, summary));
    }

    private void terminal(String terminalId, Instant openedAt, int commands) {
        data.publish(new TerminalOpened(terminalId, openedAt));
        for (int i = 0; i < commands; i++) {
            data.publish(new TerminalCommand(terminalId, "Get-Date", openedAt.plusSeconds(i + 1)));
        }
        data.publish(new TerminalClosed(terminalId, openedAt.plusSeconds(60), commands));
    }

    @Test
    void theTotalsOfTheLastSevenDaysAreThoseOfTheirDefinitions() {
        Totals totals = insights.summary(Period.LAST_7_DAYS).totals();

        assertEquals(new Totals(
                        2,          // s1 and s2
                        3,          // router, .10 (seen by s1) and .30
                        1,          // .30
                        4,          // router 443, .10 22, .30 22 and 23
                        1,          // 443 on the router, which only had 80 open before
                        3,          // telnet .30:23, many ports .1, self-signed .1:443
                        2,          // c1 and c2; c-edge started 23:59:59 on the 22nd in Berlin
                        165,
                        133_300,
                        1,          // t1
                        2),
                totals);
    }

    @Test
    void activityHasOneEntryPerDayInTheClocksTimeZone() {
        List<DailyActivity> activity = insights.summary(Period.LAST_7_DAYS).activity();

        LocalDate first = LocalDate.of(2026, 9, 23);
        assertEquals(7, activity.size());
        for (int i = 0; i < 7; i++) {
            assertEquals(first.plusDays(i), activity.get(i).day());
        }
        assertEquals(List.of(0, 1, 1, 0, 1, 1, 1), activity.stream().map(DailyActivity::total).toList());
        assertEquals(List.of(0, 1, 0, 0, 1, 0, 0), activity.stream().map(DailyActivity::scans).toList());
        assertEquals(List.of(0, 0, 1, 0, 0, 0, 1), activity.stream().map(DailyActivity::captures).toList());
        assertEquals(List.of(0, 0, 0, 0, 0, 1, 0), activity.stream().map(DailyActivity::terminalSessions).toList());
    }

    @Test
    void trafficIsAddedUpByProtocolFamilyAndByTalker() {
        InsightsSummary summary = insights.summary(Period.LAST_7_DAYS);

        assertEquals(List.of(
                        new ProtocolShare(ProtocolFamily.SECURE, 130, 130_000),
                        new ProtocolShare(ProtocolFamily.NAMES, 20, 2_000),
                        new ProtocolShare(ProtocolFamily.TCP, 10, 1_000),
                        new ProtocolShare(ProtocolFamily.LINK, 5, 300)),
                summary.protocolMix());
        assertEquals(List.of(new NamedCount("192.168.1.1", 60_000), new NamedCount("192.168.1.10", 50_000),
                new NamedCount("8.8.8.8", 5_000)), summary.topTalkers());
    }

    @Test
    void servicesAndPortsAreCountedByDevices() {
        InsightsSummary summary = insights.summary(Period.LAST_7_DAYS);

        assertEquals(List.of(new NamedCount("ssh", 2), new NamedCount("https", 1), new NamedCount("telnet", 1)),
                summary.topServices());
        assertEquals(List.of(new NamedCount("22/tcp", 2), new NamedCount("23/tcp", 1), new NamedCount("80/tcp", 1),
                new NamedCount("443/tcp", 1)), summary.topPorts());
    }

    @Test
    void newDevicesFindingsAndToolUsageOfThePeriod() {
        InsightsSummary summary = insights.summary(Period.LAST_7_DAYS);

        assertEquals(List.of("192.168.1.30"), summary.newDevices().stream().map(Device::address).toList());
        assertEquals(List.of("telnet-open", "tls-self-signed", "many-open-ports"),
                summary.recentFindings().stream().map(Finding::code).toList());
        assertEquals(List.of(new ToolUsage("capture", Duration.ofSeconds(120), 2),
                new ToolUsage("scanner", Duration.ofSeconds(120), 1)), summary.toolUsage());
        assertEquals(Period.LAST_7_DAYS, summary.period());
    }

    @Test
    void allTimeStartsWithTheFirstRecordedDay() {
        InsightsSummary summary = insights.summary(Period.ALL_TIME);

        Totals totals = summary.totals();
        assertEquals(3, totals.scans());
        assertEquals(3, totals.devices());
        assertEquals(3, totals.newDevices());
        assertEquals(0, totals.newlyOpenPorts());
        assertEquals(4, totals.findings());
        assertEquals(3, totals.captureSessions());
        assertEquals(172, totals.packets());
        assertEquals(2, totals.terminalSessions());
        assertEquals(7, totals.terminalCommands());
        assertEquals(LocalDate.of(2026, 9, 10), summary.activity().getFirst().day());
        assertEquals(LocalDate.of(2026, 9, 29), summary.activity().getLast().day());
        assertEquals(20, summary.activity().size());
        assertEquals(totals.scans(), summary.activity().stream().mapToInt(DailyActivity::scans).sum());
        assertEquals(totals.captureSessions(), summary.activity().stream().mapToInt(DailyActivity::captures).sum());
        assertEquals(new ToolUsage("terminal", Duration.ofHours(1), 1), summary.toolUsage().getFirst());
    }

    @Test
    void theLastThirtyDaysIncludeTheOldScan() {
        InsightsSummary summary = insights.summary(Period.LAST_30_DAYS);

        assertEquals(30, summary.activity().size());
        assertEquals(LocalDate.of(2026, 8, 31), summary.activity().getFirst().day());
        assertEquals(3, summary.totals().scans());
        assertEquals(3, summary.totals().newDevices());
        assertEquals(0, summary.totals().newlyOpenPorts());
    }

    @Test
    void anAccountWithoutRecordsHasEmptyInsightsWithEveryDay() throws Exception {
        data.register("kim");
        data.signIn("kim");

        InsightsSummary week = insights.summary(Period.LAST_7_DAYS);
        assertEquals(Totals.none(), week.totals());
        assertEquals(7, week.activity().size());
        assertEquals(0, week.activity().stream().mapToInt(DailyActivity::total).sum());
        assertEquals(List.of(), week.protocolMix());
        assertEquals(List.of(), insights.summary(Period.ALL_TIME).activity());
    }

    @Test
    void nothingIsServedWhileNobodyIsSignedIn() {
        data.accounts().signOut();

        assertEquals(InsightsSummary.empty(Period.LAST_7_DAYS), insights.summary(Period.LAST_7_DAYS));
        assertEquals(List.<ActivityEntry>of(), insights.recentActivity(10));
    }

    @Test
    void recentActivityIsNewestFirstAndLimited() {
        List<ActivityEntry> recent = insights.recentActivity(3);

        assertEquals(3, recent.size());
        for (int i = 1; i < recent.size(); i++) {
            assertEquals(true, !recent.get(i).at().isAfter(recent.get(i - 1).at()));
        }
        assertEquals(List.of(), insights.recentActivity(0));
    }
}
