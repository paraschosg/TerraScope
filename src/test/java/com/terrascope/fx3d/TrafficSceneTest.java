package com.terrascope.fx3d;

import com.terrascope.fx3d.kit.RenderMode;
import com.terrascope.fx3d.testing.FxToolkit;
import com.terrascope.fx3d.traffic.TrafficLayout;
import com.terrascope.fx3d.traffic.TrafficModel;
import com.terrascope.model.capture.FlowSample;
import com.terrascope.model.capture.ProtocolFamily;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrafficSceneTest {

    private static final String LOCAL = "192.168.1.42";

    @Test
    void eachTickSendsOnePulsePerActiveLinkWhilePlaying() {
        FxToolkit.run(() -> {
            TrafficScene scene = new TrafficScene(Fx3dShots.setup(RenderMode.SPATIAL));
            scene.setLocalAddresses(List.of(LOCAL));
            scene.tick(List.of(flow("8.8.8.8", 100)));
            assertEquals(0, scene.map().pulsesInFlight(), "paused: no pulse");
            scene.play();
            scene.tick(List.of(flow("8.8.8.8", 100), flow("8.8.8.8", 50), flow("192.168.1.7", 10)));
            assertEquals(2, scene.map().pulsesInFlight());
            scene.dispose();
        });
    }

    @Test
    void pulsesAreCappedAtEighty() {
        FxToolkit.run(() -> {
            TrafficScene scene = new TrafficScene(Fx3dShots.setup(RenderMode.FLAT));
            scene.setLocalAddresses(List.of(LOCAL));
            scene.play();
            for (int round = 0; round < 5; round++) {
                List<FlowSample> flows = new ArrayList<>();
                for (int i = 0; i < 1000; i++) {
                    flows.add(flow("10.0." + (i / 250) + "." + (i % 250 + 1), 10 + i));
                }
                scene.tick(flows);
            }
            assertEquals(80, scene.map().pulsesInFlight());
            long peers = scene.map().picture().nodes().stream()
                    .filter(node -> !node.id().equals(TrafficModel.THIS_COMPUTER)).count();
            assertEquals(TrafficLayout.PEER_CAP, peers, "39 peers and the Other hub");
            assertTrue(scene.map().picture().has(TrafficLayout.OTHER));
            scene.dispose();
        });
    }

    @Test
    void reducedMotionSendsNoPulseAndMarksActiveLinks() {
        FxToolkit.run(() -> {
            TrafficScene scene = new TrafficScene(Fx3dShots.setup(RenderMode.SPATIAL));
            scene.setLocalAddresses(List.of(LOCAL));
            scene.setReducedMotion(true);
            scene.play();
            scene.tick(List.of(flow("8.8.8.8", 100)));
            assertEquals(0, scene.map().pulsesInFlight());
            assertTrue(scene.map().picture().links().getFirst().strong());
            assertTrue(scene.map().picture().node("8.8.8.8").orElseThrow().noted(), "rate label on");
            scene.dispose();
        });
    }

    @Test
    void clickOnPeerReportsItsAddressButNotYouOrOther() {
        FxToolkit.run(() -> {
            TrafficScene scene = new TrafficScene(Fx3dShots.setup(RenderMode.FLAT));
            scene.setLocalAddresses(List.of(LOCAL));
            List<String> clicked = new ArrayList<>();
            scene.setOnPeerSelected(clicked::add);
            scene.tick(List.of(flow("8.8.8.8", 100)));
            scene.map().clicked("8.8.8.8", 1);
            scene.map().clicked(TrafficModel.THIS_COMPUTER, 1);
            scene.map().clicked(null, 1);
            assertEquals(List.of("8.8.8.8"), clicked);
            scene.dispose();
        });
    }

    private static FlowSample flow(String peer, long bytes) {
        return new FlowSample(LOCAL, peer, ProtocolFamily.WEB, 1, bytes);
    }
}
