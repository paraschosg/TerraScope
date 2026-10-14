package com.terrascope.ui.dashboard;

import com.terrascope.core.AppContext;
import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.model.insights.Period;
import com.terrascope.service.AccountException;
import com.terrascope.ui.kit.Problem;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.time.Duration;
import java.util.function.Consumer;

/** Snapshot shots of the dashboard (DESIGN §F2, §J). */
public final class ScreenShots {

    private ScreenShots() {
    }

    public static void register() {
        Shots.register("dashboard-populated", 1440, 900, new DashboardShot(null));
        Shots.register("dashboard-7-days", 1440, 900, new DashboardShot(v -> v.period().setValue(Period.LAST_7_DAYS)));
        Shots.register("dashboard-small", 1100, 700, new DashboardShot(null));
        Shots.register("dashboard-heatmap", 1440, 1240, new DashboardShot(null));
        Shots.register("dashboard-loading", 1440, 900, new DashboardShot(v -> v.body().showLoading("Loading your dashboard")));
        Shots.register("dashboard-error", 1440, 900, new DashboardShot(v -> v.failed(
                Problem.of(new AccountException(AccountException.Kind.STORAGE,
                        "Your records could not be read.", "Close TerraScope and open it again.")))));
        Shots.register("dashboard-first-run", 1440, 900, new Shot() {
            private MainShell shell;

            @Override
            public Node build(ShotContext c) throws Exception {
                c.samples(false);
                AppContext app = c.app();
                app.accounts().register("sam", "Sam Okafor", "granite-Harbour-41".toCharArray());
                app.accounts().signIn("sam", "granite-Harbour-41".toCharArray());
                app.accounts().acknowledgeAuthorizedUse();
                shell = c.shell(ViewIds.DASHBOARD);
                return shell.node();
            }

            @Override
            public void prepare(ShotContext c) {
                c.waitUntil(() -> view(shell).everLoaded(), Duration.ofSeconds(20));
            }
        });
    }

    private static DashboardView view(MainShell shell) {
        return (DashboardView) shell.view(ViewIds.DASHBOARD).orElseThrow();
    }

    /** The dashboard of the sample user once both loads are in, then {@code after} on the JavaFX thread. */
    private static final class DashboardShot implements Shot {
        private final Consumer<DashboardView> after;
        private MainShell shell;

        DashboardShot(Consumer<DashboardView> after) {
            this.after = after;
        }

        @Override
        public Node build(ShotContext c) {
            shell = c.shell(ViewIds.DASHBOARD);
            return shell.node();
        }

        @Override
        public void prepare(ShotContext c) {
            c.waitUntil(() -> view(shell).everLoaded()
                    && view(shell).mapCard().body().getState() == com.terrascope.ui.kit.StatePane.State.CONTENT,
                    Duration.ofSeconds(20));
            if (after != null) {
                c.fx(() -> {
                    after.accept(view(shell));
                    return null;
                });
                c.waitUntil(() -> view(shell).everLoaded(), Duration.ofSeconds(20));
                c.pause(Duration.ofMillis(300));
            }
        }
    }
}
