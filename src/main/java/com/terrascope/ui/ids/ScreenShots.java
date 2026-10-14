package com.terrascope.ui.ids;

import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.model.ids.IdsAlert;
import com.terrascope.ui.history.ShotSupport;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.time.Duration;
import java.util.function.Consumer;

/** Snapshot shots of the Intrusion detection screen. */
public final class ScreenShots {

    private static final Duration WAIT = Duration.ofSeconds(30);

    private ScreenShots() {
    }

    public static void register() {
        shot("ids-empty", 1440, 900, false, view -> {
        });
        shot("ids-watching", 1440, 900, true, view -> {
        });
        shot("ids-alert", 1440, 900, true, view -> view.shownAlerts().stream()
                .filter(a -> a.severity() == IdsAlert.Severity.HIGH).findFirst()
                .ifPresent(a -> view.select(a.key())));
        shot("ids-password", 1440, 900, true, view -> view.shownAlerts().stream()
                .filter(a -> a.sid() == 8_000_010).findFirst().ifPresent(a -> view.select(a.key())));
        shot("ids-rules", 1440, 900, false, view -> view.page(IdsView.Page.RULES));
        shot("ids-small", 1100, 700, true, view -> {
        });
    }

    private static void shot(String name, int width, int height, boolean watch, Consumer<IdsView> then) {
        Shots.register(name, width, height, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.IDS, b -> b).node();
            }

            public void prepare(ShotContext c) {
                c.pause(Duration.ofMillis(500));
                if (watch) {
                    c.fx(() -> {
                        view(c).start();
                        return null;
                    });
                    // Sample time is manual in shots: move it on until the sample script has played out.
                    for (int i = 0; i < 20 && c.fx(() -> view(c).shownAlerts().size()) < 8; i++) {
                        c.advance(Duration.ofSeconds(1));
                        c.pause(Duration.ofMillis(100));
                    }
                    c.waitUntil(() -> c.fx(() -> view(c).shownAlerts().size() >= 8), WAIT);
                }
                c.fx(() -> {
                    then.accept(view(c));
                    return null;
                });
                c.pause(Duration.ofMillis(700));
            }
        });
    }

    private static IdsView view(ShotContext c) {
        MainShell shell = ShotSupport.last();
        return c.fx(() -> (IdsView) shell.view(ViewIds.IDS).orElseThrow());
    }
}
