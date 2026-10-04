package com.terrascope.ui.dashboard;

import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.insights.DailyActivity;
import com.terrascope.model.insights.Period;
import com.terrascope.model.insights.ProtocolShare;
import com.terrascope.model.insights.Totals;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.model.topology.TopoNode;
import com.terrascope.model.topology.TopologyGraph;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.shell.NavRequest;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DashboardModelTest {

    private static final String T = Formats.THIN;

    private static List<DailyActivity> days(int... scans) {
        List<DailyActivity> out = new ArrayList<>();
        LocalDate day = LocalDate.of(2026, 9, 1);
        for (int count : scans) {
            out.add(new DailyActivity(day, count, 0, 0));
            day = day.plusDays(1);
        }
        return out;
    }

    private static Totals totals(long scans, long devices, long fresh, long ports, long newlyOpen, long captures,
                                 long packets) {
        return new Totals(scans, devices, fresh, ports, newlyOpen, 0, captures, packets, 0, 0, 0);
    }

    @Test
    void statsSayDeltasInWords() {
        var stats = DashboardModel.stats(totals(42, 31, 3, 118, 4, 12, 1_840_000),
                days(5, 0, 0, 1, 2, 0, 3, 0, 0), Period.LAST_30_DAYS);
        assertEquals("Scans run", stats.get(0).label());
        assertEquals("42", stats.get(0).value());
        assertEquals("+6 this week", stats.get(0).delta());
        assertEquals("3 new in 30 days", stats.get(1).delta());
        assertEquals("118", stats.get(2).value());
        assertEquals("4 newly open", stats.get(2).delta());
        assertEquals("1.84" + T + "M", stats.get(3).value());
        assertEquals("12 captures", stats.get(3).delta());
    }

    @Test
    void quietPeriodsSayNone() {
        var stats = DashboardModel.stats(Totals.none(), days(0, 0), Period.LAST_7_DAYS);
        assertEquals("None today", stats.get(0).delta());
        assertEquals("None new this week", stats.get(1).delta());
        assertEquals("31 new since the first scan", DashboardModel.newDevicesDelta(31, Period.ALL_TIME));
        assertEquals("None newly open", stats.get(2).delta());
        assertEquals("No captures", stats.get(3).delta());
        assertEquals("+2 today", DashboardModel.scansDelta(days(4, 2), Period.LAST_7_DAYS));
    }

    @Test
    void firstRunOnlyWhenNothingAtAllIsRecorded() {
        assertTrue(DashboardModel.nothingRecorded(Totals.none()));
        assertFalse(DashboardModel.nothingRecorded(totals(0, 1, 0, 0, 0, 0, 0)));
        assertFalse(DashboardModel.nothingRecorded(totals(0, 0, 0, 0, 0, 1, 10)));
    }

    @Test
    void protocolBarsKeepSixSeriesAndFoldTheRestIntoOther() {
        List<ProtocolShare> mix = List.of(
                new ProtocolShare(ProtocolFamily.SECURE, 460, 9000),
                new ProtocolShare(ProtocolFamily.TCP, 210, 1000),
                new ProtocolShare(ProtocolFamily.NAMES, 100, 100),
                new ProtocolShare(ProtocolFamily.WEB, 90, 5000),
                new ProtocolShare(ProtocolFamily.UDP, 60, 50),
                new ProtocolShare(ProtocolFamily.CONTROL, 40, 40),
                new ProtocolShare(ProtocolFamily.LINK, 30, 30),
                new ProtocolShare(ProtocolFamily.OTHER, 10, 10));
        var bars = DashboardModel.protocolBars(mix, DashboardModel.Measure.PACKETS);
        assertEquals(7, bars.size());
        assertEquals(ProtocolFamily.SECURE, bars.getFirst().family());
        assertEquals(1.0, bars.getFirst().relative(), 1e-9);
        assertEquals(0.46, bars.getFirst().share(), 1e-9);
        assertEquals(ProtocolFamily.OTHER, bars.getLast().family());
        assertEquals(40, bars.getLast().value(), "Link (30) and Other (10) together");
        assertEquals(1.0, bars.stream().mapToDouble(DashboardModel.Bar::share).sum(), 1e-9);

        var byBytes = DashboardModel.protocolBars(mix, DashboardModel.Measure.BYTES);
        assertEquals(List.of(ProtocolFamily.SECURE, ProtocolFamily.WEB, ProtocolFamily.TCP),
                byBytes.stream().limit(3).map(DashboardModel.Bar::family).toList());
        assertTrue(DashboardModel.protocolBars(List.of(), DashboardModel.Measure.PACKETS).isEmpty());
        assertEquals("1.5" + T + "kB", DashboardModel.barValue(
                new DashboardModel.Bar(ProtocolFamily.TCP, 1500, 0, 0), DashboardModel.Measure.BYTES));
    }

    @Test
    void scanAndCaptureEntriesLeadToHistory() {
        Instant at = Instant.parse("2026-09-30T08:00:00Z");
        assertEquals(Optional.of(new NavRequest.ShowScan(7)),
                DashboardModel.target(new ActivityEntry(1, at, ActivityKind.SCAN, "Scanned", "", 7L)));
        assertEquals(Optional.of(new NavRequest.ShowCapture(3)),
                DashboardModel.target(new ActivityEntry(2, at, ActivityKind.CAPTURE, "Captured", "", 3L)));
        assertTrue(DashboardModel.target(new ActivityEntry(3, at, ActivityKind.SCAN, "Ran a scan", "", null)).isEmpty());
        assertTrue(DashboardModel.target(new ActivityEntry(4, at, ActivityKind.EXPORT, "Exported", "", 9L)).isEmpty());
        assertEquals("", DashboardModel.activityDetail(new ActivityEntry(5, at, ActivityKind.SIGNED_IN, "Signed in", "", null)));
        assertEquals("Scan · 3 hosts up",
                DashboardModel.activityDetail(new ActivityEntry(6, at, ActivityKind.SCAN, "Scanned x", "3 hosts up", 1L)));
    }

    private static Device device(long id, String address, String name, boolean gateway, boolean online, boolean recent,
                                 List<Integer> ports) {
        Instant at = Instant.parse("2026-09-30T08:00:00Z");
        return new Device(id, address, null, null, name, null, "", null, ports, at, at, 1, gateway, online, recent);
    }

    @Test
    void mapPutsTheGatewayInTheCentreAndLinksEveryDeviceToIt() {
        List<Device> devices = List.of(
                device(1, "192.168.1.1", null, true, true, false, List.of(53, 80)),
                device(2, "192.168.1.42", "desk-pc", false, true, false, List.of(22, 135, 445, 3389)),
                device(3, "192.168.1.77", null, false, true, true, List.of()),
                device(4, "192.168.1.30", "printer", false, false, false, List.of(631)));
        NetworkContext network = new NetworkContext(List.of(
                new LocalInterface("Wi-Fi", "", "192.168.1.42", 24, null, true, false, true)),
                "192.168.1.1", List.of(), "192.168.1.0/24");
        TopologyGraph graph = DashboardModel.mapGraph(devices, network);
        Map<String, TopoNode> nodes = graph.nodes().stream().collect(Collectors.toMap(TopoNode::id, Function.identity()));
        assertEquals(NodeRole.GATEWAY, nodes.get("192.168.1.1").role());
        assertEquals("Gateway", nodes.get("192.168.1.1").label());
        assertEquals(NodeRole.THIS_COMPUTER, nodes.get("192.168.1.42").role());
        assertEquals(NodeStatus.NEW, nodes.get("192.168.1.77").status());
        assertEquals(NodeStatus.OFFLINE, nodes.get("192.168.1.30").status());
        assertEquals(1.0, nodes.get("192.168.1.42").weight(), 1e-9);
        assertEquals(3, graph.links().size());
        assertTrue(graph.links().stream().allMatch(link -> link.toId().equals("192.168.1.1")));
    }

    @Test
    void mapAddsGatewayAndThisComputerWhenNoScanSawThem() {
        List<Device> devices = List.of(device(2, "10.0.0.20", "nas", false, true, false, List.of(445)));
        NetworkContext network = new NetworkContext(List.of(
                new LocalInterface("Ethernet", "", "10.0.0.5", 24, null, true, false, true)),
                "10.0.0.1", List.of(), "10.0.0.0/24");
        TopologyGraph graph = DashboardModel.mapGraph(devices, network);
        assertEquals(3, graph.nodes().size());
        assertTrue(graph.nodes().stream().anyMatch(n -> n.role() == NodeRole.GATEWAY && n.id().equals("10.0.0.1")));
        assertTrue(graph.nodes().stream().anyMatch(n -> n.role() == NodeRole.THIS_COMPUTER && n.id().equals("10.0.0.5")));
        assertTrue(DashboardModel.mapGraph(List.of(), null).nodes().isEmpty());
        assertEquals("No devices yet", DashboardModel.mapCaption(List.of()));
        assertEquals("4 known devices, 1 new this week", DashboardModel.mapCaption(List.of(
                device(1, "a", null, false, true, true, List.of()), device(2, "b", null, false, true, false, List.of()),
                device(3, "c", null, false, true, false, List.of()), device(4, "d", null, false, true, false, List.of()))));
    }
}
