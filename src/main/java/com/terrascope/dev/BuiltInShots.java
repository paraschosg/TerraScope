package com.terrascope.dev;

import com.terrascope.App;
import com.terrascope.ui.auth.SignInView;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.Screen;
import com.terrascope.ui.shell.ShellToasts;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The foundation's own shots: the kit gallery ({@code kit-*}), the shell around every screen
 * signed in as the sample user ({@code shell-*}), sign-in, a dialog, toasts, and the states the
 * shell must survive (a screen that fails, a scan and a capture running, a failed start).
 */
final class BuiltInShots {

    private BuiltInShots() {
    }

    static void register() {
        KitGallery.register();
        for (Screen screen : Screen.ALL) {
            Shots.register("shell-" + screen.id(), 1440, 900, c -> c.shell(screen.id()).node());
        }
        Shots.register("shell-collapsed", 1100, 700, c -> c.shell(ViewIds.HISTORY).node());
        Shots.register("shell-scanning", 1440, 900, new Shot() {
            @Override
            public Node build(ShotContext c) {
                return c.shell(ViewIds.SCANNER).node();
            }

            @Override
            public void prepare(ShotContext c) throws Exception {
                c.startSampleScan("192.168.1.0/24");
                c.advance(Duration.ofSeconds(3));
                c.pause(Duration.ofMillis(1100));
            }
        });
        Shots.register("shell-capturing", 1100, 700, new Shot() {
            @Override
            public Node build(ShotContext c) {
                // A capture started behind the screens shows on the status bar; the Capture screen only
                // shows captures it started itself, so the dashboard is in front.
                return c.shell(ViewIds.DASHBOARD).node();
            }

            @Override
            public void prepare(ShotContext c) throws Exception {
                c.startSampleCapture();
                c.advance(Duration.ofSeconds(5));
                c.pause(Duration.ofMillis(1100));
            }
        });
        Shots.register("shell-failing-screen", 1440, 900, c -> {
            List<Screen> screens = new ArrayList<>(Screen.ALL);
            screens.set(0, new Screen(ViewIds.DASHBOARD, "Dashboard", Screen.ALL.getFirst().icon(), ui -> {
                throw new IllegalStateException("Simulated failure in the dashboard constructor");
            }));
            return c.shell(ViewIds.DASHBOARD, screens).node();
        });
        Shots.register("signin", 1440, 900, c -> {
            c.samples(false);
            SignInView view = new SignInView(c.app());
            c.onClose(view::dispose);
            StackPane root = new StackPane(view.node());
            root.getStyleClass().add("ts-startup");
            view.onShown();
            return root;
        });
        Shots.register("dialog", 1440, 900, c -> {
            MainShell shell = c.shell(ViewIds.DASHBOARD);
            DialogBox box = new DialogBox("Scan a public address?")
                    .text("203.0.113.10 is on the public internet, not on your local network. "
                            + "Continue only if this address is yours or you have permission to test it.");
            box.cancel("Cancel");
            box.confirm("Scan 203.0.113.10", () -> { });
            box.show(shell.ui().dialogs(), true);
            return shell.node();
        });
        Shots.register("toasts", 1440, 900, c -> {
            MainShell shell = c.shell(ViewIds.DASHBOARD);
            ShellToasts toasts = shell.toasts();
            toasts.info("Opened capture file home-office.pcapng.");
            toasts.success("Scan finished. 31 devices, 3 new.");
            toasts.warning("Capture stopped at 1 000 000 packets.");
            toasts.error("The capture file could not be opened.", "Check that it is a .pcap or .pcapng file, then try again.");
            return shell.node();
        });
        Shots.register("startup-problem", 1100, 700, c -> App.startupProblem(
                new IllegalStateException("The database is locked by another program"), () -> { }, () -> { }));
    }
}
