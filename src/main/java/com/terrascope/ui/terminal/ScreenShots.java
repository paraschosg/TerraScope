package com.terrascope.ui.terminal;

import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.model.Availability;
import com.terrascope.service.TerminalService;
import com.terrascope.ui.history.ShotSupport;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.function.Consumer;

/** Snapshot shots of the Terminal screen (DESIGN §F6). */
public final class ScreenShots {

    private static final Duration WAIT = Duration.ofSeconds(20);

    private ScreenShots() {
    }

    public static void register() {
        Shots.register("terminal-ready", 1440, 900, then(view -> { }));
        Shots.register("terminal-device", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                MainShell shell = ShotSupport.shell(c, ViewIds.TERMINAL);
                shell.show(ViewIds.TERMINAL, new NavRequest.TerminalForDevice("192.168.1.10",
                        "Test-NetConnection 192.168.1.10"));
                return shell.node();
            }

            public void prepare(ShotContext c) {
                ready(c);
            }
        });
        Shots.register("terminal-tabs", 1440, 900, then(view -> {
            view.accept(new NavRequest.TerminalForDevice("192.168.1.77", ""));
            view.insertFirst(1, 1);
        }));
        Shots.register("terminal-recorded", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.TERMINAL).node();
            }

            public void prepare(ShotContext c) throws Exception {
                ready(c);
                var settings = c.app().settings();
                settings.update(settings.current().toBuilder().recordTerminalCommands(true).build());
                c.settle();
                c.waitUntil(() -> view().recordingText().equals(TerminalView.RECORDED), WAIT);
            }
        });
        Shots.register("terminal-no-terminal", 1440, 900, then(TerminalView::closeActive));
        Shots.register("terminal-panel-closed", 1440, 900, then(view ->
                view.handle(com.terrascope.ui.shell.Command.TOGGLE_PANEL)));
        Shots.register("terminal-small", 1100, 700, then(view -> view.accept(
                new NavRequest.RunInTerminal("Get-NetNeighbor -AddressFamily IPv4", true))));
        Shots.register("terminal-unavailable", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.TERMINAL, b -> b.terminals(missing(c.app().terminals()))).node();
            }

            public void prepare(ShotContext c) {
                ready(c);
            }
        });
        Shots.register("terminal-loading", 1440, 900, c -> ShotSupport.shell(c, ViewIds.TERMINAL,
                b -> b.terminals(ShotSupport.slow(c, TerminalService.class, c.app().terminals()))).node());
    }

    private static TerminalService missing(TerminalService base) {
        return (TerminalService) Proxy.newProxyInstance(ScreenShots.class.getClassLoader(),
                new Class<?>[] {TerminalService.class}, (proxy, method, args) -> {
                    if (method.getName().equals("availability")) {
                        return Availability.missing("Windows PowerShell was not found",
                                "C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe does not exist.",
                                "Set the path in Settings, Engines.");
                    }
                    return method.invoke(base, args);
                });
    }

    private static Shot then(Consumer<TerminalView> action) {
        return new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.TERMINAL).node();
            }

            public void prepare(ShotContext c) {
                ready(c);
                c.fx(() -> {
                    action.accept(view());
                    return null;
                });
                c.pause(Duration.ofMillis(300));
            }
        };
    }

    private static TerminalView view() {
        return (TerminalView) ShotSupport.last().view(ViewIds.TERMINAL).orElseThrow();
    }

    private static void ready(ShotContext c) {
        c.waitUntil(() -> view().ready(), WAIT);
        c.pause(Duration.ofMillis(300));
    }
}
