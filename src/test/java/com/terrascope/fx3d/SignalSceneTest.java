package com.terrascope.fx3d;

import com.terrascope.core.EventBus;
import com.terrascope.demo.SampleServices;
import com.terrascope.demo.SampleTime;
import com.terrascope.fx3d.kit.RenderMode;
import com.terrascope.fx3d.kit.ScenePalette;
import com.terrascope.fx3d.map.MapLink;
import com.terrascope.fx3d.map.MapNode;
import com.terrascope.fx3d.map.MapPicture;
import com.terrascope.fx3d.signal.SignalLayout;
import com.terrascope.fx3d.testing.FxToolkit;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSecurity;
import com.terrascope.model.wifi.WifiSurvey;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SignalSceneTest {

    private static WifiSurvey survey;

    @BeforeAll
    static void neighbourhood() {
        try (EventBus events = new EventBus();
             SampleServices samples = SampleServices.create(SampleTime.manual(SampleTime.REFERENCE), events)) {
            survey = samples.wireless().current();
        }
    }

    @Test
    void strongerNetworksSitCloserAndTheConnectedOneIsJoinedAndLabelled() {
        MapPicture picture = new SignalLayout().layOut(survey.networks());
        assertEquals(survey.networks().size() + 1, picture.nodes().size());
        WifiNetwork home = survey.connectedNetwork().orElseThrow();
        MapNode homeNode = picture.node(home.id()).orElseThrow();
        assertTrue(homeNode.label().endsWith("yours"), "the connected network says so in its label");
        assertTrue(picture.links().stream().anyMatch(l -> l.joins(SignalLayout.THIS_COMPUTER, home.id())
                && l.strong()));
        assertEquals(1, picture.links().size());
        for (WifiNetwork network : survey.networks()) {
            MapNode node = picture.node(network.id()).orElseThrow();
            double distance = Math.hypot(node.x(), node.z());
            assertEquals(SignalLayout.radiusOf(network.strongest().signalDbm()), distance, 1e-6);
            assertEquals(ScenePalette.of(network.strongest().band()), node.look().ink());
            assertEquals(SignalLayout.markerOf(network.security()), node.marker());
        }
        assertTrue(SignalLayout.radiusOf(-45) < SignalLayout.radiusOf(-70));
        assertEquals(SignalLayout.RING_DBM.size(), picture.rings().size());
    }

    @Test
    void shapesFollowProtection() {
        assertEquals(MapNode.Marker.RING, SignalLayout.markerOf(WifiSecurity.OPEN));
        assertEquals(MapNode.Marker.TRIANGLE, SignalLayout.markerOf(WifiSecurity.WEP));
        assertEquals(MapNode.Marker.TRIANGLE, SignalLayout.markerOf(WifiSecurity.WPA));
        assertEquals(MapNode.Marker.DISC, SignalLayout.markerOf(WifiSecurity.WPA3));
        assertEquals(ScenePalette.BAND_5, ScenePalette.of(WifiBand.GHZ_5));
    }

    @Test
    void bearingsStayWhenSignalsChangeAndMarkersDoNotOverlap() {
        SignalLayout layout = new SignalLayout();
        MapPicture first = layout.layOut(survey.networks());
        MapPicture second = layout.layOut(survey.networks().reversed());
        for (WifiNetwork network : survey.networks()) {
            MapNode a = first.node(network.id()).orElseThrow();
            MapNode b = second.node(network.id()).orElseThrow();
            assertEquals(Math.atan2(a.z(), a.x()), Math.atan2(b.z(), b.x()), 1e-9);
        }
        List<MapNode> markers = new ArrayList<>(first.nodes());
        markers.removeIf(n -> n.id().equals(SignalLayout.THIS_COMPUTER));
        for (int i = 0; i < markers.size(); i++) {
            for (int j = i + 1; j < markers.size(); j++) {
                double apart = Math.hypot(markers.get(i).x() - markers.get(j).x(), markers.get(i).z() - markers.get(j).z());
                assertTrue(apart >= 27.9, markers.get(i).id() + " and " + markers.get(j).id() + " overlap");
            }
        }
    }

    @Test
    void sceneShowsSelectsAndFallsBackToTwoD() {
        for (RenderMode mode : List.of(RenderMode.SPATIAL, RenderMode.FLAT)) {
            FxToolkit.run(() -> {
                SignalScene scene = new SignalScene(Fx3dShots.setup(mode));
                scene.setNetworks(survey.networks());
                String id = survey.networks().get(2).id();
                scene.select(id);
                assertEquals(id, scene.selectedId());
                scene.setNetworks(survey.networks());
                assertEquals(id, scene.selectedId(), "a refresh keeps the selection");
                scene.setReducedMotion(true);
                scene.play();
                scene.pause();
                assertTrue(scene.node().getAccessibleText().contains("networks around this computer"));
                scene.setNetworks(List.of());
                assertNull(scene.selectedId());
                scene.dispose();
                scene.setNetworks(survey.networks());
            });
        }
    }

    @Test
    void linksAreOnlyFromTheCentre() {
        MapPicture picture = new SignalLayout().layOut(survey.networks());
        for (MapLink link : picture.links()) {
            assertTrue(link.fromId().equals(SignalLayout.THIS_COMPUTER) || link.toId().equals(SignalLayout.THIS_COMPUTER));
        }
    }
}
