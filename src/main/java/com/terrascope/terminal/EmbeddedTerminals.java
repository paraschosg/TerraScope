package com.terrascope.terminal;

import com.jediterm.terminal.TerminalCopyPasteHandler;
import com.terrascope.core.EventBus;
import com.terrascope.core.Fx;
import com.terrascope.core.Threads;
import com.terrascope.model.Availability;
import com.terrascope.model.account.UserSettings;
import com.terrascope.service.SettingsService;
import com.terrascope.service.TerminalException;
import com.terrascope.service.TerminalOptions;
import com.terrascope.service.TerminalService;
import com.terrascope.service.TerminalSession;
import com.terrascope.terminal.ShellSearch.Missing;

import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The terminals of the running app. Thread-safe, except that {@link #open} belongs on the
 * JavaFX thread.
 *
 * <p>Looking for the shell reads file attributes. That happens on a background thread;
 * {@link #open} and {@link #availability} wait for the answer, which comes at once from a local
 * drive, and give up after {@value #SECONDS_FOR_A_DRIVE_TO_ANSWER} seconds.
 */
final class EmbeddedTerminals implements TerminalService {

    static final int SECONDS_FOR_A_DRIVE_TO_ANSWER = 2;

    private static final Duration PATIENCE_WHEN_CLOSING = Duration.ofSeconds(5);

    private final EventBus events;
    private final SettingsService settings;
    private final Clock clock;
    private final ShellLocator shells;
    private final TerminalCopyPasteHandler clipboard;
    private final TerminalLook look;
    private final Map<String, EmbeddedTerminal> open = new ConcurrentHashMap<>();
    private volatile boolean closed;

    EmbeddedTerminals(EventBus events, SettingsService settings, Clock clock, ShellLocator shells,
                      TerminalCopyPasteHandler clipboard) {
        this.events = events;
        this.settings = settings;
        this.clock = clock;
        this.shells = shells;
        this.clipboard = clipboard;
        this.look = new TerminalLook(settings.current().terminalFontSize());
    }

    /** Whether the shell of the settings, or else Windows PowerShell, can be found right now. */
    @Override
    public Availability availability() {
        return search("", settings.current().terminalShell()).availability();
    }

    /**
     * @throws TerminalException     when no shell can be found, an environment variable of the
     *                               options cannot be set, or the app is closing; a shell that
     *                               is found but then does not start ends the terminal instead,
     *                               see {@link EmbeddedTerminal}
     * @throws IllegalStateException when called on another thread than the JavaFX thread
     */
    @Override
    public TerminalSession open(TerminalOptions options) throws TerminalException {
        Objects.requireNonNull(options, "options");
        Fx.requireFxThread();
        requireOpen();
        UserSettings current = settings.current();
        Shell shell = search(options.shell(), current.terminalShell()).shellOrThrow();
        ShellLaunch launch = ShellLaunch.plan(shell, options, System.getenv(),
                Path.of(System.getProperty("user.home")));
        look.fontSize(current.terminalFontSize());
        EmbeddedTerminal terminal = new EmbeddedTerminal(launch, look, clipboard, events, clock,
                disposed -> open.remove(disposed.id()));
        open.put(terminal.id(), terminal);
        terminal.open();
        if (closed) {
            terminal.dispose();
            requireOpen();
        }
        return terminal;
    }

    @Override
    public void closeAll() {
        List.copyOf(open.values()).forEach(EmbeddedTerminal::dispose);
    }

    /** Shows the font size of the settings in every open terminal. */
    void settingsChanged(UserSettings changed) {
        look.fontSize(changed.terminalFontSize());
        open.values().forEach(EmbeddedTerminal::lookChanged);
    }

    /**
     * Disposes every terminal, refuses new ones and waits, at most
     * {@link #PATIENCE_WHEN_CLOSING}, until the shells have ended. Idempotent.
     */
    void close() {
        closed = true;
        List<EmbeddedTerminal> last = List.copyOf(open.values());
        last.forEach(EmbeddedTerminal::dispose);
        CompletableFuture<?>[] released = last.stream().map(EmbeddedTerminal::released)
                .toArray(CompletableFuture<?>[]::new);
        try {
            CompletableFuture.allOf(released).get(PATIENCE_WHEN_CLOSING.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            System.getLogger(EmbeddedTerminals.class.getName())
                    .log(Level.WARNING, "Not every shell had ended when the terminals were closed", e);
        }
    }

    /** The font size, in points, open terminals show. */
    float fontSize() {
        return look.getTerminalFontSize();
    }

    /** The terminals that have not been disposed. */
    List<EmbeddedTerminal> open() {
        return List.copyOf(open.values());
    }

    private void requireOpen() throws TerminalException {
        if (closed) {
            throw new TerminalException("TerraScope is closing and opens no more terminals", "");
        }
    }

    private ShellSearch search(String requested, String configured) {
        Future<ShellSearch> search = Threads.io().submit(() -> shells.locate(requested, configured));
        try {
            return search.get(SECONDS_FOR_A_DRIVE_TO_ANSWER, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            search.cancel(true);
            return new Missing("The shell could not be reached",
                    "The drive of the shell did not answer within " + SECONDS_FOR_A_DRIVE_TO_ANSWER + " seconds.",
                    "Check that the drive is connected, or correct the shell path in Settings, Engines.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            search.cancel(true);
            return new Missing("The shell could not be looked up",
                    "TerraScope was interrupted while it looked for the shell.", "Try again.");
        } catch (ExecutionException e) {
            System.getLogger(EmbeddedTerminals.class.getName()).log(Level.WARNING, "Shell lookup failed", e);
            return new Missing("The shell could not be looked up",
                    "Windows reported: " + e.getCause().getMessage(),
                    "Correct the shell path in Settings, Engines, or clear it to use Windows PowerShell.");
        }
    }
}
