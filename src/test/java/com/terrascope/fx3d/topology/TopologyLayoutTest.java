package com.terrascope.fx3d.topology;

import com.terrascope.fx3d.map.MapNode;
import com.terrascope.fx3d.map.MapPicture;
import com.terrascope.fx3d.testing.SampleGraphs;
import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.model.topology.TopoLink;
import com.terrascope.model.topology.TopoNode;
import com.terrascope.model.topology.TopologyGraph;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TopologyLayoutTest {

    private static final double EPSILON = 1e-6;

    @Test
    void gatewayInTheCentreYouAndHubsOnTheFirstRing() {
        MapPicture picture = new TopologyLayout().layOut(SampleGraphs.network(150, 3, 1)).picture();
        MapNode gateway = picture.node(SampleGraphs.GATEWAY_ID).orElseThrow();
        assertEquals(0, gateway.x(), EPSILON);
        assertEquals(0, gateway.z(), EPSILON);
        for (MapNode node : picture.nodes()) {
            if (node.role() == NodeRole.THIS_COMPUTER || node.role() == NodeRole.GROUP) {
                assertEquals(TopologyLayout.FIRST_RING, distance(node), EPSILON, node.id());
            }
        }
        MapNode you = picture.node(SampleGraphs.YOU_ID).orElseThrow();
        assertEquals(TopologyLayout.YOU_BEARING_DEGREES, bearingDegrees(you), 1e-6);
    }

    @Test
    void hostsOfSeveralGroupsStandOnRingsFromTwoOnInTheirSectorAndKeepTheirSpacing() {
        TopologyGraph graph = SampleGraphs.network(150, 3, 1);
        MapPicture picture = new TopologyLayout().layOut(graph).picture();
        Map<String, List<MapNode>> byGroup = new HashMap<>();
        Map<String, String> groupOf = new HashMap<>();
        graph.nodes().forEach(node -> groupOf.put(node.id(), node.group()));
        List<MapNode> hosts = picture.nodes().stream().filter(node -> node.role() == NodeRole.HOST).toList();
        assertEquals(148 - 3, hosts.size());
        for (MapNode host : hosts) {
            double ring = distance(host);
            assertTrue(ring >= TopologyLayout.ringRadius(2) - EPSILON, host.id() + " on ring " + ring);
            assertEquals(0, Math.IEEEremainder(ring - TopologyLayout.FIRST_RING, TopologyLayout.RING_STEP), 1e-6);
            byGroup.computeIfAbsent(groupOf.get(host.id()), group -> new ArrayList<>()).add(host);
        }
        for (int i = 0; i < hosts.size(); i++) {
            for (int j = i + 1; j < hosts.size(); j++) {
                double apart = Math.hypot(hosts.get(i).x() - hosts.get(j).x(), hosts.get(i).z() - hosts.get(j).z());
                assertTrue(apart >= TopologyLayout.SPACING * 0.8 - EPSILON,
                        hosts.get(i).id() + " and " + hosts.get(j).id() + " are " + apart + " apart");
            }
        }
        List<double[]> spans = new ArrayList<>();
        for (List<MapNode> members : byGroup.values()) {
            spans.add(span(members));
        }
        for (int a = 0; a < spans.size(); a++) {
            for (int b = a + 1; b < spans.size(); b++) {
                assertFalse(overlaps(spans.get(a), spans.get(b)), "sectors of groups overlap");
            }
        }
    }

    @Test
    void hostsOfOneGroupStartOnTheFirstRing() {
        MapPicture picture = new TopologyLayout().layOut(SampleGraphs.network(30, 1, 2)).picture();
        long onFirstRing = picture.nodes().stream()
                .filter(node -> node.role() == NodeRole.HOST)
                .filter(node -> Math.abs(distance(node) - TopologyLayout.FIRST_RING) < EPSILON)
                .count();
        assertTrue(onFirstRing > 0);
        MapNode you = picture.node(SampleGraphs.YOU_ID).orElseThrow();
        for (MapNode node : picture.nodes()) {
            if (node != you) {
                assertTrue(Math.hypot(node.x() - you.x(), node.z() - you.z()) > TopologyLayout.SPACING * 0.79, node.id());
            }
        }
    }

    @Test
    void placesFollowFromIdsAndStayWhenTheGraphChanges() {
        TopologyGraph graph = SampleGraphs.network(150, 3, 4);
        Map<String, double[]> first = places(new TopologyLayout().layOut(graph).picture());
        Map<String, double[]> fresh = places(new TopologyLayout().layOut(graph).picture());
        assertSamePlaces(first, fresh, first.keySet().stream().toList(), 0);

        TopologyLayout layout = new TopologyLayout();
        Map<String, double[]> before = places(layout.layOut(graph).picture());
        for (int i = 0; i < 100; i++) {
            assertSamePlaces(before, places(layout.layOut(graph).picture()), before.keySet().stream().toList(), 0);
        }

        List<TopoNode> nodes = new ArrayList<>(graph.nodes());
        TopoNode removed = nodes.remove(40);
        nodes.add(new TopoNode("newcomer", "newcomer", "", NodeRole.HOST, NodeStatus.NEW, 0.5, removed.group()));
        Map<String, double[]> after = places(layout.layOut(new TopologyGraph(nodes, graph.links())).picture());
        List<String> stayed = nodes.stream().map(TopoNode::id).filter(before::containsKey).toList();
        assertSamePlaces(before, after, stayed, 0);
        assertTrue(after.containsKey("newcomer"));

        nodes.add(new TopoNode("second", "second", "", NodeRole.HOST, NodeStatus.NEW, 0.5, removed.group()));
        Map<String, double[]> grown = places(layout.layOut(new TopologyGraph(nodes, graph.links())).picture());
        assertSamePlaces(after, grown, stayed, stayed.size() / 5);
    }

    @Test
    void aboveSixHundredNodesTheLeastImportantHostsAreFolded() {
        TopologyGraph graph = SampleGraphs.network(5000, 3, 5);
        TopologyLayout.Result result = new TopologyLayout().layOut(graph);
        MapPicture picture = result.picture();
        assertEquals(TopologyLayout.NODE_CAP, picture.nodes().size());
        assertEquals(5000 - picture.nodes().size(), result.folded());
        long hosts = graph.nodes().stream().filter(node -> node.role() == NodeRole.HOST).count();
        for (TopoNode node : graph.nodes()) {
            String shown = result.shownId(node.id());
            assertNotNull(shown, node.id() + " is neither shown nor folded");
            assertTrue(picture.has(shown));
        }
        assertEquals(hosts - (picture.nodes().size() - 5), result.aliases().size());
        MapNode hub = picture.node("hub-0").orElseThrow();
        assertTrue(hub.detail().contains("hosts"), "the hub says how many hosts it holds: " + hub.detail());
        assertTrue(picture.nodes().stream().filter(node -> node.role() == NodeRole.HOST)
                .noneMatch(node -> node.status() == NodeStatus.OFFLINE
                        && graph.nodes().stream().anyMatch(other -> other.status() == NodeStatus.NEW
                        && result.aliases().containsKey(other.id()))), "new hosts are kept before offline ones");
    }

    @Test
    void foldsIntoAggregateNodesWhenGroupsHaveNoHub() {
        List<TopoNode> nodes = new ArrayList<>();
        nodes.add(new TopoNode("gw", "gw", "", NodeRole.GATEWAY, NodeStatus.ONLINE, 1, ""));
        for (int i = 0; i < 900; i++) {
            nodes.add(new TopoNode("h" + i, "h" + i, null, NodeRole.HOST, NodeStatus.ONLINE, 0, i % 2 == 0 ? "a" : null));
        }
        TopologyLayout.Result result = new TopologyLayout().layOut(new TopologyGraph(nodes, List.of()));
        assertEquals(TopologyLayout.NODE_CAP, result.picture().nodes().size());
        long aggregates = result.picture().nodes().stream()
                .filter(node -> node.id().startsWith(TopologyLayout.AGGREGATE_PREFIX)).count();
        assertEquals(2, aggregates);
        assertEquals(900 - 597, result.folded());
    }

    @Test
    void thousandsOfGroupsStillStayWithinTheCap() {
        List<TopoNode> nodes = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            nodes.add(new TopoNode("h" + i, "h" + i, "", NodeRole.HOST, NodeStatus.ONLINE, 0, "g" + i));
        }
        TopologyLayout.Result result = new TopologyLayout().layOut(new TopologyGraph(nodes, List.of()));
        assertTrue(result.picture().nodes().size() <= TopologyLayout.NODE_CAP);
        for (TopoNode node : nodes) {
            assertTrue(result.picture().has(result.shownId(node.id())));
        }
    }

    @Test
    void oddGraphsAreLaidOutWithoutFailing() {
        TopologyLayout layout = new TopologyLayout();
        assertTrue(layout.layOut(TopologyGraph.empty()).picture().nodes().isEmpty());

        TopoNode lone = new TopoNode("x", null, null, NodeRole.HOST, NodeStatus.UNKNOWN, Double.NaN, null);
        MapPicture one = layout.layOut(new TopologyGraph(List.of(lone), List.of())).picture();
        assertEquals(1, one.nodes().size());
        assertTrue(Double.isFinite(one.nodes().getFirst().x()));

        List<TopoNode> nodes = List.of(
                new TopoNode("g1", "first", "", NodeRole.GATEWAY, NodeStatus.ONLINE, 1, ""),
                new TopoNode("g2", "second", "", NodeRole.GATEWAY, NodeStatus.ONLINE, 1, ""),
                new TopoNode("h", "x".repeat(200), "", NodeRole.HOST, NodeStatus.ONLINE, 1, ""),
                new TopoNode("h", "duplicate", "", NodeRole.HOST, NodeStatus.ONLINE, 1, ""));
        List<TopoLink> links = List.of(new TopoLink("h", "nobody"), new TopoLink("h", "h"), new TopoLink("g1", "g2"),
                new TopoLink("g2", "g1"));
        MapPicture picture = layout.layOut(new TopologyGraph(nodes, links)).picture();
        assertEquals(3, picture.nodes().size());
        assertEquals("x".repeat(200), picture.node("h").orElseThrow().label());
        assertEquals(1, picture.links().size());
        MapNode second = picture.node("g2").orElseThrow();
        assertEquals(TopologyLayout.FIRST_RING, distance(second), EPSILON, "a second gateway goes to ring 1");
        assertNull(layout.layOut(TopologyGraph.empty()).shownId("h"));
    }

    @Test
    void backboneLinksAreStrong() {
        MapPicture picture = new TopologyLayout().layOut(SampleGraphs.network(40, 2, 1)).picture();
        picture.links().forEach(link -> {
            boolean backbone = picture.node(link.fromId()).orElseThrow().key() && picture.node(link.toId()).orElseThrow().key();
            assertEquals(backbone, link.strong());
        });
    }

    private static Map<String, double[]> places(MapPicture picture) {
        Map<String, double[]> places = new HashMap<>();
        for (MapNode node : picture.nodes()) {
            places.put(node.id(), new double[] {node.x(), node.z(), node.height()});
        }
        return places;
    }

    private static void assertSamePlaces(Map<String, double[]> before, Map<String, double[]> after, List<String> ids, int mostMoved) {
        int moved = 0;
        for (String id : ids) {
            double[] a = before.get(id);
            double[] b = after.get(id);
            if (Math.abs(a[0] - b[0]) > EPSILON || Math.abs(a[1] - b[1]) > EPSILON) {
                moved++;
            }
        }
        assertTrue(moved <= mostMoved, moved + " of " + ids.size() + " nodes moved");
    }

    private static double distance(MapNode node) {
        return Math.hypot(node.x(), node.z());
    }

    private static double bearingDegrees(MapNode node) {
        double degrees = Math.toDegrees(Math.atan2(node.z(), node.x()));
        return degrees < 0 ? degrees + 360 : degrees;
    }

    /** Smallest arc [from, to] in degrees that holds every bearing of the nodes. */
    private static double[] span(List<MapNode> nodes) {
        List<Double> bearings = nodes.stream().map(TopologyLayoutTest::bearingDegrees).sorted().toList();
        double widestGap = -1;
        int after = 0;
        for (int i = 0; i < bearings.size(); i++) {
            double next = i + 1 < bearings.size() ? bearings.get(i + 1) : bearings.getFirst() + 360;
            if (next - bearings.get(i) > widestGap) {
                widestGap = next - bearings.get(i);
                after = (i + 1) % bearings.size();
            }
        }
        double from = bearings.get(after);
        return new double[] {from, from + 360 - widestGap};
    }

    private static boolean overlaps(double[] a, double[] b) {
        for (int turn = -1; turn <= 1; turn++) {
            double from = b[0] + 360 * turn;
            double to = b[1] + 360 * turn;
            if (a[0] < to - 0.5 && from < a[1] - 0.5) {
                return true;
            }
        }
        return false;
    }
}
