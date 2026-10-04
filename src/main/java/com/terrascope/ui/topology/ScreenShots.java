package com.terrascope.ui.topology;

import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.service.InventoryService;
import com.terrascope.ui.history.ShotSupport;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.time.Duration;

/** Snapshot shots of the Topology screen (DESIGN §F5). */
public final class ScreenShots {

    private static final Duration WAIT = Duration.ofSeconds(20);

    private ScreenShots() {
    }

    public static void register() {
        Shots.register("topology-populated", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.TOPOLOGY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
            }
        });
        Shots.register("topology-device", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                MainShell shell = ShotSupport.shell(c, ViewIds.TOPOLOGY);
                shell.show(ViewIds.TOPOLOGY, new NavRequest.ShowDevice("192.168.1.10"));
                return shell.node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.waitUntil(() -> view(c).detailOpen(), WAIT);
                c.pause(Duration.ofMillis(400));
            }
        });
        Shots.register("topology-labels-all", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.TOPOLOGY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    view(c).labelsControl().setValue(com.terrascope.fx3d.TopologyScene.LabelMode.ALL);
                    view(c).selectNode(MapModel.YOU);
                    return null;
                });
                c.pause(Duration.ofMillis(400));
            }
        });
        Shots.register("topology-group", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.TOPOLOGY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    TopologyView view = view(c);
                    String hub = view.model().graph().nodes().stream()
                            .filter(n -> MapModel.isGroup(n.id())).map(n -> n.id()).findFirst()
                            .orElse(MapModel.AGGREGATE_PREFIX + "192.168.1.0/24");
                    view.selectNode(hub);
                    return null;
                });
                c.pause(Duration.ofMillis(400));
            }
        });
        Shots.register("topology-capturing", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.TOPOLOGY).node();
            }

            public void prepare(ShotContext c) throws Exception {
                waitLoaded(c);
                c.startSampleCapture();
                // Off screen the map gets no frames: its clock moves with sample time so pulses fly.
                double sceneTime = 0;
                for (int step = 0; step < 30; step++) {
                    c.advance(Duration.ofMillis(100));
                    sceneTime += 0.1;
                    double at = sceneTime;
                    c.fx(() -> {
                        view(c).scene().advanceTo(at);
                        return null;
                    });
                }
                c.pause(Duration.ofMillis(1100));
            }
        });
        Shots.register("topology-small", 1100, 700, new Shot() {
            public Node build(ShotContext c) {
                MainShell shell = ShotSupport.shell(c, ViewIds.TOPOLOGY);
                shell.show(ViewIds.TOPOLOGY, new NavRequest.ShowDevice("192.168.1.77"));
                return shell.node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.waitUntil(() -> view(c).detailOpen(), WAIT);
                c.pause(Duration.ofMillis(400));
            }
        });
        Shots.register("topology-small-list", 1100, 700, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.TOPOLOGY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
            }
        });
        Shots.register("topology-empty", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.TOPOLOGY, b -> b.inventory(ShotSupport.emptyInventory())).node();
            }

            public void prepare(ShotContext c) {
                c.pause(Duration.ofMillis(600));
            }
        });
        Shots.register("topology-error", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.TOPOLOGY, b -> b.inventory(ShotSupport.failingInventory())).node();
            }

            public void prepare(ShotContext c) {
                c.pause(Duration.ofMillis(600));
            }
        });
        Shots.register("topology-loading", 1440, 900, c -> ShotSupport.shell(c, ViewIds.TOPOLOGY,
                b -> b.inventory(ShotSupport.slow(c, InventoryService.class, c.app().inventory()))).node());
    }

    private static TopologyView view(ShotContext c) {
        return c.fx(() -> (TopologyView) ShotSupport.last().view(ViewIds.TOPOLOGY).orElseThrow());
    }

    private static void waitLoaded(ShotContext c) {
        c.waitUntil(() -> view(c).loaded(), WAIT);
        c.pause(Duration.ofMillis(300));
    }

}
