package com.terrascope.terminal;

import com.terrascope.core.EventBus;
import com.terrascope.model.account.UserSettings;
import com.terrascope.service.TerminalException;
import com.terrascope.service.TerminalOptions;
import com.terrascope.service.TerminalSession;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Opens a window with one terminal and closes it by itself, the way the app does: the module is
 * closed, then JavaFX exits, and nothing calls {@code System.exit}. For trying the terminal by
 * hand and for {@link TerminalOnScreenTest}.
 *
 * <p>Arguments: the number of seconds the window stays open (default 30), then optionally a
 * command line typed into the terminal at once. Prints {@code PID <pid>} for every process the
 * JVM has started once the shell (and the command) run, then {@code READY}, and
 * {@code EXIT <code>} if the shell ends by itself.
 *
 * <p>Run with {@code --enable-native-access=ALL-UNNAMED} and the test class path; TerraScope's
 * home is under {@code target} unless {@code -Dterrascope.home} says otherwise.
 */
public final class TerminalWindowMain {

    private static final double WIDTH = 900;
    private static final double HEIGHT = 560;

    private TerminalWindowMain() {
    }

    public static void main(String[] args) {
        long seconds = args.length > 0 ? Long.parseLong(args[0]) : 30;
        String command = args.length > 1 ? args[1] : "";
        TestComputer.keepFilesInTarget();
        EventBus events = new EventBus();
        TerminalModule module = TerminalModule.create(events, new FixedSettings(events, UserSettings.defaults()));
        Platform.startup(() -> show(module, events, seconds, command));
        Thread announcer = new Thread(() -> announceProcesses(command.isBlank() ? 2 : 3), "announce-processes");
        announcer.setDaemon(true);
        announcer.start();
    }

    private static void show(TerminalModule module, EventBus events, long seconds, String command) {
        TerminalSession terminal;
        try {
            terminal = module.terminals().open(TerminalOptions.defaults());
        } catch (TerminalException e) {
            System.out.println("FAILED " + e.getMessage() + " " + e.advice());
            Platform.exit();
            return;
        }
        terminal.onExit(code -> System.out.println("EXIT " + code));
        if (!command.isBlank()) {
            terminal.sendText(command + "\r");
        }
        Label notice = new Label("TerraScope terminal - closes by itself after " + seconds + " s");
        notice.setPadding(new Insets(8, 12, 8, 12));
        BorderPane root = new BorderPane(terminal.node());
        root.setTop(notice);
        Stage stage = new Stage();
        stage.setTitle(terminal.title());
        stage.setScene(new Scene(root, WIDTH, HEIGHT));
        stage.show();
        terminal.requestFocus();

        PauseTransition life = new PauseTransition(Duration.seconds(seconds));
        life.setOnFinished(finished -> {
            stage.close();
            module.close();
            events.close();
            Platform.exit();
        });
        life.play();
    }

    private static void announceProcesses(int expected) {
        TestComputer.within(java.time.Duration.ofSeconds(30),
                () -> ProcessHandle.current().descendants().count() >= expected);
        ProcessHandle.current().descendants().forEach(process ->
                System.out.println("PID " + process.pid() + " " + process.info().command().orElse("?")));
        System.out.println("READY");
        System.out.flush();
    }
}
