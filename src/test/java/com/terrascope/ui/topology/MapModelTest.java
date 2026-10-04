package com.terrascope.ui.topology;

import com.terrascope.model.capture.FlowSample;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.model.topology.TopoLink;
import com.terrascope.model.topology.TopoNode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapModelTest {

    private static final Instant T = Instant.parse("2026-09-30T08:00:00Z");
    private static final LocalInterface WIFI = new LocalInterface("Wi-Fi", "Intel", "192.168.1.42", 24,
            "A4:34:D9:1F:6B:22", true, false, true);
    private static final LocalInterface LOOPBACK = new LocalInterface("Loopback", "", "127.0.0.1", 8, null,
            true, true, false);
    private static final NetworkContext CONTEXT = new NetworkContext(List.of(LOOPBACK, WIFI), "192.168.1.1",
            List.of(), "192.168.1.0/24");

    private static Device device(long id, String address, boolean gateway, boolean online, boolean recent, int ports) {
        List<Integer> open = new ArrayList<>();
        for (int i = 0; i < ports; i++) {
            open.add(20 + i);
        }
        return new Device(id, address, null, null, "host-" + id, null, "", null, open, T, T, 3, gateway, online, recent);
    }

    private static TopoNode node(MapModel model, String id) {
        return model.graph().nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void gatewayInTheMiddleThisComputerBesideItHostsLinkedToTheGateway() {
        List<Device> devices = List.of(
                device(1, "192.168.1.1", true, true, false, 3),
                device(2, "192.168.1.42", false, true, false, 7),
                device(3, "192.168.1.10", false, true, false, 10),
                device(4, "192.168.1.77", false, true, true, 0),
                device(5, "192.168.1.30", false, false, false, 5));
        MapModel model = MapModel.build(devices, CONTEXT);

        assertEquals(NodeRole.GATEWAY, node(model, "device:1").role());
        assertEquals(NodeRole.THIS_COMPUTER, node(model, MapModel.YOU).role());
        assertEquals(MapModel.YOU, model.idOf("192.168.1.42"));
        assertEquals(2, model.device(MapModel.YOU).orElseThrow().id(), "this computer stands for its device");
        assertFalse(model.graph().nodes().stream().anyMatch(n -> n.id().equals("device:2")), "no duplicate of you");

        assertEquals(NodeStatus.ONLINE, node(model, "device:3").status());
        assertEquals(NodeStatus.NEW, node(model, "device:4").status());
        assertEquals(NodeStatus.OFFLINE, node(model, "device:5").status());
        assertEquals(1.0, node(model, "device:3").weight());
        assertEquals(0.5, node(model, "device:5").weight());
        assertEquals("192.168.1.0/24", node(model, "device:3").group());

        assertTrue(model.graph().links().contains(new TopoLink(MapModel.YOU, "device:1")));
        assertTrue(model.graph().links().contains(new TopoLink("device:3", "device:1")));
        assertTrue(model.graph().nodes().stream().noneMatch(n -> n.role() == NodeRole.GROUP), "one subnet, no hubs");
        assertEquals(4, model.groupDevices("192.168.1.0/24").size() + 0, "every host but you and the gateway");
    }

    @Test
    void aGatewayThatIsNotInTheInventoryStillAnchorsTheMap() {
        MapModel model = MapModel.build(List.of(device(3, "192.168.1.10", false, true, false, 1)), CONTEXT);
        TopoNode gateway = node(model, MapModel.GATEWAY);
        assertEquals(NodeRole.GATEWAY, gateway.role());
        assertEquals(NodeStatus.UNKNOWN, gateway.status());
        assertEquals(MapModel.GATEWAY, model.idOf("192.168.1.1"));
        assertTrue(model.device(MapModel.GATEWAY).isEmpty());
    }

    @Test
    void twoSubnetsWithSeveralDevicesGetHubs() {
        List<Device> devices = List.of(
                device(1, "192.168.1.1", true, true, false, 0),
                device(2, "192.168.1.10", false, true, false, 0),
                device(3, "192.168.1.11", false, true, false, 0),
                device(4, "10.0.0.5", false, true, false, 0),
                device(5, "10.0.0.6", false, true, false, 0));
        MapModel model = MapModel.build(devices, CONTEXT);
        assertEquals(NodeRole.GROUP, node(model, "group:10.0.0.0/24").role());
        assertTrue(model.graph().links().contains(new TopoLink("device:4", "group:10.0.0.0/24")));
        assertTrue(model.graph().links().contains(new TopoLink("group:10.0.0.0/24", "device:1")));
        assertTrue(MapModel.isGroup("group:10.0.0.0/24"));
        assertTrue(MapModel.isGroup("aggregate:10.0.0.0/24"));
        assertEquals("10.0.0.0/24", MapModel.groupName("aggregate:10.0.0.0/24"));
        assertEquals("", MapModel.groupName("aggregate: rest"));
        assertEquals(2, model.groupDevices("10.0.0.0/24").size());
        assertEquals(4, model.groupDevices("").size());
    }

    @Test
    void aLoneDeviceInAnotherSubnetDoesNotGetAHub() {
        List<Device> devices = List.of(
                device(1, "192.168.1.1", true, true, false, 0),
                device(2, "192.168.1.10", false, true, false, 0),
                device(3, "192.168.1.11", false, true, false, 0),
                device(4, "fd3a:6c1f:9b2e:0:f65c:89ff:fe4b:7d10", false, true, false, 0));
        MapModel model = MapModel.build(devices, CONTEXT);
        assertTrue(model.graph().nodes().stream().noneMatch(n -> n.role() == NodeRole.GROUP));
        assertEquals("fd3a:6c1f:9b2e:0::/64", node(model, "device:4").group());
    }

    @Test
    void emptyInventoryWithoutNetworkIsAnEmptyMap() {
        MapModel model = MapModel.build(List.of(), new NetworkContext(List.of(), null, List.of(), null));
        assertTrue(model.graph().nodes().isEmpty());
        assertNull(model.idOf("192.168.1.1"));
    }

    @Test
    void subnetsComeFromTheConnectionThatHoldsTheAddress() {
        List<LocalInterface> interfaces = List.of(LOOPBACK, WIFI,
                new LocalInterface("WSL", "", "172.27.96.1", 20, null, true, false, false));
        assertEquals("192.168.1.0/24", MapModel.groupOf("192.168.1.200", interfaces));
        assertEquals("172.27.96.0/20", MapModel.groupOf("172.27.100.4", interfaces));
        assertEquals("10.1.2.0/24", MapModel.groupOf("10.1.2.3", interfaces));
        assertEquals("fe80:0:0:0::/64", MapModel.groupOf("fe80::1%12", interfaces));
        assertEquals("Other", MapModel.groupOf("printer.lan", interfaces));
        assertEquals(-1, MapModel.ipv4("192.168.1.300"));
        assertEquals(-1, MapModel.ipv4("1.2.3"));
        assertArrayEquals(new int[] {0x2001, 0xdb8, 0, 0, 0, 0, 0, 1}, MapModel.ipv6("2001:db8::1"));
        assertNull(MapModel.ipv6("1::2::3"));
        assertNull(MapModel.ipv6("1:2:3:4:5:6:7:8:9"));
    }

    @Test
    void thisComputerIsTheConnectionWithTheDefaultRoute() {
        LocalInterface virtual = new LocalInterface("WSL", "", "172.27.96.1", 20, null, true, false, false);
        assertEquals(WIFI, MapModel.thisComputer(List.of(LOOPBACK, virtual, WIFI)));
        assertEquals(virtual, MapModel.thisComputer(List.of(LOOPBACK, virtual)));
        assertNull(MapModel.thisComputer(List.of(LOOPBACK)));
    }

    @Test
    void pulsesOnlyBetweenKnownAddressesBusiestFirstAndCapped() {
        MapModel model = MapModel.build(List.of(
                device(1, "192.168.1.1", true, true, false, 0),
                device(3, "192.168.1.10", false, true, false, 0)), CONTEXT);
        List<FlowSample> flows = new ArrayList<>();
        flows.add(new FlowSample("192.168.1.42", "142.250.7.3", ProtocolFamily.SECURE, 5, 9_000));
        flows.add(new FlowSample("192.168.1.42", "192.168.1.10", ProtocolFamily.TCP, 5, 100));
        flows.add(new FlowSample("192.168.1.10", "192.168.1.1", ProtocolFamily.NAMES, 5, 500));
        List<String[]> pulses = TopologyView.pulsesOf(flows, model);
        assertEquals(2, pulses.size(), "the public address is unknown and ignored");
        assertArrayEquals(new String[] {"device:3", "device:1", "NAMES"}, pulses.get(0));
        assertArrayEquals(new String[] {MapModel.YOU, "device:3", "TCP"}, pulses.get(1));

        List<FlowSample> many = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            many.add(new FlowSample("192.168.1.42", "192.168.1.10", ProtocolFamily.TCP, 1, i));
        }
        assertEquals(TopologyView.MAX_PULSES_PER_TICK, TopologyView.pulsesOf(many, model).size());
    }

    @Test
    void timesReadAsDateAndRecentlyAlsoAsAgo() {
        java.time.ZoneId utc = java.time.ZoneOffset.UTC;
        assertEquals("30 Sep 2026, 06:00\n2 h ago",
                TopologyView.when(Instant.parse("2026-09-30T06:00:00Z"), T, utc));
        assertEquals("1 Aug 2026, 06:00", TopologyView.when(Instant.parse("2026-08-01T06:00:00Z"), T, utc));
    }

    @Test
    void filterMatchesNameAddressMacAndVendor() {
        Device printer = new Device(9, "192.168.1.31", "00:80:77:3A:5F:1C", "Brother Industries", "printer.lan",
                null, "", null, List.of(), T, T, 1, false, true, false);
        assertTrue(TopologyView.matches(printer, "brother"));
        assertTrue(TopologyView.matches(printer, "1.31"));
        assertTrue(TopologyView.matches(printer, "3a:5f"));
        assertFalse(TopologyView.matches(printer, "nas"));
    }
}
