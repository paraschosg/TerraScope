package com.terrascope.ui.scan;

import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.PortChange;
import com.terrascope.model.scan.PortGroup;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPhase;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.Severity;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.ui.kit.Formats;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The screen's pure logic: words, the session model, ordering, export and the form's ranges. */
class ScanModelTest {

    private static final Instant T0 = Instant.parse("2026-09-30T08:41:00Z");
    private static final String S = Formats.THIN;

    static Host host(String address, int... openPorts) {
        List<PortResult> ports = java.util.Arrays.stream(openPorts).mapToObj(p -> new PortResult(p, TransportProtocol.TCP,
                PortState.OPEN, "syn-ack", 100, ServiceInfo.fromTable("svc" + p))).toList();
        return new Host(address, "ipv4", null, null, List.of(), Host.Status.UP, "arp-response", 1800, ports,
                List.of(new PortGroup(TransportProtocol.TCP, PortState.CLOSED, 990, "conn-refused")), List.of(),
                false, "java", T0);
    }

    static ScanRequest standard(String targets) {
        return ScanRequest.of(ScanProfile.byId(ScanProfile.STANDARD), targets, ScanEngineKind.BUILT_IN, ScanTiming.POLITE);
    }

    static ScanResult result(ScanRequest request, ScanState state, List<Host> hosts, List<Finding> findings) {
        return new ScanResult("job-1", request, state, T0, T0.plusSeconds(12), hosts, findings, 254, "TerraScope 0.1.0",
                state == ScanState.FAILED ? "It broke." : null);
    }

    // Words ----------------------------------------------------------------------------------------

    @Test
    void planSentenceStatesSettingsAndAnHonestDuration() {
        ScanRequest request = standard("192.168.1.0/24");
        ScanPlan plan = new ScanPlan(254, 1000, List.of(), Duration.ofSeconds(150), List.of(), List.of());
        assertEquals("Standard checks the 1" + S + "000 most common ports on each device that answers among 254 "
                        + "addresses, and identifies what runs on them. Up to about 3" + S + "min.",
                ScanWords.planSentence(ScanProfile.byId(ScanProfile.STANDARD), request, plan));

        ScanRequest sweep = ScanRequest.of(ScanProfile.byId(ScanProfile.PING_SWEEP), "10.0.0.0/30", ScanEngineKind.BUILT_IN,
                ScanTiming.POLITE);
        assertEquals("Ping sweep looks for devices that answer among 4 addresses. No ports are scanned. Less than a minute.",
                ScanWords.planSentence(ScanProfile.byId(ScanProfile.PING_SWEEP), sweep,
                        new ScanPlan(4, 0, List.of(), Duration.ofSeconds(3), List.of(), List.of())));

        ScanRequest deep = ScanRequest.of(ScanProfile.byId(ScanProfile.DEEP), "192.168.1.42", ScanEngineKind.BUILT_IN,
                ScanTiming.POLITE);
        assertEquals("Deep checks every port on one address, identifies what runs on them and guesses the operating "
                        + "system. How long it takes cannot be estimated.",
                ScanWords.planSentence(ScanProfile.byId(ScanProfile.DEEP), deep,
                        new ScanPlan(1, 65_535, List.of(), null, List.of(), List.of())));

        ScanRequest custom = new ScanRequest("10.0.0.1-8", "22,80,443", ScanProfile.CUSTOM, ScanEngineKind.NMAP, false,
                true, false, false, ScanTiming.FAST, List.of(), false);
        assertTrue(ScanWords.planSentence(ScanProfile.byId(ScanProfile.CUSTOM), custom,
                        new ScanPlan(8, 3, List.of(), Duration.ofSeconds(20), List.of(), List.of()))
                .startsWith("This scan checks 3 ports on every one of 8 addresses, without looking for devices first."));
    }

    @Test
    void publicConfirmationNamesTheTargets() {
        assertEquals("Scan 203.0.113.10", ScanWords.publicConfirmLabel(List.of("203.0.113.10")));
        assertEquals("203.0.113.10 is on the public internet, not on your local network. Continue only if this address "
                + "is yours or you have permission to test it.", ScanWords.publicConfirmText(List.of("203.0.113.10")));
        List<String> many = List.of("1.1.1.1", "2.2.2.2", "3.3.3.3", "4.4.4.4", "5.5.5.5", "6.6.6.6", "7.7.7.7");
        assertEquals("Scan 7 public addresses", ScanWords.publicConfirmLabel(many));
        assertTrue(ScanWords.publicConfirmText(many).startsWith("1.1.1.1, 2.2.2.2, 3.3.3.3, 4.4.4.4, 5.5.5.5 and 2 more are"));
    }

    @Test
    void progressReadsLikeTheWireframe() {
        ScanProgress discovering = new ScanProgress(ScanPhase.DISCOVERING, 0.4, 142, 254, 6, 254, 0,
                Duration.ofSeconds(4), Duration.ofSeconds(8), "");
        assertEquals("142 of 254 addresses", ScanWords.progressCount(discovering));
        assertEquals("Finding hosts · 6 up · 8" + S + "s left", ScanWords.progressDetail(discovering));
        ScanProgress nmap = new ScanProgress(ScanPhase.SCANNING_PORTS, 0.46, 0, 0, 3, 254, 2, Duration.ZERO,
                Duration.ofMinutes(3), "");
        assertEquals("46" + S + "% done", ScanWords.progressCount(nmap));
        assertTrue(ScanWords.progressDetail(nmap).endsWith("about 3" + S + "min left"));
        assertEquals("Preparing", ScanWords.progressCount(ScanProgress.starting()));
    }

    @Test
    void outcomeAndHostWords() {
        ScanResult done = result(standard("192.168.1.0/24"), ScanState.COMPLETED, List.of(host("192.168.1.1", 22, 80)),
                List.of());
        assertEquals("Done", ScanWords.outcomeWord(done));
        assertEquals("1 of 254 up", ScanWords.outcomeCount(done));
        assertEquals("2 open ports · 12" + S + "s · TerraScope 0.1.0", ScanWords.outcomeDetail(done));
        assertEquals("Stopped", ScanWords.outcomeWord(result(done.request(), ScanState.CANCELLED, List.of(), List.of())));
        assertEquals("2 open", ScanWords.openPortsShort(host("192.168.1.1", 22, 80)));
        assertEquals("none open", ScanWords.openPortsShort(host("192.168.1.1")));
        assertEquals("Up, answered ARP · 1.8" + S + "ms", ScanWords.statusLine(host("192.168.1.1")));
        assertEquals("answered on port 445", ScanWords.reasonWords("tcp-response:445"));
        assertEquals("990 tcp closed (conn-refused)", ScanWords.groupWords(host("10.0.0.1").otherPorts().getFirst()));
        assertEquals("Windows 11 · 72" + S + "% confidence, from nmap",
                ScanWords.osLine(new OsGuess("Windows", "Windows 11", 72, "nmap", List.of())));
        assertEquals("Test-NetConnection 10.0.0.1 -Port 22", ScanWords.terminalCommand(host("10.0.0.1", 22)));
        assertEquals("Test-NetConnection 10.0.0.1", ScanWords.terminalCommand(host("10.0.0.1")));
        assertEquals("6 devices, 2 new", ScanWords.devicesHeading(6, 2));
    }

    @Test
    void changeWordsSayWhatMoved() {
        PortChange opened = new PortChange("h", 22, TransportProtocol.TCP, PortState.CLOSED, PortState.OPEN, null, "ssh");
        assertEquals("Added", ScanWords.changeKind(opened));
        assertEquals("closed → open · ssh", ScanWords.changeWords(opened));
        PortChange closed = new PortChange("h", 23, TransportProtocol.TCP, PortState.OPEN, null, "telnet", null);
        assertEquals("Removed", ScanWords.changeKind(closed));
        PortChange upgraded = new PortChange("h", 80, TransportProtocol.TCP, PortState.OPEN, PortState.OPEN,
                "nginx 1.24", "nginx 1.26");
        assertEquals("Changed", ScanWords.changeKind(upgraded));
        assertEquals("open · nginx 1.24 → nginx 1.26", ScanWords.changeWords(upgraded));
    }

    @Test
    void serviceWords() {
        ServiceInfo ssh = new ServiceInfo("ssh", "OpenSSH", "9.6p1", "protocol 2.0", "SSH-2.0-OpenSSH_9.6", 10, "banner",
                null, Map.of());
        assertEquals("OpenSSH 9.6p1 (protocol 2.0)", ScanWords.productLine(ssh));
        assertEquals("Identified from its banner · confidence 10 of 10", ScanWords.methodWords(ssh));
        assertEquals("", ScanWords.productLine(null));
        assertEquals(com.terrascope.ui.kit.Chip.Variant.DANGER, ScanWords.severityVariant(Severity.HIGH));
    }

    // Order and session ----------------------------------------------------------------------------

    @Test
    void addressesSortNumericallyThenIpv6ThenNames() {
        List<String> sorted = new java.util.ArrayList<>(List.of("printer.lan", "fe80::1", "192.168.1.100",
                "192.168.1.20", "10.0.0.1", "::1"));
        sorted.sort(AddressOrder.INSTANCE);
        assertEquals(List.of("10.0.0.1", "192.168.1.20", "192.168.1.100", "::1", "fe80::1", "printer.lan"), sorted);
        assertEquals(-1, AddressOrder.ipv4("192.168.1.300"));
    }

    @Test
    void sessionReplacesSnapshotsByAddressAndTheResultWins() {
        ScanSession session = new ScanSession(standard("192.168.1.0/24"), ScanSession.Origin.OWN);
        assertTrue(session.running());
        assertTrue(session.host(host("192.168.1.20")));
        assertTrue(session.host(host("192.168.1.3")));
        assertFalse(session.host(host("192.168.1.20", 22)), "a later snapshot replaces the earlier one");
        assertEquals(List.of("192.168.1.3", "192.168.1.20"), session.hosts().stream().map(Host::address).toList());
        assertEquals(1, session.host("192.168.1.20").orElseThrow().openPortCount());

        session.progress(new ScanProgress(ScanPhase.DISCOVERING, 0.5, 1, 2, 2, 254, 0, Duration.ZERO, null, ""));
        session.progress(new ScanProgress(ScanPhase.DISCOVERING, 0.3, 1, 2, 2, 254, 0, Duration.ZERO, null, ""));
        assertEquals(0.5, session.progress().fraction(), "progress never goes back");

        assertNull(session.fresh("192.168.1.3"));
        session.setFresh("192.168.1.3", true);
        assertEquals(1, session.freshCount());
        assertTrue(session.warning("Slow network"));
        assertFalse(session.warning("Slow network"));

        Finding finding = new Finding(Severity.HIGH, "telnet-open", "Telnet is open", "", "192.168.1.20", 23, "Turn it off");
        ScanResult result = result(session.request(), ScanState.COMPLETED, List.of(host("192.168.1.20", 22, 23)),
                List.of(finding));
        assertTrue(session.finish(result));
        assertFalse(session.finish(result), "finished once");
        assertFalse(session.running());
        assertEquals(List.of("192.168.1.20"), session.hosts().stream().map(Host::address).toList());
        assertFalse(session.host(host("192.168.1.99")), "no snapshots after the result");
        assertEquals(List.of(finding), session.findings("192.168.1.20"));
        assertEquals(List.of(), session.findings("192.168.1.3"));
    }

    @Test
    void comparisonMarksDevicesAndCountsChanges() {
        ScanSession session = ScanSession.stored(result(standard("192.168.1.0/24"), ScanState.COMPLETED,
                List.of(host("192.168.1.1", 22), host("192.168.1.5", 80), host("192.168.1.9")), List.of()), 7);
        assertEquals(ScanSession.Origin.STORED, session.origin());
        assertEquals(ScanSession.Compare.WAITING, session.compare());
        assertEquals(ScanSession.Mark.NONE, session.mark("192.168.1.1"));
        ScanDiff diff = new ScanDiff(3, 7, List.of(host("192.168.1.9")), List.of(host("192.168.1.30", 631)),
                List.of(new PortChange("192.168.1.5", 80, TransportProtocol.TCP, PortState.CLOSED, PortState.OPEN, null, "http"),
                        new PortChange("192.168.1.5", 23, TransportProtocol.TCP, PortState.OPEN, PortState.CLOSED, "telnet", null)));
        ScanRecord earlier = new ScanRecord(3, "old", T0.minusSeconds(86_400), Duration.ofSeconds(10), "192.168.1.0/24",
                "Standard", ScanEngineKind.BUILT_IN, ScanState.COMPLETED, 3, 2, 0);
        session.compared(earlier, diff);
        assertEquals(ScanSession.Compare.READY, session.compare());
        assertEquals(ScanSession.Mark.ADDED, session.mark("192.168.1.9"));
        assertEquals(ScanSession.Mark.REMOVED, session.mark("192.168.1.30"));
        assertEquals(ScanSession.Mark.CHANGED, session.mark("192.168.1.5"));
        assertEquals(ScanSession.Mark.NONE, session.mark("192.168.1.1"));
        assertEquals(2, session.changeCount("192.168.1.5"));
        assertEquals(1, session.changeCount("192.168.1.9"));
        assertEquals(List.of("192.168.1.1", "192.168.1.5", "192.168.1.9"), session.addresses(false));
        assertEquals(List.of("192.168.1.1", "192.168.1.5", "192.168.1.9", "192.168.1.30"), session.addresses(true));
        assertTrue(session.host("192.168.1.30").isPresent(), "gone devices are shown from the earlier scan");
        session.setCompare(ScanSession.Compare.NO_PREVIOUS);
        assertEquals(ScanSession.Mark.NONE, session.mark("192.168.1.9"));
    }

    // Export ---------------------------------------------------------------------------------------

    @Test
    void csvHasOneRowPerPortAndEscapes() {
        Host named = new Host("192.168.1.10", "ipv4", "AA:BB:CC:DD:EE:FF", "Acme, Inc.", List.of("nas.lan"),
                Host.Status.UP, "arp-response", 100,
                List.of(new PortResult(22, TransportProtocol.TCP, PortState.OPEN, "syn-ack", 1,
                        new ServiceInfo("ssh", "Open\"SSH", "9.6", null, null, 10, "banner", null, Map.of()))),
                List.of(), List.of(), false, "java", T0);
        String csv = ScanExport.csv(result(standard("x"), ScanState.COMPLETED, List.of(named, host("10.0.0.1")), List.of()));
        String[] lines = csv.split("\r\n");
        assertEquals(3, lines.length);
        assertEquals(String.join(",", ScanExport.CSV_HEADER), lines[0]);
        assertEquals("192.168.1.10,nas.lan,AA:BB:CC:DD:EE:FF,\"Acme, Inc.\",up,22,tcp,open,syn-ack,ssh,\"Open\"\"SSH\",9.6",
                lines[1]);
        assertEquals("10.0.0.1,,,,up,,,,,,,", lines[2]);
        assertEquals("'=cmd()", ScanExport.csvCell("=cmd()"), "formulas are neutralised");
        assertEquals("-1", ScanExport.csvCell("-1"));
    }

    @Test
    void jsonIsValidAndComplete() {
        Finding finding = new Finding(Severity.MEDIUM, "x", "Quote \" and \\ and\nline", "", "10.0.0.1", null, "");
        String json = ScanExport.json(result(standard("10.0.0.0/24"), ScanState.COMPLETED, List.of(host("10.0.0.1", 22)),
                List.of(finding)));
        assertTrue(json.contains("\"format\": \"terrascope-scan-1\""));
        assertTrue(json.contains("\"startedAt\": \"2026-09-30T08:41:00Z\""));
        assertTrue(json.contains("\"title\": \"Quote \\\" and \\\\ and\\nline\""));
        assertTrue(json.contains("\"port\": null"));
        assertTrue(json.contains("\"otherPorts\": ["));
        assertEquals(count(json, '{'), count(json, '}'));
        assertEquals(count(json, '['), count(json, ']'));
        StringBuilder out = new StringBuilder();
        ScanExport.string(out, "\u0001");
        assertEquals("\"\\u0001\"", out.toString());
    }

    @Test
    void exportNamesAndFormats() {
        ScanResult r = result(standard("192.168.1.0/24, printer.lan"), ScanState.COMPLETED, List.of(), List.of());
        assertEquals("scan-192.168.1.0-24-printer.lan-2026-09-30-0841.json",
                ScanExport.suggestedName(r, ScanExport.Format.JSON, ZoneOffset.UTC));
        assertEquals(ScanExport.Format.CSV, ScanExport.Format.of("a.CSV"));
        assertEquals(ScanExport.Format.JSON, ScanExport.Format.of("a.txt"));
    }

    private static long count(String text, char c) {
        // braces inside strings would spoil this; the fixtures have none
        return text.chars().filter(ch -> ch == c).count();
    }

    // Form ranges and requests ---------------------------------------------------------------------

    @Test
    void errorRangesPointAtTheToken() {
        assertArrayEquals(new int[]{2, 15}, ScanForm.tokenRange("  192.168.1.300, 10.0.0.1", 0, "192.168.1.300"));
        assertArrayEquals(new int[]{10, 22}, ScanForm.tokenRange("10.0.0.1, 10.0.0.5-300", 10, null));
        assertNull(ScanForm.tokenRange("abc", -1, null));
        assertArrayEquals(new int[]{0, 3}, ScanForm.tokenRange("abc", -1, "abc"));
        assertArrayEquals(new int[]{10, 13}, ScanForm.argumentRange("--reason  -oX out.xml", 1));
        assertNull(ScanForm.argumentRange("--reason", 3));
        assertEquals(List.of("-sV", "--top-ports", "200"), ScanForm.arguments("  -sV  --top-ports 200 "));
        assertEquals(List.of(), ScanForm.arguments(" "));
    }

    @Test
    void connectScanDropsWhatNeedsAdministratorRights() {
        ScanRequest deep = new ScanRequest("192.168.1.0/24", "1-65535", ScanProfile.DEEP, ScanEngineKind.NMAP, true, true,
                true, true, ScanTiming.NORMAL, List.of("-sS", "--reason", "-O"), true);
        ScanRequest connect = ScannerView.connectScan(deep);
        assertFalse(connect.detectOs());
        assertEquals(List.of("--reason"), connect.extraNmapArguments());
        assertEquals(ScanProfile.CUSTOM, connect.profileId());
        assertTrue(connect.publicTargetsConfirmed());
        assertEquals(deep.ports(), connect.ports());
    }
}
