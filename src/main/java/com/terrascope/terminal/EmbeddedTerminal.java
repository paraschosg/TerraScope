package com.terrascope.terminal;

import com.jediterm.terminal.TerminalCopyPasteHandler;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events.TerminalClosed;
import com.terrascope.core.Events.TerminalCommand;
import com.terrascope.core.Events.TerminalOpened;
import com.terrascope.core.Fx;
import com.terrascope.core.Threads;
import com.terrascope.service.TerminalException;
import com.terrascope.service.TerminalSession;
import javafx.embed.swing.SwingNode;
import javafx.event.EventHandler;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Background;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.lang.System.Logger.Level;
import java.lang.reflect.InvocationTargetException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * One terminal: a shell behind a pseudo console, shown by a Swing widget inside a
 * {@link SwingNode}.
 *
 * <p><b>Life.</b> A terminal is <em>starting</em> from {@code open} until its shell runs, then
 * <em>running</em>. It <em>ends</em> when the shell ends by itself or could not be started: the
 * node keeps showing the last output, or says why the shell did not start, until the terminal is
 * disposed. {@link #dispose()} ends everything and is the only way to release the terminal.
 *
 * <p><b>Events.</b> {@code TerminalOpened} once; {@code TerminalCommand} for every command line
 * {@link CommandLineTap} reconstructs; {@code TerminalClosed} once, when the terminal ends or is
 * disposed, whichever comes first, after the last {@code TerminalCommand}.
 *
 * <p><b>Exit handler.</b> Called at most once, on the JavaFX thread, when the terminal ends: with
 * the exit code of the shell, or with {@link #START_FAILED}. It is not called for a terminal that
 * is disposed while its shell runs, and never after {@link #dispose()}. A handler set after the
 * terminal has ended is called right away.
 */
final class EmbeddedTerminal implements TerminalSession {

    /** Given to the exit handler when the shell could not be started; {@link #node()} says why. */
    static final int START_FAILED = -1;

    /**
     * How often a submitted line is looked at until the shell has displayed it. The shell
     * displays what was typed before Enter, then moves the cursor on: once the cursor has left
     * the line, the line is complete and is read. A fixed wait instead lost the commands sent
     * with {@code sendText} whenever the shell took longer than the wait to echo them.
     */
    private static final Duration ECHO_CHECK = Duration.ofMillis(20);

    /** A line the shell has not moved on from after this long is read as it stands. */
    private static final Duration LONGEST_ECHO = Duration.ofSeconds(5);

    /** A submitted line and when it is read at the latest, in {@link System#nanoTime()}. */
    private record Echoing(SubmittedLine line, long readBy) {
    }

    private static final Dimension SMALLEST = new Dimension(1, 1);
    private static final Dimension PREFERRED = new Dimension(640, 400);
    private static final double NOTICE_PADDING = 12;

    private enum Phase { STARTING, RUNNING, ENDED, DISPOSED }

    private final String id = UUID.randomUUID().toString();
    private final ShellLaunch launch;
    private final TerminalLook look;
    private final TerminalCopyPasteHandler clipboard;
    private final EventBus events;
    private final Clock clock;
    private final Consumer<EmbeddedTerminal> forget;

    private final SwingNode swingNode = new SwingNode();
    private final EventHandler<MouseEvent> focusOnPress = pressed -> requestFocus();
    private final StackPane root = new StackPane(swingNode);
    private final CompletableFuture<Void> released = new CompletableFuture<>();
    private final AtomicReference<TerminalScreen> screen = new AtomicReference<>();

    private final Object lock = new Object();
    private Phase phase = Phase.STARTING;
    private final List<String> typedEarly = new ArrayList<>();
    private final Queue<Echoing> echoing = new ArrayDeque<>();
    private boolean echoWatched;
    private ShellProcess shell;
    private TerminalWidget widget;
    private OptionalInt exitCode = OptionalInt.empty();
    private IntConsumer exitHandler;
    private boolean exitTold;
    private boolean focusWanted;
    private int commandCount;

    /**
     * @param clipboard where copy puts text and paste takes it from
     * @param forget    told once, when the terminal is disposed
     */
    EmbeddedTerminal(ShellLaunch launch, TerminalLook look, TerminalCopyPasteHandler clipboard,
                     EventBus events, Clock clock, Consumer<EmbeddedTerminal> forget) {
        this.launch = launch;
        this.look = look;
        this.clipboard = clipboard;
        this.events = events;
        this.clock = clock;
        this.forget = forget;
        root.setMinSize(0, 0);
        root.setBackground(Background.fill(TerminalPalette.fx(TerminalPalette.BACKGROUND)));
        root.getStyleClass().add("terminal");
        swingNode.addEventHandler(MouseEvent.MOUSE_PRESSED, focusOnPress);
    }

    /** Announces the terminal and starts its shell on a background thread. */
    void open() {
        events.publish(new TerminalOpened(id, clock.instant()));
        Threads.io().execute(this::start);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String title() {
        return launch.title();
    }

    /**
     * A pane that may be given any size, down to nothing. The Swing widget inside reports its
     * current size as its preferred size; wrapped like this, a split pane or tab pane can still
     * make the terminal smaller, and the grid of the shell follows.
     */
    @Override
    public Node node() {
        return root;
    }

    @Override
    public void sendText(String text) {
        Objects.requireNonNull(text, "text");
        synchronized (lock) {
            switch (phase) {
                case STARTING -> typedEarly.add(text);
                case RUNNING -> widget.type(text);
                case ENDED, DISPOSED -> { }
            }
        }
    }

    /** Before the shell runs, the wish is remembered and granted once the terminal can take keys. */
    @Override
    public void requestFocus() {
        TerminalWidget shown;
        synchronized (lock) {
            shown = widget;
            focusWanted = shown == null;
        }
        if (shown != null) {
            Fx.run(() -> {
                swingNode.requestFocus();
                SwingUtilities.invokeLater(shown::requestFocusInWindow);
            });
        }
    }

    /** True from {@code open} until the shell has ended or the terminal was disposed. */
    @Override
    public boolean alive() {
        synchronized (lock) {
            return phase == Phase.STARTING || (phase == Phase.RUNNING && shell.alive());
        }
    }

    @Override
    public void onExit(IntConsumer handler) {
        Objects.requireNonNull(handler, "handler");
        synchronized (lock) {
            exitHandler = handler;
        }
        tellExit();
    }

    /**
     * Returns at once; the shell and what it started are ended on a background thread, see
     * {@link #released()}. May be called from any thread.
     */
    @Override
    public void dispose() {
        ShellProcess running;
        TerminalWidget shown;
        boolean starting;
        boolean open;
        synchronized (lock) {
            if (phase == Phase.DISPOSED) {
                return;
            }
            starting = phase == Phase.STARTING;
            open = phase != Phase.ENDED;
            phase = Phase.DISPOSED;
            running = shell;
            shown = widget;
            typedEarly.clear();
        }
        if (open) {
            closed();
        }
        forget.accept(this);
        if (!starting) {
            Threads.io().execute(() -> release(running, shown));
        }
    }

    /** Completes when a disposed terminal has ended its shell and told its widget to close. */
    CompletableFuture<Void> released() {
        return released;
    }

    /** Shows the look again after its font size changed. Any thread. */
    void lookChanged() {
        SwingUtilities.invokeLater(() -> {
            TerminalWidget shown;
            synchronized (lock) {
                shown = widget;
            }
            if (shown != null) {
                shown.lookChanged();
            }
        });
    }

    /** The widget that shows the shell; empty until the shell runs and after dispose. Use it on the Swing thread. */
    Optional<TerminalWidget> widget() {
        synchronized (lock) {
            return phase == Phase.DISPOSED ? Optional.empty() : Optional.ofNullable(widget);
        }
    }

    /** Scroll-back and screen as text; empty until the shell runs. */
    String text() {
        TerminalScreen current = screen.get();
        return current == null ? "" : current.text();
    }

    private void start() {
        synchronized (lock) {
            if (phase == Phase.DISPOSED) {
                released.complete(null);
                return;
            }
        }
        ShellProcess started;
        try {
            started = ShellProcess.start(launch);
        } catch (TerminalException e) {
            startFailed(e);
            return;
        }
        TerminalWidget shown;
        try {
            shown = show(started);
        } catch (TerminalException e) {
            started.end();
            startFailed(e);
            return;
        }
        boolean wanted;
        boolean focus;
        synchronized (lock) {
            wanted = phase == Phase.STARTING;
            focus = focusWanted;
            if (wanted) {
                shell = started;
                widget = shown;
                phase = Phase.RUNNING;
                typedEarly.forEach(shown::type);
                typedEarly.clear();
            }
        }
        if (!wanted) {
            release(started, shown);
            return;
        }
        if (focus) {
            requestFocus();
        }
        started.exit().thenAccept(this::shellEnded);
    }

    private TerminalWidget show(ShellProcess started) throws TerminalException {
        AtomicReference<TerminalWidget> shown = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                TerminalWidget built = new TerminalWidget(look, clipboard);
                TerminalScreen shows = new TerminalScreen(built.getTerminalTextBuffer(), built.getTerminal());
                CommandLineTap tap = new CommandLineTap(shows::lineAtCursor, clock);
                started.connector().tapInput(bytes -> written(tap, bytes));
                built.setTtyConnector(started.connector());
                built.start();
                JPanel host = new JPanel(new BorderLayout());
                host.setBackground(TerminalPalette.awt(TerminalPalette.BACKGROUND));
                host.setMinimumSize(SMALLEST);
                host.setPreferredSize(PREFERRED);
                host.add(built, BorderLayout.CENTER);
                swingNode.setContent(host);
                screen.set(shows);
                shown.set(built);
            });
        } catch (InvocationTargetException e) {
            throw new TerminalException("The terminal could not be shown", "Close this tab and open a new terminal.",
                    e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TerminalException("The terminal was interrupted while it started",
                    "Close this tab and open a new terminal.", e);
        }
        return shown.get();
    }

    /** On the thread that writes to the shell, before the shell receives the bytes. */
    private void written(CommandLineTap tap, byte[] bytes) {
        tap.written(bytes).ifPresent(line -> {
            synchronized (lock) {
                if (phase != Phase.RUNNING) {
                    return;
                }
                echoing.add(new Echoing(line, System.nanoTime() + LONGEST_ECHO.toNanos()));
                if (echoWatched) {
                    return;
                }
                echoWatched = true;
            }
            watchEcho();
        });
    }

    private void watchEcho() {
        Threads.timer().schedule(() -> Threads.io().execute(this::publishEchoedLines),
                ECHO_CHECK.toMillis(), TimeUnit.MILLISECONDS);
    }

    /**
     * Publishes the submitted lines the shell has moved on from, oldest first, and keeps watching
     * while some are left. A line the shell is still displaying holds back the lines after it. A
     * line with a later one behind it is complete too: the tap only submits a line once the shell
     * has shown a new prompt.
     */
    private void publishEchoedLines() {
        boolean again;
        synchronized (lock) {
            TerminalScreen shows = screen.get();
            Optional<ScreenLine> cursor = shows == null ? Optional.empty() : shows.lineAtCursor();
            long now = System.nanoTime();
            for (Echoing next = echoing.peek(); next != null && (echoing.size() > 1
                    || next.line().shellMovedOn(cursor) || now - next.readBy() >= 0); next = echoing.peek()) {
                echoing.poll();
                publish(next.line());
            }
            again = phase == Phase.RUNNING && !echoing.isEmpty();
            echoWatched = again;
        }
        if (again) {
            watchEcho();
        }
    }

    /** Caller holds the lock, which keeps the commands of one terminal in the order of their Enter. */
    private void publish(SubmittedLine line) {
        line.commandLine().ifPresent(command -> {
            commandCount++;
            events.publish(new TerminalCommand(id, command, line.at()));
        });
    }

    private void closed() {
        synchronized (lock) {
            for (Echoing next = echoing.poll(); next != null; next = echoing.poll()) {
                publish(next.line());
            }
            events.publish(new TerminalClosed(id, clock.instant(), commandCount));
        }
    }

    private void shellEnded(int code) {
        if (end(code)) {
            closed();
            tellExit();
        }
    }

    private void startFailed(TerminalException failure) {
        System.getLogger(EmbeddedTerminal.class.getName())
                .log(Level.WARNING, "Terminal " + id + " did not start: " + failure.getMessage(), failure);
        if (end(START_FAILED)) {
            Fx.run(() -> root.getChildren().setAll(notice(failure)));
            closed();
            tellExit();
        } else {
            released.complete(null);
        }
    }

    /** @return false when the terminal was disposed or had ended before */
    private boolean end(int code) {
        synchronized (lock) {
            if (phase == Phase.DISPOSED || phase == Phase.ENDED) {
                return false;
            }
            phase = Phase.ENDED;
            exitCode = OptionalInt.of(code);
            typedEarly.clear();
            return true;
        }
    }

    private void tellExit() {
        Fx.run(() -> {
            IntConsumer handler;
            int code;
            synchronized (lock) {
                if (exitTold || exitHandler == null || exitCode.isEmpty() || phase == Phase.DISPOSED) {
                    return;
                }
                exitTold = true;
                handler = exitHandler;
                code = exitCode.getAsInt();
            }
            handler.accept(code);
        });
    }

    /**
     * Ends the shell and lets go of the widget and the node. JavaFX 25 keeps the Swing frame of a
     * SwingNode that left its scene before its content was cleared in a static table until the
     * SwingNode itself is collected, and its window keeps the SwingNode until the window hides
     * ({@link SwingNodeRelease}). The widget is therefore taken out of that frame, the connector
     * forgets this terminal, and the node lets go of this terminal and of its window, so that a
     * closed terminal is collected while the main window stays open.
     */
    private void release(ShellProcess running, TerminalWidget shown) {
        try {
            if (running != null) {
                running.connector().tapInput(bytes -> { });
                running.end();
            }
            if (shown != null) {
                SwingUtilities.invokeLater(() -> {
                    shown.close();
                    if (shown.getParent() != null) {
                        shown.getParent().remove(shown);
                    }
                    swingNode.setContent(null);
                    Fx.later(() -> {
                        swingNode.removeEventHandler(MouseEvent.MOUSE_PRESSED, focusOnPress);
                        SwingNodeRelease.forgetWindow(swingNode);
                    });
                });
            }
        } finally {
            released.complete(null);
        }
    }

    private static Node notice(TerminalException failure) {
        Label what = new Label(failure.getMessage());
        what.setTextFill(TerminalPalette.fx(TerminalPalette.NOTICE_TEXT));
        what.setWrapText(true);
        Label advice = new Label(failure.advice());
        advice.setTextFill(TerminalPalette.fx(TerminalPalette.NOTICE_ADVICE));
        advice.setWrapText(true);
        VBox notice = new VBox(what, advice);
        notice.setAlignment(Pos.TOP_LEFT);
        notice.setPadding(new Insets(NOTICE_PADDING));
        return notice;
    }
}
