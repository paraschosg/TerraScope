package com.terrascope.fx3d;

import com.terrascope.fx3d.kit.FrameSource;
import com.terrascope.fx3d.kit.RenderMode;
import com.terrascope.fx3d.kit.SceneSetup;
import com.terrascope.fx3d.kit.ScenePalette;
import com.terrascope.fx3d.testing.FxToolkit;
import com.terrascope.fx3d.testing.SampleGraphs;
import com.terrascope.fx3d.testing.Snapshots;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.topology.TopologyGraph;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Parent;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Renders the scenes at the sizes of docs/DESIGN.md to {@code target/shots/*.png}, without a
 * window: every shot as designed, with reduced motion and in the 2D fallback.
 *
 * <pre>
 *   Fx3dShots [output directory] [name filter]
 * </pre>
 */
public final class Fx3dShots {

    /** One picture: a scene in a root of a size, brought to a moment. */
    record Shot(String name, int width, int height, Function<SceneSetup, Built> build) {
    }

    /** What a shot built: the root to render and the moment to show. */
    record Built(Parent root, Runnable atMoment, Scene3D scene) {
    }

    private enum Variant {
        FULL(""), REDUCED("_reduced"), FLAT("_2d");

        final String suffix;

        Variant(String suffix) {
            this.suffix = suffix;
        }
    }

    private Fx3dShots() {
    }

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args.length > 0 ? args[0] : "target/shots");
        String filter = args.length > 1 ? args[1] : "";
        FxToolkit.watchdog(240);
        FxToolkit.start();
        int written = 0;
        for (Shot shot : shots()) {
            for (Variant variant : Variant.values()) {
                String name = shot.name() + variant.suffix;
                if (!name.contains(filter)) {
                    continue;
                }
                long started = System.nanoTime();
                WritableImage image = FxToolkit.call(() -> render(shot, variant));
                Snapshots.writePng(image, out.resolve(name + ".png"));
                double ink = FxToolkit.call(() -> Snapshots.inkShare(image));
                System.out.printf("%-34s %4dx%-4d ink %5.1f%%  %4d ms%n", name, shot.width(), shot.height(),
                        ink * 100, (System.nanoTime() - started) / 1_000_000);
                written++;
            }
        }
        System.out.println(written + " shots in " + out.toAbsolutePath());
        System.exit(0);
    }

    static WritableImage render(Shot shot, Variant variant) {
        SceneSetup setup = setup(variant == Variant.FLAT ? RenderMode.FLAT : RenderMode.SPATIAL);
        Built built = shot.build().apply(setup);
        if (variant == Variant.REDUCED) {
            built.scene().setReducedMotion(true);
        }
        Snapshots.prepare(built.root(), shot.width(), shot.height(), ScenePalette.BACKDROP);
        built.atMoment().run();
        Snapshots.prepare(built.root(), shot.width(), shot.height(), ScenePalette.BACKDROP);
        WritableImage image = Snapshots.render(built.root(), shot.width(), shot.height(), 1, ScenePalette.BACKDROP);
        built.scene().dispose();
        return image;
    }

    /** A setup whose timer never ticks: shots move time themselves. */
    static SceneSetup setup(RenderMode mode) {
        FrameSource.Factory still = onFrame -> new FrameSource() {
            @Override
            public void start() {
            }

            @Override
            public void stop() {
            }
        };
        return new SceneSetup(mode, still, new SimpleBooleanProperty(false),
                Clock.fixed(Instant.parse("2026-09-30T12:00:00Z"), ZoneOffset.UTC));
    }

    static List<Shot> shots() {
        List<Shot> shots = new ArrayList<>();
        Map<String, Integer> topologies = new LinkedHashMap<>();
        topologies.put("topology_30", 30);
        topologies.put("topology_150", 150);
        topologies.put("topology_600", 600);
        topologies.forEach((name, count) -> shots.add(new Shot(name, 1100, 760, setup -> topology(setup, count))));
        shots.add(new Shot("topology_card", 336, 220, Fx3dShots::topologyCard));
        return shots;
    }

    private static Built topology(SceneSetup setup, int nodes) {
        TopologyScene scene = new TopologyScene(setup);
        TopologyGraph graph = SampleGraphs.network(nodes, nodes <= 30 ? 1 : 3, 7);
        scene.setGraph(graph);
        StackPane root = new StackPane(scene.node());
        return new Built(root, () -> {
            scene.play();
            scene.select("host-5");
            for (int i = 0; i < Math.min(40, nodes - 6); i += 3) {
                scene.pulse("host-" + i, SampleGraphs.GATEWAY_ID, ProtocolFamily.values()[i % 8]);
            }
            scene.advanceTo(0.6);
        }, scene);
    }

    private static Built topologyCard(SceneSetup setup) {
        TopologyScene scene = new TopologyScene(setup);
        scene.setCompact(true);
        scene.setGraph(SampleGraphs.network(31, 1, 3));
        StackPane root = new StackPane(scene.node());
        return new Built(root, () -> { }, scene);
    }
}
