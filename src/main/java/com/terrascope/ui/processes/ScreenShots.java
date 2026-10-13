package com.terrascope.ui.processes;

import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.service.ProcessService;
import com.terrascope.ui.history.ShotSupport;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.time.Duration;
import java.util.function.Consumer;

/** Snapshot shots of the Processes screen. */
public final class ScreenShots {

    private static final Duration WAIT = Duration.ofSeconds(20);

    private ScreenShots() {
    }

    public static void register() {
        loaded("processes-list", 1440, 900, view -> {
        });
        loaded("processes-findings", 1440, 900, view -> view.showAll(true));
        loaded("processes-grouped", 1440, 900, view -> view.group(true));
        loaded("processes-detail", 1440, 900, view -> view.selectPid(7380));
        loaded("processes-network", 1440, 900, view -> view.selectPid(7420));
        loaded("processes-performance", 1440, 900, view -> view.tab(ProcessesView.Tab.PERFORMANCE));
        loaded("processes-performance-network", 1440, 900, view -> {
            view.tab(ProcessesView.Tab.PERFORMANCE);
            view.performance().select(PerformancePane.Resource.NETWORK);
        });
        loaded("processes-small", 1100, 700, view -> view.selectPid(6100));
        Shots.register("processes-unavailable", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.PROCESSES, b -> b.processes(ProcessService.absent())).node();
            }

            public void prepare(ShotContext c) {
                c.waitUntil(() -> c.fx(() -> view(c).body().getState() == StatePane.State.EMPTY), WAIT);
                c.pause(Duration.ofMillis(300));
            }
        });
    }

    private static void loaded(String name, int width, int height, Consumer<ProcessesView> then) {
        Shots.register(name, width, height, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.PROCESSES, b -> b).node();
            }

            public void prepare(ShotContext c) {
                c.waitUntil(() -> c.fx(() -> view(c).loaded()), WAIT);
                c.pause(Duration.ofMillis(600));
                c.fx(() -> {
                    then.accept(view(c));
                    return null;
                });
                c.pause(Duration.ofMillis(600));
            }
        });
    }

    private static ProcessesView view(ShotContext c) {
        MainShell shell = ShotSupport.last();
        return c.fx(() -> (ProcessesView) shell.view(ViewIds.PROCESSES).orElseThrow());
    }
}
