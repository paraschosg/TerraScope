package com.terrascope.fx3d;

import com.terrascope.fx3d.kit.SceneSetup;
import com.terrascope.fx3d.kit.ScenePalette;
import com.terrascope.fx3d.testing.FxToolkit;
import com.terrascope.fx3d.testing.SampleGraphs;
import com.terrascope.model.capture.ProtocolFamily;
import javafx.animation.AnimationTimer;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Opt-in ({@code -Dterrascope.it=true}): shows a real window for a few seconds, which takes the
 * focus briefly. Measures the frame rate of the topology at 150 and 600 nodes with labels, the
 * beacon and pulses, and checks that the timer runs only while the window shows.
 */
@EnabledIfSystemProperty(named = "terrascope.it", matches = "true")
class ShownWindowTest {

    private static final double SECONDS = 5;

    @Test
    void topologyFrameRate() throws InterruptedException {
        for (int nodes : new int[] {150, 600}) {
            double fps = measure(nodes);
            System.out.printf(Locale.ROOT, "FPS topology %d nodes, 1100 x 760 window: %.1f%n", nodes, fps);
            assertTrue(fps >= 30, nodes + " nodes: " + fps + " fps");
        }
    }

    private static double measure(int nodes) throws InterruptedException {
        Object[] held = new Object[3];
        long[] frames = {0};
        FxToolkit.run(() -> {
            TopologyScene scene = new TopologyScene(SceneSetup.detect());
            scene.setLabelMode(TopologyScene.LabelMode.ALL);
            scene.setGraph(SampleGraphs.network(nodes, 3, 1));
            Stage stage = new Stage();
            stage.setScene(new Scene(new StackPane(scene.node()), 1100, 760, ScenePalette.BACKDROP));
            stage.setX(40);
            stage.setY(40);
            stage.show();
            scene.play();
            assertTrue(scene.clock().running(), "the timer runs while the window shows");
            AnimationTimer counter = new AnimationTimer() {
                private int tick;

                @Override
                public void handle(long now) {
                    frames[0]++;
                    if (tick++ % 2 == 0) {
                        scene.pulse("host-" + (tick % nodes), SampleGraphs.GATEWAY_ID, ProtocolFamily.WEB);
                    }
                }
            };
            held[0] = scene;
            held[1] = stage;
            held[2] = counter;
        });
        Thread.sleep(1500);
        FxToolkit.run(() -> {
            frames[0] = 0;
            ((AnimationTimer) held[2]).start();
        });
        long started = System.nanoTime();
        Thread.sleep((long) (SECONDS * 1000));
        double fps = FxToolkit.call(() -> {
            ((AnimationTimer) held[2]).stop();
            return frames[0] / ((System.nanoTime() - started) / 1e9);
        });
        FxToolkit.run(() -> {
            TopologyScene scene = (TopologyScene) held[0];
            System.out.printf(Locale.ROOT, "  pulses in flight at the end: %d%n", scene.map().pulsesInFlight());
            ((Stage) held[1]).hide();
            assertFalse(scene.clock().running(), "the timer stops when the window hides");
            scene.dispose();
        });
        return fps;
    }
}
