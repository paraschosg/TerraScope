package com.terrascope.ui.history;

import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.service.InventoryService;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.time.Duration;
import java.util.function.Consumer;

/** Snapshot shots of the History & Devices screen (DESIGN §F7). */
public final class ScreenShots {

    private static final Duration WAIT = Duration.ofSeconds(20);

    private ScreenShots() {
    }

    public static void register() {
        Shots.register("history-devices", 1440, 900, plain(view -> { }));
        Shots.register("history-device", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                MainShell shell = ShotSupport.shell(c, ViewIds.HISTORY);
                shell.show(ViewIds.HISTORY, new NavRequest.ShowDevice("192.168.1.77"));
                return shell.node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.waitUntil(() -> view().detailOpen(), WAIT);
                c.pause(Duration.ofMillis(400));
            }
        });
        Shots.register("history-search", 1440, 900, plain(view -> view.search("nas")));
        Shots.register("history-no-match", 1440, 900, plain(view -> view.search("brother")));
        Shots.register("history-scans", 1440, 900, plain(view -> view.showKind(HistoryView.Kind.SCANS)));
        Shots.register("history-scan", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.HISTORY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    view().showKind(HistoryView.Kind.SCANS);
                    return null;
                });
                waitLoaded(c);
                c.fx(() -> {
                    view().selectFirst();
                    return null;
                });
                c.pause(Duration.ofMillis(600));
                c.fx(() -> view().compareOpenScan());
                c.pause(Duration.ofMillis(600));
            }
        });
        Shots.register("history-captures", 1440, 900, plain(view -> view.showKind(HistoryView.Kind.CAPTURES)));
        Shots.register("history-capture", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.HISTORY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    view().showKind(HistoryView.Kind.CAPTURES);
                    return null;
                });
                waitLoaded(c);
                c.fx(() -> {
                    view().selectFirst();
                    return null;
                });
                c.pause(Duration.ofMillis(500));
            }
        });
        Shots.register("history-small", 1100, 700, new Shot() {
            public Node build(ShotContext c) {
                MainShell shell = ShotSupport.shell(c, ViewIds.HISTORY);
                shell.show(ViewIds.HISTORY, new NavRequest.ShowDevice("192.168.1.10"));
                return shell.node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.waitUntil(() -> view().detailOpen(), WAIT);
                c.pause(Duration.ofMillis(400));
            }
        });
        Shots.register("history-empty", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.HISTORY, b -> b.inventory(ShotSupport.emptyInventory())).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
            }
        });
        Shots.register("history-error", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.HISTORY, b -> b.inventory(ShotSupport.failingInventory())).node();
            }

            public void prepare(ShotContext c) {
                c.pause(Duration.ofMillis(600));
            }
        });
        Shots.register("history-loading", 1440, 900, c -> ShotSupport.shell(c, ViewIds.HISTORY,
                b -> b.inventory(ShotSupport.slow(c, InventoryService.class, c.app().inventory()))).node());
    }

    private static Shot plain(Consumer<HistoryView> then) {
        return new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.HISTORY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    then.accept(view());
                    return null;
                });
                waitLoaded(c);
            }
        };
    }

    private static HistoryView view() {
        return (HistoryView) ShotSupport.last().view(ViewIds.HISTORY).orElseThrow();
    }

    private static void waitLoaded(ShotContext c) {
        c.waitUntil(() -> view().loaded(), WAIT);
        c.pause(Duration.ofMillis(300));
    }
}
