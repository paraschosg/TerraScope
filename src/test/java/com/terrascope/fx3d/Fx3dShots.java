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
import com.terrascope.model.capture.FlowSample;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;

/**
 * Renders the scenes at the sizes of docs/DESIGN.md to {@code target/shots/*.png}, without a
 * window: every shot as designed, with reduced motion and in the 2D fallback.
 *
 * <pre>
 *   Fx3dShots [output directory] [name filter]
 * </pre>
 *
 * With {@code -Dfx3d.shots.detect=true -Dprism.order=sw} the 3D shots show the fallback this
 * computer would choose without 3D.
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

    /** Set to true, the shots that ask for 3D get what this computer offers, as the app would. */
    static final String DETECT_PROPERTY = "fx3d.shots.detect";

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
        RenderMode spatial = Boolean.getBoolean(DETECT_PROPERTY) ? RenderMode.detect() : RenderMode.SPATIAL;
        SceneSetup setup = setup(variant == Variant.FLAT ? RenderMode.FLAT : spatial);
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
        shots.add(new Shot("topology_orbit_low", 1100, 760, setup -> orbited(setup, 600, -80)));
        shots.add(new Shot("topology_orbit_top", 1100, 760, setup -> orbited(setup, -300, 200)));
        shots.add(new Shot("hero", 1440, 900, Fx3dShots::hero));
        shots.add(new Shot("radar_idle", 336, 220, setup -> radar(setup, RadarState.IDLE)));
        shots.add(new Shot("radar_scanning", 336, 220, setup -> radar(setup, RadarState.SCANNING)));
        shots.add(new Shot("radar_finished", 336, 220, setup -> radar(setup, RadarState.FINISHED)));
        shots.add(new Shot("radar_large", 1100, 700, setup -> radar(setup, RadarState.SCANNING)));
        shots.add(new Shot("traffic_idle", 328, 240, setup -> traffic(setup, false)));
        shots.add(new Shot("traffic_busy", 328, 240, setup -> traffic(setup, true)));
        shots.add(new Shot("traffic_large", 900, 640, setup -> traffic(setup, true)));
        return shots;
    }

    private static Built hero(SceneSetup setup) {
        HeroScene scene = new HeroScene(setup);
        VBox card = new VBox(8);
        card.setStyle("-fx-background-color: white; -fx-background-radius: 8; -fx-border-color: #E2DED6;"
                + " -fx-border-radius: 8; -fx-padding: 32;");
        card.setMaxSize(360, Region.USE_PREF_SIZE);
        card.setPrefWidth(360);
        Label brand = new Label("TerraScope");
        brand.setStyle("-fx-font-family: 'Segoe UI Semilight'; -fx-font-size: 30px; -fx-text-fill: #211F1B;");
        Label user = new Label("USERNAME");
        Label password = new Label("PASSWORD");
        for (Label label : List.of(user, password)) {
            label.setStyle("-fx-font-family: 'Segoe UI Semibold'; -fx-font-size: 11px; -fx-text-fill: #6A655D;");
        }
        TextField name = new TextField("alex");
        PasswordField secret = new PasswordField();
        Button signIn = new Button("Sign in");
        signIn.setMaxWidth(Double.MAX_VALUE);
        signIn.setStyle("-fx-background-color: #A04A2C; -fx-text-fill: white; -fx-font-family: 'Segoe UI Semibold';"
                + " -fx-pref-height: 40;");
        Label note = new Label("Your account stays on this computer.");
        note.setStyle("-fx-font-size: 12px; -fx-text-fill: #6A655D;");
        card.getChildren().addAll(brand, user, name, password, secret, signIn, note);
        StackPane.setAlignment(card, Pos.CENTER_RIGHT);
        StackPane.setMargin(card, new Insets(0, 96, 0, 0));
        StackPane root = new StackPane(scene.node(), card);
        return new Built(root, () -> {
            scene.play();
            scene.advanceTo(3);
        }, scene);
    }

    private enum RadarState { IDLE, SCANNING, FINISHED }

    private static Built radar(SceneSetup setup, RadarState state) {
        ScanProgressScene scene = new ScanProgressScene(setup);
        StackPane root = new StackPane(scene.node());
        return new Built(root, () -> {
            if (state == RadarState.IDLE) {
                return;
            }
            scene.play();
            scene.setScanning(true);
            Random random = new Random(5);
            int hosts = state == RadarState.SCANNING ? 25 : 31;
            for (int i = 0; i < hosts; i++) {
                scene.advanceTo(i * 0.2);
                int last = 1 + random.nextInt(254);
                scene.hostFound("192.168.1." + last, i % 4 == 0 ? "desk-pc-" + i : null,
                        random.nextInt(14), i % 6 == 2 || i == hosts - 1);
            }
            scene.setProgress(state == RadarState.SCANNING ? 0.4 : 1);
            scene.select(state == RadarState.SCANNING ? null : "192.168.1." + (1 + new Random(5).nextInt(254)));
            if (state == RadarState.FINISHED) {
                scene.setScanning(false);
            }
            scene.advanceTo(hosts * 0.2 + 0.25);
        }, scene);
    }

    private static Built traffic(SceneSetup setup, boolean busy) {
        TrafficScene scene = new TrafficScene(setup);
        scene.setLocalAddresses(List.of("192.168.1.42", "fe80::1c2a:3bff:fe4d:5e6f"));
        StackPane root = new StackPane(scene.node());
        return new Built(root, () -> {
            scene.play();
            if (!busy) {
                return;
            }
            Random random = new Random(9);
            List<FlowSample> flows = new ArrayList<>();
            ProtocolFamily[] families = ProtocolFamily.values();
            for (int peer = 0; peer < 46; peer++) {
                String address = peer % 3 == 0
                        ? "192.168.1." + (2 + peer)
                        : (peer % 2 == 0 ? "142.250." : "13.107.") + (peer * 7 % 250) + "." + (10 + peer);
                long bytes = (long) (2000 * Math.pow(1.25, 46 - peer) * (0.5 + random.nextDouble()));
                boolean outgoing = random.nextBoolean();
                flows.add(new FlowSample(outgoing ? "192.168.1.42" : address, outgoing ? address : "192.168.1.42",
                        families[random.nextInt(families.length)], 1 + random.nextInt(40), bytes));
            }
            flows.add(new FlowSample("192.168.1.9", "224.0.0.251", ProtocolFamily.NAMES, 2, 400));
            scene.tick(flows);
            scene.advanceTo(0.3);
        }, scene);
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

    /** The map of 150 nodes after a drag of this many pixels, to judge translucency from other angles. */
    private static Built orbited(SceneSetup setup, double right, double down) {
        Built built = topology(setup, 150);
        TopologyScene scene = (TopologyScene) built.scene();
        return new Built(built.root(), () -> {
            built.atMoment().run();
            scene.map().dragged(right, down);
            scene.map().hovered("host-9");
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
