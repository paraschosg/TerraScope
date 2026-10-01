package com.terrascope.fx3d.traffic;

import com.terrascope.fx3d.map.MapNode;
import com.terrascope.fx3d.map.MapPicture;
import com.terrascope.model.capture.FlowSample;
import com.terrascope.model.capture.ProtocolFamily;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrafficModelTest {

    private static final Instant T0 = Instant.parse("2026-09-30T12:00:00Z");
    private static final String LOCAL = "192.168.1.42";

    @Test
    void aLinkLeavesAfterTenSecondsOfSilence() {
        TrafficModel model = model();
        assertTrue(model.tick(List.of(flow(LOCAL, "8.8.8.8", 100)), T0));
        assertFalse(model.tick(List.of(), T0.plusSeconds(9)));
        assertEquals(List.of("8.8.8.8"), model.peers());
        assertTrue(model.tick(List.of(), T0.plus(Duration.ofSeconds(10))));
        assertTrue(model.peers().isEmpty());
        assertTrue(model.links().isEmpty());
    }

    @Test
    void trafficKeepsALinkAndBytesCountOnlyForTheLastTenSeconds() {
        TrafficModel model = model();
        model.tick(List.of(flow(LOCAL, "8.8.8.8", 100)), T0);
        model.tick(List.of(flow("8.8.8.8", LOCAL, 50)), T0.plusSeconds(8));
        model.tick(List.of(), T0.plusSeconds(12));
        assertEquals(List.of("8.8.8.8"), model.peers());
        assertEquals(50, model.bytesOf("8.8.8.8"));
    }

    @Test
    void oneBurstPerLinkInTheDirectionAndFamilyWithTheMostBytes() {
        TrafficModel model = model();
        model.tick(List.of(
                new FlowSample(LOCAL, "8.8.8.8", ProtocolFamily.NAMES, 1, 40),
                new FlowSample("8.8.8.8", LOCAL, ProtocolFamily.WEB, 9, 900),
                new FlowSample("8.8.8.8", LOCAL, ProtocolFamily.NAMES, 1, 100)), T0);
        assertEquals(List.of(new TrafficModel.Burst("8.8.8.8", TrafficModel.THIS_COMPUTER, ProtocolFamily.WEB, 1040)),
                model.lastBursts());
    }

    @Test
    void loopbackAndOwnAddressesAreThisComputerAndOddSamplesAreIgnored() {
        TrafficModel model = model();
        List<FlowSample> odd = new ArrayList<>(Arrays.asList(
                flow("127.0.0.1", "::1", 10),
                flow(LOCAL, LOCAL, 10),
                flow("10.0.0.5", "10.0.0.5", 10),
                new FlowSample(null, LOCAL, ProtocolFamily.TCP, 1, 1),
                new FlowSample(LOCAL, "  ", ProtocolFamily.TCP, 1, 1),
                new FlowSample(LOCAL, "fe80:0:0:0:0:0:0:1", null, 1, -5),
                null));
        model.tick(odd, T0);
        assertEquals(List.of("fe80:0:0:0:0:0:0:1"), model.peers());
        assertEquals(0, model.bytesOf("fe80:0:0:0:0:0:0:1"));
        assertEquals(ProtocolFamily.OTHER, model.lastBursts().getFirst().family());
        assertTrue(model.isLocal("0:0:0:0:0:0:0:1"));
    }

    @Test
    void peersBeyondTheCapShareTheOtherHubAndTheBusiestStay() {
        TrafficModel model = model();
        List<FlowSample> flows = new ArrayList<>();
        for (int i = 1; i <= 1000; i++) {
            flows.add(flow(LOCAL, "10.1." + (i / 250) + "." + (i % 250), i));
        }
        model.tick(flows, T0);
        TrafficLayout.Result result = new TrafficLayout().layOut(model, T0, false);
        MapPicture picture = result.picture();
        assertEquals(TrafficLayout.PEER_CAP + 1, picture.nodes().size());
        assertTrue(picture.has(TrafficLayout.OTHER));
        assertTrue(picture.has("10.1.4.0"), "the busiest peer (1000 bytes) is drawn");
        assertEquals(TrafficLayout.OTHER, result.shownId("10.1.0.1"));
    }

    @Test
    void privatePeersOnTheInnerRingPublicOnTheOuterAtStableBearings() {
        TrafficModel model = model();
        model.tick(List.of(flow(LOCAL, "192.168.1.7", 10), flow(LOCAL, "142.250.1.1", 10),
                flow(LOCAL, "224.0.0.251", 10)), T0);
        TrafficLayout layout = new TrafficLayout();
        MapPicture picture = layout.layOut(model, T0, false).picture();
        assertEquals(TrafficLayout.PRIVATE_RING, radius(picture.node("192.168.1.7").orElseThrow()), 1e-6);
        assertEquals(TrafficLayout.PRIVATE_RING, radius(picture.node("224.0.0.251").orElseThrow()), 1e-6);
        assertEquals(TrafficLayout.PUBLIC_RING, radius(picture.node("142.250.1.1").orElseThrow()), 1e-6);
        MapNode before = picture.node("142.250.1.1").orElseThrow();
        model.tick(List.of(flow(LOCAL, "142.250.9.9", 1000)), T0.plusSeconds(1));
        MapNode after = layout.layOut(model, T0.plusSeconds(1), false).picture().node("142.250.1.1").orElseThrow();
        assertEquals(before.x(), after.x(), 1e-9);
        assertEquals(before.z(), after.z(), 1e-9);
        MapNode elsewhere = new TrafficLayout().layOut(model, T0.plusSeconds(1), false).picture()
                .node("142.250.1.1").orElseThrow();
        assertEquals(before.x(), elsewhere.x(), 1e-9, "the bearing follows from the address");
    }

    @Test
    void sizeFollowsTheShareOfBytes() {
        TrafficModel model = model();
        model.tick(List.of(flow(LOCAL, "8.8.8.8", 900), flow(LOCAL, "1.1.1.1", 100)), T0);
        MapPicture picture = new TrafficLayout().layOut(model, T0, false).picture();
        assertEquals(MapNode.hostRadius(0.9), picture.node("8.8.8.8").orElseThrow().radius(), 1e-9);
        assertEquals(MapNode.hostRadius(0.1), picture.node("1.1.1.1").orElseThrow().radius(), 1e-9);
    }

    @Test
    void ratesReadLikeTheCaptureScreen() {
        assertEquals("50 B/s", TrafficLayout.rate(500));
        assertEquals("12.4 kB/s", TrafficLayout.rate(124_000));
        assertEquals("3.0 MB/s", TrafficLayout.rate(30_000_000));
    }

    private static TrafficModel model() {
        TrafficModel model = new TrafficModel();
        model.setLocalAddresses(List.of(LOCAL));
        return model;
    }

    private static FlowSample flow(String from, String to, long bytes) {
        return new FlowSample(from, to, ProtocolFamily.TCP, 1, bytes);
    }

    private static double radius(MapNode node) {
        return Math.hypot(node.x(), node.z());
    }
}
