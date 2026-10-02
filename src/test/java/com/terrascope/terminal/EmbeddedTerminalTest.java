package com.terrascope.terminal;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.AppEvent;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.core.Events.TerminalClosed;
import com.terrascope.core.Events.TerminalCommand;
import com.terrascope.core.Events.TerminalOpened;
import com.terrascope.model.Availability;
import com.terrascope.model.account.UserSettings;
import com.terrascope.service.TerminalException;
import com.terrascope.service.TerminalOptions;
import com.terrascope.service.TerminalService;
import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Terminals as the app gets them from {@link TerminalModule}: Windows PowerShell behind a pseudo
 * console, shown by the JediTerm widget inside a SwingNode that is never put on a stage. The
 * JavaFX toolkit runs, but no window is shown and no focus is taken.
 */
@EnabledOnOs(OS.WINDOWS)
@Timeout(value = 90, unit = TimeUnit.SECONDS)
class EmbeddedTerminalTest {

    private static final Duration PATIENCE = Duration.ofSeconds(30);
    private static final Duration SOON = Duration.ofSeconds(5);
    private static final Pattern PROMPT = Pattern.compile("^PS [^>]*>$");
    private static final Pattern DETACHED_PID = Pattern.compile("DETACHED_(\\d+)_PID");

    @TempDir
    Path folder;

    private final EventBus events = new EventBus();
    private final List<AppEvent> published = new CopyOnWriteArrayList<>();
    private FixedSettings settings;
    private TerminalModule module;
    private Set<Long> runningBefore;

    @BeforeAll
    static void startJavaFx() {
        TestComputer.keepFilesInTarget();
        FxThread.start();
    }

    @BeforeEach
    void openTheModule() {
        runningBefore = TestComputer.startedProcesses();
        events.subscribe(AppEvent.class, published::add);
        settings = new FixedSettings(events, UserSettings.defaults());
        module = TerminalModule.create(events, settings, Clock.systemUTC(), ShellLocator.ofThisComputer(),
                new InMemoryClipboard(""));
    }

    @AfterEach
    void closeTheModule() {
        module.close();
        events.close();
        assertNothingIsLeft();
    }

    @Test
    void aTerminalOpensAtOnceTypesWhatCameEarlyAndTellsItsEndOnce() throws Exception {
        List<Integer> codes = new CopyOnWriteArrayList<>();
        List<Boolean> onFxThread = new CopyOnWriteArrayList<>();
        long[] openedIn = new long[1];
        EmbeddedTerminal terminal = FxThread.call(() -> {
            long start = System.nanoTime();
            EmbeddedTerminal opened = open(TerminalOptions.defaults());
            openedIn[0] = System.nanoTime() - start;
            return opened;
        });
        terminal.onExit(code -> {
            codes.add(code);
            onFxThread.add(Platform.isFxApplicationThread());
        });
        terminal.sendText("'EARLY_' + (20 + 22)\r");

        assertTrue(Duration.ofNanos(openedIn[0]).toMillis() < 1_000, () -> "open took " + openedIn[0] / 1_000_000 + " ms");
        assertEquals(4, UUID.fromString(terminal.id()).version());
        assertEquals("PowerShell", terminal.title());
        assertSame(terminal.node(), FxThread.call(terminal::node));
        assertTrue(terminal.alive());
        assertTrue(shows(terminal, "EARLY_42"), terminal::text);

        awaitPrompt(terminal);
        terminal.sendText("'LATE_' + (40 + 2)\r");
        assertTrue(shows(terminal, "LATE_42"), terminal::text);
        assertTrue(TestComputer.within(SOON, () -> commandsOf(terminal).contains("'LATE_' + (40 + 2)")),
                () -> "published: " + commandsOf(terminal));

        terminal.sendText("exit\r");
        assertTrue(TestComputer.within(PATIENCE, () -> !codes.isEmpty()), terminal::text);
        assertTrue(TestComputer.within(SOON, () -> count(TerminalClosed.class, terminal) == 1));
        Thread.sleep(300);

        assertEquals(List.of(0), codes);
        assertEquals(List.of(true), onFxThread);
        assertFalse(terminal.alive());
        assertEquals(1, count(TerminalOpened.class, terminal));
        assertEquals(commandsOf(terminal).size(), closedEvent(terminal).commandCount());
        assertTrue(commandsOf(terminal).contains("exit"), () -> "published: " + commandsOf(terminal));

        terminal.dispose();
        terminal.dispose();
        terminal.released().get(SOON.toSeconds(), TimeUnit.SECONDS);
        assertEquals(1, count(TerminalClosed.class, terminal));
        assertEquals(List.of(0), codes);
    }

    @Test
    void whatIsTypedAtAPasswordPromptIsNeverPublished() throws Exception {
        EmbeddedTerminal terminal = FxThread.call(() -> open(TerminalOptions.defaults()));
        awaitPrompt(terminal);

        terminal.sendText("$secret = Read-Host -AsSecureString -Prompt 'Password'\r");
        assertTrue(TestComputer.within(PATIENCE, () -> lastLine(terminal).startsWith("Password:")), terminal::text);
        terminal.sendText("hunter2\r");
        awaitPrompt(terminal);
        terminal.sendText("$again = Read-Host -AsSecureString -Prompt 'PS C:\\>'\r");
        assertTrue(TestComputer.within(PATIENCE, () -> lastLine(terminal).startsWith("PS C:\\>:")), terminal::text);
        terminal.sendText("hunter3\r");
        awaitPrompt(terminal);
        terminal.sendText("'LENGTHS_' + $secret.Length + '_' + $again.Length\r");

        assertTrue(shows(terminal, "LENGTHS_7_7"), terminal::text);
        assertTrue(TestComputer.within(SOON, () -> commandsOf(terminal).stream().anyMatch(c -> c.startsWith("'LENGTHS_"))),
                () -> "published: " + commandsOf(terminal));
        List<String> commands = commandsOf(terminal);
        assertTrue(commands.contains("$secret = Read-Host -AsSecureString -Prompt 'Password'"), commands::toString);
        assertTrue(commands.stream().noneMatch(command -> command.contains("hunter")), commands::toString);
        assertFalse(terminal.text().contains("hunter"), terminal::text);
    }

    @Test
    void disposingFromAnyThreadEndsTheShellAndEverythingItStarted() throws Exception {
        List<Integer> codes = new CopyOnWriteArrayList<>();
        EmbeddedTerminal terminal = FxThread.call(() -> open(TerminalOptions.defaults()));
        terminal.onExit(codes::add);
        awaitPrompt(terminal);
        terminal.sendText("'DETACHED_' + (Start-Process -PassThru -WindowStyle Hidden -FilePath "
                + "\"$env:SystemRoot\\System32\\PING.EXE\" -ArgumentList '-n','60','127.0.0.1').Id + '_PID'\r");
        assertTrue(TestComputer.within(PATIENCE, () -> DETACHED_PID.matcher(terminal.text()).find()), terminal::text);
        Matcher detachedPid = DETACHED_PID.matcher(terminal.text());
        assertTrue(detachedPid.find());
        ProcessHandle detached = ProcessHandle.of(Long.parseLong(detachedPid.group(1))).orElseThrow();
        terminal.sendText("cmd.exe /c \"ping -n 60 127.0.0.1\"\r");
        assertTrue(TestComputer.within(PATIENCE, () -> TestComputer.startedSince(runningBefore).size() >= 4),
                () -> "started: " + TestComputer.startedSince(runningBefore));
        List<ProcessHandle> started = ProcessHandle.current().descendants().toList();

        Thread disposer = Thread.ofPlatform().start(terminal::dispose);
        disposer.join();
        FxThread.run(terminal::dispose);
        terminal.released().get(SOON.toSeconds(), TimeUnit.SECONDS);
        terminal.sendText("after the end\r");

        assertTrue(TestComputer.within(SOON, () -> started.stream().noneMatch(ProcessHandle::isAlive)
                && !detached.isAlive()), () -> "still running: " + started.stream().filter(ProcessHandle::isAlive).toList());
        assertFalse(terminal.alive());
        Thread.sleep(300);
        assertEquals(List.of(), codes);
        assertEquals(1, count(TerminalClosed.class, terminal));
        assertTrue(module.embedded().open().isEmpty());
    }

    @Test
    void twentyTerminalsOpenedAndDisposedQuicklyLeaveNothing() throws Exception {
        List<EmbeddedTerminal> twenty = FxThread.call(() -> {
            List<EmbeddedTerminal> opened = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                opened.add(open(TerminalOptions.defaults()));
            }
            return opened;
        });
        for (int i = 0; i < twenty.size(); i += 2) {
            twenty.get(i).dispose();
        }
        Thread.sleep(1_500);
        List<ProcessHandle> started = ProcessHandle.current().descendants().toList();
        assertFalse(started.isEmpty());
        for (int i = 1; i < twenty.size(); i += 2) {
            twenty.get(i).dispose();
        }

        CompletableFuture.allOf(twenty.stream().map(EmbeddedTerminal::released).toArray(CompletableFuture[]::new))
                .get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        assertTrue(TestComputer.within(SOON, () -> started.stream().noneMatch(ProcessHandle::isAlive)),
                () -> "still running: " + started.stream().filter(ProcessHandle::isAlive).toList());
        assertTrue(module.embedded().open().isEmpty());
        assertTrue(TestComputer.within(SOON, () -> twenty.stream().allMatch(terminal ->
                count(TerminalOpened.class, terminal) == 1 && count(TerminalClosed.class, terminal) == 1)));
    }

    @Test
    void aShellThatCannotStartSaysWhyInTheTerminal() throws Exception {
        List<Integer> codes = new CopyOnWriteArrayList<>();
        Path gone = folder.resolve("gone");
        EmbeddedTerminal terminal = FxThread.call(() -> open(new TerminalOptions("", gone, Map.of(), "")));
        terminal.onExit(codes::add);

        assertTrue(TestComputer.within(PATIENCE, () -> !codes.isEmpty()));
        assertEquals(List.of(EmbeddedTerminal.START_FAILED), codes);
        assertFalse(terminal.alive());
        List<String> shown = FxThread.call(() -> ((Parent) terminal.node()).lookupAll(".label").stream()
                .map(label -> ((Label) label).getText()).toList());
        assertTrue(shown.contains("The folder " + gone + " does not exist"), shown::toString);
        assertTrue(TestComputer.within(SOON, () -> count(TerminalClosed.class, terminal) == 1));
        assertEquals(0, closedEvent(terminal).commandCount());
    }

    @Test
    void aShellThatIsNotThereIsReportedBeforeATerminalOpens() throws Exception {
        TerminalService service = module.terminals();
        for (String shell : List.of(folder.resolve("missing.exe").toString(), folder.toString(), "powershell.exe")) {
            TerminalException refused = assertThrows(TerminalException.class,
                    () -> FxThread.call(() -> service.open(new TerminalOptions(shell, null, Map.of(), ""))));
            assertFalse(refused.advice().isBlank(), shell);
        }
        assertThrows(IllegalStateException.class, () -> service.open(TerminalOptions.defaults()));

        assertEquals(Availability.ready("PowerShell"), service.availability());
        settings.update(UserSettings.defaults().toBuilder().terminalShell(folder.resolve("gone.exe").toString()).build());
        Availability missing = service.availability();
        assertFalse(missing.available());
        assertFalse(missing.reason().isBlank());
        assertFalse(missing.advice().isBlank());
        assertTrue(module.embedded().open().isEmpty());
    }

    @Test
    void signingOutAndClosingTheModuleDisposeEveryTerminal() throws Exception {
        List<EmbeddedTerminal> two = FxThread.call(() -> List.of(open(TerminalOptions.defaults()),
                open(TerminalOptions.defaults())));

        events.publish(new SignedOut(null));

        assertTrue(TestComputer.within(SOON, () -> module.embedded().open().isEmpty()));
        CompletableFuture.allOf(two.get(0).released(), two.get(1).released()).get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        EmbeddedTerminal last = FxThread.call(() -> open(TerminalOptions.defaults()));
        awaitPrompt(last);
        FxThread.run(module::close);

        assertTrue(last.released().isDone());
        assertFalse(last.alive());
        assertThrows(TerminalException.class, () -> FxThread.call(() -> open(TerminalOptions.defaults())));
    }

    @Test
    void theFontSizeOfTheSettingsIsShownWhileTheShellWrites() throws Exception {
        EmbeddedTerminal terminal = FxThread.call(() -> open(TerminalOptions.defaults()));
        awaitPrompt(terminal);

        terminal.sendText("1..3000 | % { \"row $_ \" + ('x' * 60) }; 'FLOOD_' + 'DONE'\r");
        for (int size = 9; size <= 24; size += 3) {
            settings.update(settings.current().toBuilder().terminalFontSize(size).build());
            Thread.sleep(60);
        }

        assertTrue(shows(terminal, "FLOOD_DONE"), () -> terminal.text().lines().reduce((a, b) -> b).orElse(""));
        assertTrue(TestComputer.within(SOON, () -> module.embedded().fontSize() == 24f));
        assertTrue(terminal.alive());
        assertTrue(terminal.text().contains("row 3000 x"));
    }

    private EmbeddedTerminal open(TerminalOptions options) throws TerminalException {
        return (EmbeddedTerminal) module.terminals().open(options);
    }

    private static boolean shows(EmbeddedTerminal terminal, String text) {
        return TestComputer.within(PATIENCE, () -> terminal.text().contains(text));
    }

    private static void awaitPrompt(EmbeddedTerminal terminal) {
        assertTrue(TestComputer.within(PATIENCE, () -> PROMPT.matcher(lastLine(terminal)).matches()), terminal::text);
    }

    private static String lastLine(EmbeddedTerminal terminal) {
        String text = terminal.text();
        return text.substring(text.lastIndexOf('\n') + 1).strip();
    }

    private List<String> commandsOf(EmbeddedTerminal terminal) {
        return published.stream().filter(event -> event instanceof TerminalCommand command
                        && command.terminalId().equals(terminal.id()))
                .map(event -> ((TerminalCommand) event).commandLine()).toList();
    }

    private long count(Class<? extends AppEvent> type, EmbeddedTerminal terminal) {
        return published.stream().filter(type::isInstance).filter(event -> switch (event) {
            case TerminalOpened opened -> opened.terminalId().equals(terminal.id());
            case TerminalClosed closed -> closed.terminalId().equals(terminal.id());
            default -> false;
        }).count();
    }

    private TerminalClosed closedEvent(EmbeddedTerminal terminal) {
        return published.stream().filter(event -> event instanceof TerminalClosed closed
                        && closed.terminalId().equals(terminal.id()))
                .map(TerminalClosed.class::cast).findFirst().orElseThrow();
    }

    private void assertNothingIsLeft() {
        assertTrue(TestComputer.within(SOON, () -> TestComputer.startedSince(runningBefore).isEmpty()),
                () -> "left behind: " + TestComputer.startedSince(runningBefore));
    }
}
