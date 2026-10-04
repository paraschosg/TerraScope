package com.terrascope.demo;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.TerminalClosed;
import com.terrascope.core.Events.TerminalCommand;
import com.terrascope.core.Events.TerminalOpened;
import com.terrascope.core.Fx;
import com.terrascope.model.Availability;
import com.terrascope.service.SettingsService;
import com.terrascope.service.TerminalOptions;
import com.terrascope.service.TerminalService;
import com.terrascope.service.TerminalSession;
import javafx.scene.Node;
import javafx.scene.control.TextArea;
import javafx.scene.input.KeyEvent;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntConsumer;

/**
 * Stand-in terminals for sample mode: a read-only monospaced text surface with a PowerShell-like
 * prompt, a short earlier session and canned answers ({@link TerminalScript}). Keys typed into it
 * and {@link TerminalSession#sendText} both type at the prompt. No process is started. Publishes
 * {@code TerminalOpened}, {@code TerminalCommand} and {@code TerminalClosed}. Thread-safe.
 */
final class SampleTerminalService implements TerminalService, AutoCloseable {

    private final EventBus events;
    private final SettingsService settings;
    private final SampleTime time;
    private final TerminalScript script;
    private final List<Session> open = new CopyOnWriteArrayList<>();

    SampleTerminalService(EventBus events, SettingsService settings, SampleTime time, TerminalScript script) {
        this.events = events;
        this.settings = settings;
        this.time = time;
        this.script = script;
    }

    @Override
    public Availability availability() {
        return Availability.ready("Sample terminal");
    }

    @Override
    public TerminalSession open(TerminalOptions options) {
        TerminalOptions chosen = options == null ? TerminalOptions.defaults() : options;
        Session session = new Session(chosen.title().isBlank() ? "Windows PowerShell" : chosen.title());
        open.add(session);
        events.publish(new TerminalOpened(session.id, time.now()));
        return session;
    }

    @Override
    public void closeAll() {
        for (Session session : open) {
            onFx(session::dispose);
        }
    }

    @Override
    public void close() {
        closeAll();
    }

    /** Runs on the JavaFX thread, or right here when the toolkit is not running (tests, shutdown). */
    private static void onFx(Runnable action) {
        try {
            Fx.run(action);
        } catch (IllegalStateException toolkitNotRunning) {
            action.run();
        }
    }

    /** One sample terminal. The node is created on first use on the JavaFX thread. */
    private final class Session implements TerminalSession {
        private final String id = UUID.randomUUID().toString();
        private final String title;
        private final Object lock = new Object();
        private final StringBuilder transcript = new StringBuilder(script.greeting());
        private final StringBuilder input = new StringBuilder();
        private final List<IntConsumer> exitHandlers = new CopyOnWriteArrayList<>();
        private TextArea area;
        private int commands;
        private volatile boolean alive = true;

        Session(String title) {
            this.title = title;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String title() {
            return title;
        }

        @Override
        public Node node() {
            Fx.requireFxThread();
            if (area == null) {
                area = new TextArea();
                area.setEditable(false);
                area.setWrapText(true); // a console wraps long lines instead of scrolling sideways
                area.setFocusTraversable(true);
                area.getStyleClass().add("ts-terminal");
                area.setStyle("-fx-font-family: 'Consolas'; -fx-font-size: " + settings.current().terminalFontSize()
                        + "pt;");
                area.setAccessibleText("Sample terminal");
                area.addEventFilter(KeyEvent.KEY_TYPED, event -> {
                    String character = event.getCharacter();
                    if (!character.isEmpty() && character != KeyEvent.CHAR_UNDEFINED) {
                        sendText(character);
                    }
                    event.consume();
                });
                refresh();
            }
            return area;
        }

        @Override
        public void sendText(String text) {
            if (!alive || text == null) {
                return;
            }
            boolean exited = false;
            synchronized (lock) {
                for (int i = 0; i < text.length() && !exited; i++) {
                    char c = text.charAt(i);
                    if (c == '\r' || c == '\n') {
                        exited = submit();
                    } else if (c == '\b' || c == 0x7F) {
                        if (!input.isEmpty()) {
                            input.setLength(input.length() - 1);
                            transcript.setLength(transcript.length() - 1);
                        }
                    } else if (c >= 0x20) {
                        input.append(c);
                        transcript.append(c);
                    }
                }
            }
            onFx(this::refresh);
            if (exited) {
                onFx(() -> end(0));
            }
        }

        /** Runs the typed line; true when it ends the shell. Holds the lock. */
        private boolean submit() {
            String line = input.toString();
            input.setLength(0);
            transcript.append('\n');
            if (!line.isBlank()) {
                commands++;
                events.publish(new TerminalCommand(id, line, time.now()));
            }
            if (TerminalScript.exits(line)) {
                return true;
            }
            String command = line.trim().toLowerCase(Locale.ROOT);
            if (command.equals("cls") || command.equals("clear") || command.equals("clear-host")) {
                transcript.setLength(0);
            } else {
                transcript.append(script.answer(line));
                if (!line.isBlank()) {
                    transcript.append('\n');
                }
            }
            transcript.append(TerminalScript.PROMPT);
            return false;
        }

        private void refresh() {
            if (area == null) {
                return;
            }
            String text;
            synchronized (lock) {
                text = transcript.toString();
            }
            area.setText(text);
            area.positionCaret(text.length());
            area.setScrollTop(Double.MAX_VALUE);
        }

        @Override
        public void requestFocus() {
            if (area != null) {
                area.requestFocus();
            }
        }

        @Override
        public boolean alive() {
            return alive;
        }

        @Override
        public void onExit(IntConsumer handler) {
            exitHandlers.add(handler);
        }

        @Override
        public void dispose() {
            end(0);
        }

        private void end(int code) {
            if (!alive) {
                return;
            }
            alive = false;
            open.remove(this);
            int count;
            synchronized (lock) {
                count = commands;
            }
            events.publish(new TerminalClosed(id, time.now(), count));
            for (IntConsumer handler : exitHandlers) {
                handler.accept(code);
            }
        }
    }
}
