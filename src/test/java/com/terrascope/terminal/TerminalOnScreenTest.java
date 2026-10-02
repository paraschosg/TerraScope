package com.terrascope.terminal;

import com.jediterm.core.util.TermSize;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events.TerminalCommand;
import com.terrascope.model.account.UserSettings;
import com.terrascope.service.TerminalOptions;
import javafx.animation.AnimationTimer;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.StackPane;
import javafx.scene.robot.Robot;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.opentest4j.TestAbortedException;

import javax.swing.SwingUtilities;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Terminals in a real window: keys and mouse from the operating system, a split pane, tabs, a
 * flood of output, many terminals one after the other, and how the JVM ends. Opt-in
 * ({@code -Dterrascope.it=true}): windows are shown and the key test moves mouse and keyboard.
 * The key test types only while its own window has the focus and is skipped when it cannot get it.
 */
@EnabledOnOs(OS.WINDOWS)
@EnabledIfSystemProperty(named = "terrascope.it", matches = "true")
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class TerminalOnScreenTest {

    private static final Duration PATIENCE = Duration.ofSeconds(30);
    private static final Duration SOON = Duration.ofSeconds(5);
    private static final Pattern PROMPT = Pattern.compile("^PS [^>]*>$");
    private static final String PASTED = "'REAL' + '_PASTE'";

    private final EventBus events = new EventBus();
    private final List<TerminalCommand> commands = new CopyOnWriteArrayList<>();
    private TerminalModule module;
    private Stage stage;
    private Set<Long> runningBefore;

    @BeforeAll
    static void startJavaFx() {
        TestComputer.keepFilesInTarget();
        FxThread.start();
    }

    @BeforeEach
    void openTheModule() throws Exception {
        runningBefore = TestComputer.startedProcesses();
        events.subscribe(TerminalCommand.class, commands::add);
        module = TerminalModule.create(events, new FixedSettings(events, UserSettings.defaults()), Clock.systemUTC(),
                ShellLocator.ofThisComputer(), new InMemoryClipboard(PASTED));
        stage = FxThread.call(Stage::new);
    }

    @AfterEach
    void closeEverything() throws Exception {
        FxThread.run(() -> stage.close());
        module.close();
        events.close();
        assertTrue(TestComputer.within(SOON, () -> TestComputer.startedSince(runningBefore).isEmpty()),
                () -> "left behind: " + TestComputer.startedSince(runningBefore));
    }

    @Test
    void realKeysAndMouseReachTheShell() throws Exception {
        TextField field = FxThread.call(TextField::new);
        EmbeddedTerminal terminal = FxThread.call(() -> open());
        show(new BorderPane(terminal.node(), field, null, null, null), 1000, 620);
        awaitPrompt(terminal);
        Robot robot = FxThread.call(Robot::new);
        boolean focused = FxThread.call(() -> {
            stage.toFront();
            stage.requestFocus();
            return stage.isFocused();
        });
        Thread.sleep(500);
        Assumptions.assumeTrue(focused && FxThread.call(stage::isFocused), "the test window did not get the focus");

        FxThread.run(field::requestFocus);
        Thread.sleep(300);
        onlyWhileFocused(robot, () -> {
            var bounds = terminal.node().localToScreen(terminal.node().getBoundsInLocal());
            robot.mouseMove(bounds.getCenterX(), bounds.getMinY() + bounds.getHeight() * 0.8);
            robot.mouseClick(MouseButton.PRIMARY);
        });
        Thread.sleep(500);
        Node owner = FxThread.call(() -> stage.getScene().getFocusOwner());
        assertTrue(owner != null && owner.getParent() == terminal.node(), () -> "focus owner " + owner);

        press(robot, KeyCode.DIGIT7);
        press(robot, KeyCode.DIGIT7);
        press(robot, KeyCode.ENTER);
        assertTrue(TestComputer.within(SOON, () -> terminal.text().lines().anyMatch(line -> line.strip().equals("77"))),
                terminal::text);
        assertEquals("", FxThread.call(field::getText));
        awaitPrompt(terminal);

        terminal.sendText("Start-Sleep -Seconds 20; 'NOT_' + 'INTERRUPTED'\r");
        assertTrue(TestComputer.within(SOON, () -> terminal.text().contains("INTERRUPTED'")), terminal::text);
        Thread.sleep(800);
        long pressed = System.nanoTime();
        press(robot, KeyCode.C, KeyCode.CONTROL);
        assertTrue(TestComputer.within(Duration.ofSeconds(3), () -> PROMPT.matcher(lastLine(terminal)).matches()),
                () -> "Ctrl+C did not interrupt: " + lastLine(terminal));
        assertTrue(System.nanoTime() - pressed < Duration.ofSeconds(3).toNanos());
        assertFalse(terminal.text().contains("NOT_INTERRUPTED"));

        press(robot, KeyCode.DIGIT9);
        press(robot, KeyCode.DIGIT9);
        assertTrue(TestComputer.within(SOON, () -> lastLine(terminal).endsWith("99")), () -> lastLine(terminal));
        press(robot, KeyCode.ESCAPE);
        assertTrue(TestComputer.within(SOON, () -> PROMPT.matcher(lastLine(terminal)).matches()),
                () -> "Esc left " + lastLine(terminal));

        terminal.sendText("Get-ChildIt");
        assertTrue(TestComputer.within(SOON, () -> lastLine(terminal).endsWith("Get-ChildIt")));
        press(robot, KeyCode.TAB);
        assertTrue(TestComputer.within(SOON, () -> lastLine(terminal).contains("Get-ChildItem")), () -> lastLine(terminal));
        Node ownerAfterTab = FxThread.call(() -> stage.getScene().getFocusOwner());
        assertTrue(ownerAfterTab != null && ownerAfterTab.getParent() == terminal.node(), "Tab stays in the terminal");
        press(robot, KeyCode.ESCAPE);

        press(robot, KeyCode.UP);
        assertTrue(TestComputer.within(SOON, () -> lastLine(terminal).contains("Start-Sleep")), () -> lastLine(terminal));
        press(robot, KeyCode.ESCAPE);

        press(robot, KeyCode.V, KeyCode.CONTROL);
        assertTrue(TestComputer.within(SOON, () -> lastLine(terminal).endsWith(PASTED)), () -> lastLine(terminal));
        press(robot, KeyCode.ENTER);
        assertTrue(TestComputer.within(SOON, () -> terminal.text().contains("\nREAL_PASTE")), terminal::text);

        assertTrue(TestComputer.within(SOON, () -> commandLines().containsAll(List.of("77", PASTED))),
                () -> "published: " + commandLines());
    }

    @Test
    void theGridFollowsASplitPaneDownToNothingAndBack() throws Exception {
        EmbeddedTerminal terminal = FxThread.call(() -> open());
        StackPane above = FxThread.call(() -> new StackPane(new Label("scan results")));
        SplitPane split = FxThread.call(() -> {
            above.setMinHeight(0);
            SplitPane pane = new SplitPane(above, terminal.node());
            pane.setOrientation(Orientation.VERTICAL);
            pane.setDividerPositions(0.3);
            return pane;
        });
        show(split, 1100, 760);
        awaitPrompt(terminal);

        TermSize tall = gridAfterDivider(terminal, split, 0.3, "A");
        TermSize low = gridAfterDivider(terminal, split, 0.75, "B");
        FxThread.run(() -> split.setDividerPositions(1.0));
        Thread.sleep(1_000);
        TermSize back = gridAfterDivider(terminal, split, 0.2, "C");

        assertTrue(low.getRows() < tall.getRows(), () -> tall + " -> " + low);
        assertTrue(back.getRows() > low.getRows(), () -> low + " -> " + back);
        assertTrue(terminal.alive());
    }

    @Test
    void terminalsInTabsRunTheirOwnShellsAndEndAlone() throws Exception {
        EmbeddedTerminal alpha = FxThread.call(() -> open());
        EmbeddedTerminal bravo = FxThread.call(() -> open());
        TabPane tabs = FxThread.call(() -> new TabPane(new Tab("PowerShell 1", alpha.node()),
                new Tab("PowerShell 2", bravo.node())));
        show(tabs, 1000, 620);
        awaitPrompt(alpha);
        awaitPrompt(bravo);

        long alphaPid = run(alpha, "'ALPHA_' + $PID", "ALPHA_(\\d+)");
        long bravoPid = run(bravo, "'BRAVO_' + $PID", "BRAVO_(\\d+)");
        assertTrue(alphaPid != bravoPid);
        assertFalse(alpha.text().contains("BRAVO_"));
        assertFalse(bravo.text().contains("ALPHA_"));
        ProcessHandle alphaShell = ProcessHandle.of(alphaPid).orElseThrow();

        FxThread.run(() -> {
            alpha.dispose();
            tabs.getTabs().removeFirst();
        });
        alpha.released().get(SOON.toSeconds(), TimeUnit.SECONDS);

        assertTrue(TestComputer.within(SOON, () -> !alphaShell.isAlive()));
        assertTrue(bravo.alive());
        run(bravo, "'BRAVO' + '_AGAIN'", "(BRAVO)_AGAIN");
    }

    @Test
    void aFloodOfOutputKeepsTheWindowResponsive() throws Exception {
        EmbeddedTerminal terminal = FxThread.call(() -> open());
        show(new BorderPane(terminal.node()), 1000, 620);
        awaitPrompt(terminal);
        AtomicLong last = new AtomicLong(System.nanoTime());
        AtomicLong longestGap = new AtomicLong();
        AnimationTimer pulses = FxThread.call(() -> new AnimationTimer() {
            @Override
            public void handle(long now) {
                long at = System.nanoTime();
                longestGap.accumulateAndGet(at - last.getAndSet(at), Math::max);
            }
        });
        FxThread.run(pulses::start);
        Thread.sleep(300);
        longestGap.set(0);

        terminal.sendText("1..4000 | % { \"row $_ \" + ('x' * 90) }; 'FLOOD_' + 'DONE'\r");
        boolean done = TestComputer.within(PATIENCE, () -> terminal.text().contains("\nFLOOD_DONE"));
        FxThread.run(pulses::stop);

        assertTrue(done);
        int history = edt(() -> terminal.widget().orElseThrow().getTerminalTextBuffer().getHistoryLinesCount());
        assertTrue(history >= 3_900, () -> "history " + history);
        assertTrue(terminal.text().contains("row 1 xxxx"));
        assertTrue(longestGap.get() < Duration.ofMillis(250).toNanos(),
                () -> "longest gap between pulses " + longestGap.get() / 1_000_000 + " ms");
    }

    @Test
    void manyTerminalsOneAfterTheOtherLeaveNoThreadsProcessesOrMemoryBehind() throws Exception {
        BorderPane root = FxThread.call(BorderPane::new);
        show(root, 900, 560);
        cycle(root, 0);
        Thread.sleep(1_000);
        int threadsBefore = Thread.activeCount();
        long heapBefore = heapAfterCollection();

        for (int i = 1; i <= 25; i++) {
            cycle(root, i);
        }
        Thread.sleep(2_000);

        int threadsAfter = Thread.activeCount();
        long heapAfter = heapAfterCollection();
        String histogram = (String) java.lang.management.ManagementFactory.getPlatformMBeanServer().invoke(
                new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram",
                new Object[] {null}, new String[] {String[].class.getName()});
        diagnose();
        java.nio.file.Files.deleteIfExists(Path.of("target", "leak.hprof"));
        java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class)
                .dumpHeap(Path.of("target", "leak.hprof").toAbsolutePath().toString(), true);
        histogram.lines().limit(4).forEach(System.out::println);
        histogram.lines().filter(l -> l.contains("terrascope") || l.contains("jediterm") || l.contains("embed")
                || l.contains("Lightweight") || l.contains("Image") || l.contains("NGExternal") || l.contains("swing")
                || l.contains("Swing") || l.contains("IntBuffer") || l.contains("Raster") || l.contains("DataBuffer"))
                .forEach(System.out::println);
        assertTrue(threadsAfter <= threadsBefore + 4, () -> "threads " + threadsBefore + " -> " + threadsAfter);
        assertTrue(heapAfter - heapBefore < 64L * 1024 * 1024,
                () -> "heap " + heapBefore / 1024 / 1024 + " MB -> " + heapAfter / 1024 / 1024 + " MB");
        assertTrue(module.embedded().open().isEmpty());
    }

    @Test
    void theJvmEndsByItselfOnceTheModuleIsClosedAndLeavesNothing() throws Exception {
        Process window = TestComputer.startJava(TerminalWindowMain.class, "8", "ping -n 60 127.0.0.1");
        List<ProcessHandle> started = startedBy(window);

        assertTrue(window.waitFor(30, TimeUnit.SECONDS), "the JVM did not end by itself");
        assertEquals(0, window.exitValue());
        assertTrue(TestComputer.within(SOON, () -> started.stream().noneMatch(ProcessHandle::isAlive)),
                () -> "left behind: " + started.stream().filter(ProcessHandle::isAlive).toList());
    }

    @Test
    void aJvmKilledWithItsWindowOpenLeavesNothing() throws Exception {
        Process window = TestComputer.startJava(TerminalWindowMain.class, "60", "ping -n 60 127.0.0.1");
        List<ProcessHandle> started = startedBy(window);

        window.destroyForcibly();

        assertTrue(window.waitFor(10, TimeUnit.SECONDS));
        assertTrue(TestComputer.within(Duration.ofSeconds(10), () -> started.stream().noneMatch(ProcessHandle::isAlive)),
                () -> "left behind: " + started.stream().filter(ProcessHandle::isAlive).toList());
    }

    private EmbeddedTerminal open() throws Exception {
        return (EmbeddedTerminal) module.terminals().open(TerminalOptions.defaults());
    }

    private void show(Parent root, double width, double height) throws Exception {
        FxThread.run(() -> {
            stage.setScene(new Scene(root, width, height));
            stage.setTitle("TerraScope terminal test");
            stage.show();
        });
    }

    /** Opens a terminal in {@code root}, runs one command in it and disposes it. */
    private void cycle(BorderPane root, int round) throws Exception {
        EmbeddedTerminal terminal = FxThread.call(() -> {
            EmbeddedTerminal opened = open();
            root.setCenter(opened.node());
            return opened;
        });
        awaitPrompt(terminal);
        run(terminal, "'CYCLE_' + " + round, "CYCLE_(" + round + ")");
        FxThread.run(() -> {
            terminal.dispose();
            root.setCenter(null);
        });
        terminal.released().get(SOON.toSeconds(), TimeUnit.SECONDS);
        DIAG.add(new java.lang.ref.WeakReference<>(terminal));
    }

    static final List<java.lang.ref.WeakReference<EmbeddedTerminal>> DIAG = new CopyOnWriteArrayList<>();

    static void diagnose() throws Exception {
        for (var ref : DIAG) {
            EmbeddedTerminal t = ref.get();
            if (t == null) {
                System.out.println("DIAG collected");
                continue;
            }
            var f = EmbeddedTerminal.class.getDeclaredField("swingNode");
            f.setAccessible(true);
            javafx.embed.swing.SwingNode node = (javafx.embed.swing.SwingNode) f.get(t);
            var lw = javafx.embed.swing.SwingNode.class.getDeclaredField("lwFrame");
            lw.setAccessible(true);
            var w = EmbeddedTerminal.class.getDeclaredField("widget");
            w.setAccessible(true);
            TerminalWidget widget = (TerminalWidget) w.get(t);
            var timerField = com.jediterm.terminal.ui.TerminalPanel.class.getDeclaredField("myRepaintTimer");
            timerField.setAccessible(true);
            javax.swing.Timer timer = (javax.swing.Timer) timerField.get(widget.getTerminalPanel());
            java.awt.Component top = widget;
            while (top.getParent() != null) {
                top = top.getParent();
            }
            System.out.println("DIAG retained timerRunning=" + (timer == null ? null : timer.isRunning())
                    + " top=" + top.getClass().getName() + " displayable=" + top.isDisplayable()
                    + " focusOwner=" + java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner()
                    + " windows=" + java.awt.Window.getWindows().length);
        }
    }

    private TermSize gridAfterDivider(EmbeddedTerminal terminal, SplitPane split, double position, String step)
            throws Exception {
        FxThread.run(() -> split.setDividerPositions(position));
        Thread.sleep(1_200);
        TerminalWidget widget = terminal.widget().orElseThrow();
        TermSize grid = edt(() -> widget.getTerminal().getSize());
        int swingHeight = edt(() -> widget.getParent().getHeight());
        double fxHeight = FxThread.call(() -> terminal.node().getLayoutBounds().getHeight());
        assertTrue(Math.abs(swingHeight - fxHeight) <= 2, () -> "swing " + swingHeight + " fx " + fxHeight);
        terminal.sendText("'SIZE" + step + "_' + $Host.UI.RawUI.WindowSize.Width + 'x' + $Host.UI.RawUI.WindowSize.Height\r");
        Pattern reported = Pattern.compile("SIZE" + step + "_(\\d+)x(\\d+)");
        assertTrue(TestComputer.within(SOON, () -> reported.matcher(terminal.text()).find()), terminal::text);
        Matcher size = reported.matcher(terminal.text());
        assertTrue(size.find());
        assertEquals(grid.getColumns() + "x" + grid.getRows(), size.group(1) + "x" + size.group(2));
        awaitPrompt(terminal);
        return grid;
    }

    /** Runs a command and returns the number the first group of {@code answer} finds in the output. */
    private static long run(EmbeddedTerminal terminal, String command, String answer) {
        Pattern pattern = Pattern.compile("(?m)^" + answer + "$");
        terminal.sendText(command + "\r");
        assertTrue(TestComputer.within(PATIENCE, () -> pattern.matcher(terminal.text()).find()), terminal::text);
        awaitPrompt(terminal);
        Matcher found = pattern.matcher(terminal.text());
        assertTrue(found.find());
        String value = found.group(1);
        return value.chars().allMatch(Character::isDigit) ? Long.parseLong(value) : 0;
    }

    private static List<ProcessHandle> startedBy(Process window) throws Exception {
        List<ProcessHandle> started = new ArrayList<>();
        started.add(window.toHandle());
        StringBuilder printed = new StringBuilder();
        BufferedReader lines = new BufferedReader(new InputStreamReader(window.getInputStream(), StandardCharsets.UTF_8));
        for (String line = lines.readLine(); line != null && !line.equals("READY"); line = lines.readLine()) {
            printed.append(line).append('\n');
            if (line.startsWith("PID ")) {
                ProcessHandle.of(Long.parseLong(line.split(" ")[1])).ifPresent(started::add);
            }
        }
        assertTrue(started.size() >= 4, () -> "expected console host, shell and ping: " + printed);
        Thread drain = new Thread(() -> lines.lines().forEach(line -> { }), "drain-window-output");
        drain.setDaemon(true);
        drain.start();
        return started;
    }

    private void press(Robot robot, KeyCode key, KeyCode... held) throws Exception {
        onlyWhileFocused(robot, () -> {
            for (KeyCode modifier : held) {
                robot.keyPress(modifier);
            }
            robot.keyPress(key);
            robot.keyRelease(key);
            for (int i = held.length - 1; i >= 0; i--) {
                robot.keyRelease(held[i]);
            }
        });
        Thread.sleep(150);
    }

    /** Moves mouse or keyboard only while the test window has the focus, so nothing lands elsewhere. */
    private void onlyWhileFocused(Robot robot, Runnable action) throws Exception {
        boolean done = FxThread.call(() -> {
            if (!stage.isFocused()) {
                return false;
            }
            action.run();
            return true;
        });
        if (!done) {
            throw new TestAbortedException("the test window lost the focus");
        }
    }

    private List<String> commandLines() {
        return commands.stream().map(TerminalCommand::commandLine).toList();
    }

    private static void awaitPrompt(EmbeddedTerminal terminal) {
        assertTrue(TestComputer.within(PATIENCE, () -> PROMPT.matcher(lastLine(terminal)).matches()), terminal::text);
    }

    private static String lastLine(EmbeddedTerminal terminal) {
        String text = terminal.text();
        return text.substring(text.lastIndexOf('\n') + 1).strip();
    }

    private static long heapAfterCollection() throws InterruptedException {
        Runtime runtime = Runtime.getRuntime();
        for (int i = 0; i < 3; i++) {
            System.gc();
            Thread.sleep(200);
        }
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                result.set(action.call());
            } catch (Exception e) {
                failure.set(e);
            }
        });
        if (failure.get() != null) {
            throw failure.get();
        }
        return result.get();
    }
}
