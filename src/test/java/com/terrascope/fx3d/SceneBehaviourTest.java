package com.terrascope.fx3d;

import com.terrascope.fx3d.hero.Globe3DView;
import com.terrascope.fx3d.hero.GlobeModel;
import com.terrascope.fx3d.kit.LabelPlanner;
import com.terrascope.fx3d.kit.OrbitCamera;
import com.terrascope.fx3d.kit.PinholeProjection;
import com.terrascope.fx3d.kit.RenderMode;
import com.terrascope.fx3d.kit.ScenePalette;
import com.terrascope.fx3d.kit.Stage3D;
import com.terrascope.fx3d.kit.SubScenePane;
import com.terrascope.fx3d.radar.RadarModel;
import com.terrascope.fx3d.testing.FxToolkit;
import com.terrascope.fx3d.testing.SampleGraphs;
import com.terrascope.fx3d.testing.Snapshots;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.topology.TopologyGraph;
import javafx.geometry.Point3D;
import javafx.scene.Camera;
import javafx.scene.Group;
import javafx.scene.LightBase;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.SubScene;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Shape3D;
import javafx.scene.shape.Sphere;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The scenes on the JavaFX thread, without a window. */
class SceneBehaviourTest {

    @Test
    void labelProjectionAgreesWithJavaFx() {
        FxToolkit.run(() -> {
            OrbitCamera camera = new OrbitCamera(18, -32, 900);
            camera.setShift(0, 25);
            Group world = new Group();
            Random random = new Random(2);
            List<Sphere> spheres = new ArrayList<>();
            for (int i = 0; i < 150; i++) {
                Sphere sphere = new Sphere(3, 8);
                sphere.setTranslateX(random.nextDouble() * 800 - 400);
                sphere.setTranslateY(-random.nextDouble() * 60);
                sphere.setTranslateZ(random.nextDouble() * 800 - 400);
                spheres.add(sphere);
                world.getChildren().add(sphere);
            }
            SubScenePane pane = new SubScenePane(world, camera.camera(), ScenePalette.BACKDROP);
            StackPane root = new StackPane(pane);
            Snapshots.prepare(root, 1100, 760, ScenePalette.BACKDROP);
            PinholeProjection projection = new PinholeProjection();
            projection.update(camera.camera(), 1100, 760);
            double worst = 0;
            for (Sphere sphere : spheres) {
                Point3D expected = sphere.localToScene(0, 0, 0, true);
                assertTrue(projection.project(sphere.getTranslateX(), sphere.getTranslateY(), sphere.getTranslateZ()));
                worst = Math.max(worst, Math.hypot(expected.getX() - projection.screenX(),
                        expected.getY() - projection.screenY()));
            }
            assertTrue(worst < 0.01, "worst disagreement " + worst + " px");
        });
    }

    @Test
    void selectDoesNotCallTheHandlerButClicksDo() {
        FxToolkit.run(() -> {
            TopologyScene scene = new TopologyScene(Fx3dShots.setup(RenderMode.SPATIAL));
            List<String> selected = new ArrayList<>();
            List<String> activated = new ArrayList<>();
            scene.setOnNodeSelected(selected::add);
            scene.setOnNodeActivated(activated::add);
            scene.select("host-1");
            scene.focusOn("host-1");
            scene.pulse("host-1", "gw", ProtocolFamily.WEB);
            assertNull(scene.map().selectedId(), "nothing to select before a graph");
            scene.setGraph(SampleGraphs.network(40, 1, 1));
            scene.select("host-1");
            scene.focusOn("host-2");
            assertEquals("host-2", scene.map().selectedId());
            assertTrue(selected.isEmpty());
            scene.select("nobody");
            assertNull(scene.map().selectedId());
            scene.map().clicked("host-3", 1);
            scene.map().clicked("host-3", 2);
            scene.map().clicked(null, 1);
            scene.map().clicked(null, 1);
            assertEquals(java.util.Arrays.asList("host-3", null), selected);
            assertEquals(List.of("host-3"), activated);
            scene.select("host-4");
            scene.setGraph(SampleGraphs.network(40, 1, 1));
            assertEquals("host-4", scene.map().selectedId(), "selection kept while the node stays");
            scene.setGraph(TopologyGraph.empty());
            assertNull(scene.map().selectedId());
            scene.dispose();
        });
    }

    @Test
    void focusOnBringsTheCameraToTheNodeEvenWithoutFrames() {
        FxToolkit.run(() -> {
            TopologyScene scene = new TopologyScene(Fx3dShots.setup(RenderMode.SPATIAL));
            scene.setGraph(SampleGraphs.network(40, 1, 1));
            scene.play();
            assertFalse(scene.clock().running(), "no window, so no frames");
            var node = scene.map().picture().node("host-7").orElseThrow();

            scene.focusOn("host-7");

            var pose = scene.map().camera().pose();
            assertEquals(node.x(), pose.pivotX(), 1e-6);
            assertEquals(node.z(), pose.pivotZ(), 1e-6);
            assertEquals(pose, scene.map().camera().destination(), "nothing left to glide");
            assertEquals("host-7", scene.map().selectedId());
            assertFalse(scene.map().overview());

            scene.resetView();
            assertTrue(scene.map().overview());
            assertEquals(0, scene.map().camera().pose().pivotX(), 1e-6);
            scene.dispose();
        });
    }

    @Test
    void compactCardHasOnlyTheGatewayLabelNoInteractionAndNoTimer() {
        FxToolkit.run(() -> {
            TopologyScene scene = new TopologyScene(Fx3dShots.setup(RenderMode.SPATIAL));
            scene.setCompact(true);
            scene.setGraph(SampleGraphs.network(31, 1, 3));
            StackPane root = new StackPane(scene.node());
            Snapshots.prepare(root, 336, 220, ScenePalette.BACKDROP);
            scene.play();
            assertFalse(scene.clock().playing());
            assertTrue(scene.node().isMouseTransparent());
            assertEquals(1, ((Stage3D) scene.node()).labels().shown());
            scene.map().clicked("host-1", 1);
            assertNull(scene.map().selectedId());
            scene.dispose();
        });
    }

    @Test
    void capsOfLabelsAndPulsesHold() {
        FxToolkit.run(() -> {
            TopologyScene scene = new TopologyScene(Fx3dShots.setup(RenderMode.SPATIAL));
            scene.setLabelMode(TopologyScene.LabelMode.ALL);
            scene.setGraph(SampleGraphs.network(600, 3, 1));
            StackPane root = new StackPane(scene.node());
            Snapshots.prepare(root, 1600, 1000, ScenePalette.BACKDROP);
            assertEquals(LabelPlanner.CAP, ((Stage3D) scene.node()).labels().shown());
            scene.play();
            for (int i = 0; i < 1000; i++) {
                scene.pulse("host-" + i, SampleGraphs.GATEWAY_ID, ProtocolFamily.TCP);
            }
            assertEquals(200, scene.map().pulsesInFlight());
            scene.advanceTo(30);
            assertEquals(0, scene.map().pulsesInFlight(), "every pulse arrives");
            scene.setReducedMotion(true);
            scene.pulse("host-1", SampleGraphs.GATEWAY_ID, ProtocolFamily.TCP);
            assertEquals(0, scene.map().pulsesInFlight(), "reduced motion: no pulses");
            scene.dispose();
        });
    }

    @Test
    void playPauseAndDisposeDriveTheClock() {
        FxToolkit.run(() -> {
            for (Function<com.terrascope.fx3d.kit.SceneSetup, Scene3D> make : factories()) {
                Scene3D scene = make.apply(Fx3dShots.setup(RenderMode.SPATIAL));
                assertFalse(clockOf(scene).playing(), "scenes start paused");
                scene.play();
                assertTrue(clockOf(scene).playing());
                assertFalse(clockOf(scene).running(), "no timer runs while the node is in no window");
                scene.pause();
                assertFalse(clockOf(scene).playing());
                scene.play();
                scene.dispose();
                assertFalse(clockOf(scene).playing());
                scene.dispose();
                scene.play();
                scene.setReducedMotion(true);
                assertFalse(clockOf(scene).playing(), "nothing happens after dispose");
            }
        });
    }

    @Test
    void callsOffTheJavaFxThreadFailLoudly() {
        TopologyScene scene = FxToolkit.call(() -> new TopologyScene(Fx3dShots.setup(RenderMode.FLAT)));
        assertThrows(IllegalStateException.class, () -> scene.setGraph(TopologyGraph.empty()));
        assertThrows(IllegalStateException.class, scene::play);
        assertThrows(IllegalStateException.class, () -> scene.pulse("a", "b", ProtocolFamily.WEB));
        assertThrows(IllegalStateException.class, TrafficScene::new);
        FxToolkit.run(scene::dispose);
    }

    @Test
    void disposedScenesCanBeCollected() throws InterruptedException {
        List<WeakReference<Object>> references = new ArrayList<>();
        StackPane[] host = new StackPane[1];
        FxToolkit.run(() -> {
            host[0] = new StackPane();
            Snapshots.prepare(host[0], 400, 300, ScenePalette.BACKDROP);
            for (Function<com.terrascope.fx3d.kit.SceneSetup, Scene3D> make : factories()) {
                for (RenderMode mode : List.of(RenderMode.SPATIAL, RenderMode.FLAT)) {
                    Scene3D scene = make.apply(Fx3dShots.setup(mode));
                    host[0].getChildren().setAll(scene.node());
                    scene.play();
                    host[0].getChildren().clear();
                    scene.dispose();
                    references.add(new WeakReference<>(scene));
                }
            }
        });
        for (int i = 0; i < 50 && references.stream().anyMatch(reference -> reference.get() != null); i++) {
            System.gc();
            Thread.sleep(20);
        }
        for (WeakReference<Object> reference : references) {
            assertNull(reference.get(), "still reachable: " + reference.get());
        }
    }

    @Test
    void theFallbackBuildsNo3dNode() {
        FxToolkit.run(() -> {
            for (Function<com.terrascope.fx3d.kit.SceneSetup, Scene3D> make : factories()) {
                Scene3D scene = make.apply(Fx3dShots.setup(RenderMode.FLAT));
                StackPane root = new StackPane(scene.node());
                Snapshots.prepare(root, 336, 220, ScenePalette.BACKDROP);
                assertFalse(has3d(root), scene.getClass().getSimpleName());
                assertTrue(scene.node().getAccessibleText() != null && !scene.node().getAccessibleText().isBlank());
                scene.dispose();
            }
        });
    }

    @Test
    void subScenesFollowTheirHostBothWays() {
        FxToolkit.run(() -> {
            TopologyScene scene = new TopologyScene(Fx3dShots.setup(RenderMode.SPATIAL));
            scene.setGraph(SampleGraphs.network(150, 3, 1));
            StackPane root = new StackPane(scene.node());
            SubScene subScene = ((Stage3D) scene.node()).host().subScene();
            for (int[] size : new int[][] {{1100, 760}, {0, 0}, {4000, 3000}, {336, 220}}) {
                Snapshots.prepare(root, size[0], size[1], ScenePalette.BACKDROP);
                assertEquals(size[0], subScene.getWidth(), 0.5);
                assertEquals(size[1], subScene.getHeight(), 0.5);
            }
            scene.dispose();
        });
    }

    @Test
    void theRadarReportsClicksButNotSelectAndHandlesOddAddresses() {
        FxToolkit.run(() -> {
            ScanProgressScene scene = new ScanProgressScene(Fx3dShots.setup(RenderMode.SPATIAL));
            List<String> clicked = new ArrayList<>();
            scene.setOnHostSelected(clicked::add);
            scene.select("10.0.0.1");
            scene.hostFound("10.0.0.1", "nas", 3, true);
            scene.hostFound("10.0.0.1", "nas", 5, true);
            scene.hostFound("fe80::1", null, 0, false);
            scene.hostFound("printer.lan", null, 0, false);
            scene.hostFound(null, null, 0, false);
            scene.select("10.0.0.1");
            assertTrue(clicked.isEmpty());
            RadarModel.Blip blip = scene.model().selected();
            scene.click(blip.key());
            scene.click(null);
            scene.hover("blip:999");
            assertEquals(List.of("10.0.0.1"), clicked);
            scene.setProgress(0.4);
            assertTrue(scene.node().getAccessibleText().contains("40 percent"));
            scene.dispose();
        });
    }

    @Test
    void framesAllocateAlmostNothing() {
        FxToolkit.run(() -> {
            TopologyScene topology = new TopologyScene(Fx3dShots.setup(RenderMode.SPATIAL));
            topology.setGraph(SampleGraphs.network(600, 3, 1));
            StackPane root = new StackPane(topology.node());
            Snapshots.prepare(root, 1100, 760, ScenePalette.BACKDROP);
            topology.play();
            ScanProgressScene radar = new ScanProgressScene(Fx3dShots.setup(RenderMode.SPATIAL));
            radar.play();
            radar.setScanning(true);
            for (int i = 0; i < 200; i++) {
                radar.hostFound("10.0.0." + i, null, i % 9, i % 5 == 0);
            }
            HeroScene hero = new HeroScene(Fx3dShots.setup(RenderMode.SPATIAL));
            hero.play();
            double[] time = {0};
            Runnable frames = () -> {
                for (int frame = 0; frame < 600; frame++) {
                    time[0] += 1 / 60.0;
                    if (frame % 3 == 0) {
                        topology.pulse("host-" + frame, SampleGraphs.GATEWAY_ID, ProtocolFamily.WEB);
                    }
                    topology.advanceTo(time[0]);
                    radar.advanceTo(time[0]);
                    hero.advanceTo(time[0]);
                }
            };
            frames.run();
            com.sun.management.ThreadMXBean threads =
                    (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
            long before = threads.getCurrentThreadAllocatedBytes();
            frames.run();
            long perFrame = (threads.getCurrentThreadAllocatedBytes() - before) / 600;
            assertTrue(perFrame < 4096, perFrame + " bytes per frame of three scenes, pulses included");
            topology.dispose();
            radar.dispose();
            hero.dispose();
        });
    }

    @Test
    void theGlobeKeepsItsBudget() {
        FxToolkit.run(() -> {
            Globe3DView view = new Globe3DView(new GlobeModel(11));
            assertTrue(view.triangles() <= 25_000, view.triangles() + " triangles");
            assertTrue(view.shapes() <= 30, view.shapes() + " shapes");
            assertEquals(GlobeModel.HOSTS, new GlobeModel(11).hosts().size());
            assertEquals(GlobeModel.SATELLITES, new GlobeModel(11).satellites().size());
            view.dispose();
        });
    }

    @Test
    void theHeroHoldsStillWithReducedMotion() {
        FxToolkit.run(() -> {
            HeroScene hero = new HeroScene(Fx3dShots.setup(RenderMode.SPATIAL));
            hero.play();
            hero.advanceTo(2);
            assertEquals(2, hero.shownTime(), 1e-9);
            hero.setReducedMotion(true);
            hero.advanceTo(5);
            assertEquals(2, hero.shownTime(), 1e-9);
            hero.setReducedMotion(false);
            hero.pause();
            hero.advanceTo(7);
            assertEquals(2, hero.shownTime(), 1e-9);
            assertTrue(hero.node().isMouseTransparent());
            hero.dispose();
        });
    }

    private static List<Function<com.terrascope.fx3d.kit.SceneSetup, Scene3D>> factories() {
        return List.of(HeroScene::new, TopologyScene::new, ScanProgressScene::new, TrafficScene::new);
    }

    private static com.terrascope.fx3d.kit.SceneClock clockOf(Scene3D scene) {
        return switch (scene) {
            case HeroScene hero -> hero.clock();
            case TopologyScene topology -> topology.clock();
            case ScanProgressScene radar -> radar.clock();
            case TrafficScene traffic -> traffic.clock();
            default -> throw new IllegalArgumentException();
        };
    }

    private static boolean has3d(Node node) {
        if (node instanceof Shape3D || node instanceof SubScene || node instanceof Camera || node instanceof LightBase) {
            return true;
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                if (has3d(child)) {
                    return true;
                }
            }
        }
        return false;
    }
}
