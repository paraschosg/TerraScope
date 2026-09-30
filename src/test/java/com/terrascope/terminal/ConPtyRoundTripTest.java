package com.terrascope.terminal;

import com.jediterm.core.util.TermSize;
import com.terrascope.service.TerminalException;
import com.terrascope.service.TerminalOptions;
import com.terrascope.terminal.ShellSearch.Found;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Windows PowerShell behind a real pseudo console, driven through the connector alone: no
 * JavaFX, no Swing, no window. The only network traffic is a ping of 127.0.0.1.
 */
@EnabledOnOs(OS.WINDOWS)
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class ConPtyRoundTripTest {

    private static final Duration PATIENCE = Duration.ofSeconds(30);
    private static final Duration SOON = Duration.ofSeconds(5);
    private static final Pattern DETACHED_PID = Pattern.compile("DETACHED_(\\d+)_PID");

    @TempDir
    Path folder;

    private Set<Long> runningBefore;
    private ShellProcess shell;
    private final StringBuffer output = new StringBuffer();

    @BeforeAll
    static void keepFilesInTarget() {
        TestComputer.keepFilesInTarget();
    }

    @BeforeEach
    void rememberWhatRuns() {
        runningBefore = TestComputer.startedProcesses();
    }

    @AfterEach
    void endTheShell() {
        if (shell != null) {
            shell.end();
        }
    }

    @Test
    void aCommandIsComputedAndTheShellEndsWithoutLeavingAProcess() throws Exception {
        start(TerminalOptions.defaults());
        assertTrue(shell.alive());
        assertTrue(shell.pid() > 0);

        type("'RESULT_' + (6 * 7 * 1000 + 42)\r");
        assertTrue(shows("RESULT_42042"), output::toString);

        type("exit\r");

        assertEquals(0, shell.exit().get(PATIENCE.toSeconds(), TimeUnit.SECONDS));
        assertFalse(shell.alive());
        assertNothingIsLeft();
    }

    @Test
    void theShellStartsInTheFolderAndWithTheVariablesOfTheOptions() throws Exception {
        start(new TerminalOptions("", folder, Map.of("TERRASCOPE_TARGET", "127.0.0.1"), ""));

        type("'IN_' + (Get-Location).Path + '_WITH_' + $env:TERRASCOPE_TARGET + '_' + $env:TERM\r");

        assertTrue(shows("IN_" + folder.toRealPath() + "_WITH_127.0.0.1_xterm-256color")
                || shows("IN_" + folder + "_WITH_127.0.0.1_xterm-256color"), output::toString);
    }

    @Test
    void theShellIsATrueConsoleOfTheFirstSize() throws Exception {
        start(TerminalOptions.defaults());

        type("'REDIRECTED_' + [Console]::IsOutputRedirected + '_' + [Console]::IsInputRedirected\r");
        type("'SIZE_' + $Host.UI.RawUI.WindowSize.Width + 'x' + $Host.UI.RawUI.WindowSize.Height\r");

        assertTrue(shows("REDIRECTED_False_False"), output::toString);
        assertTrue(shows("SIZE_" + ShellProcess.INITIAL_COLUMNS + "x" + ShellProcess.INITIAL_ROWS), output::toString);
    }

    @Test
    void theShellFollowsTheGridFromNothingToHuge() throws Exception {
        start(TerminalOptions.defaults());
        String size = "'SIZE_' + $Host.UI.RawUI.WindowSize.Width + 'x' + $Host.UI.RawUI.WindowSize.Height + '_'\r";

        shell.connector().resize(new TermSize(0, 0));
        shell.connector().resize(new TermSize(100_000, 100_000));
        type(size);
        assertTrue(shows("SIZE_" + PtyTtyConnector.MOST_COLUMNS + "x" + PtyTtyConnector.MOST_ROWS + "_"),
                output::toString);

        shell.connector().resize(new TermSize(80, 24));
        type(size);
        assertTrue(shows("SIZE_80x24_"), output::toString);
        assertTrue(shell.alive());
    }

    @Test
    void controlCInterruptsARunningCommand() throws Exception {
        start(TerminalOptions.defaults());
        type("'READY_' + (1 + 1)\r");
        assertTrue(shows("READY_2"), output::toString);

        type("Start-Sleep -Seconds 45; 'NOT_' + 'INTERRUPTED'\r");
        assertTrue(shows("INTERRUPTED'"), output::toString);
        Thread.sleep(1_000);
        int beforeCtrlC = output.length();
        long pressed = System.nanoTime();
        type("\u0003");

        assertTrue(TestComputer.within(SOON, () -> output.indexOf("PS ", beforeCtrlC) >= 0),
                () -> "Ctrl+C did not interrupt: " + output);
        Duration toPrompt = Duration.ofNanos(System.nanoTime() - pressed);
        type("'AFTER_' + (2 + 2)\r");
        assertTrue(shows("AFTER_4"), output::toString);
        assertFalse(output.toString().contains("NOT_INTERRUPTED"));
        assertTrue(toPrompt.compareTo(SOON) < 0, () -> "prompt back after " + toPrompt.toMillis() + " ms");
    }

    @Test
    void endingTheShellEndsWhatItStarted() throws Exception {
        start(TerminalOptions.defaults());
        ProcessHandle process = ProcessHandle.of(shell.pid()).orElseThrow();

        type("cmd.exe /c \"ping -n 120 127.0.0.1\"\r");
        assertTrue(TestComputer.within(PATIENCE, () -> process.descendants().count() >= 2),
                () -> "cmd and ping did not start: " + output);
        List<ProcessHandle> started = process.descendants().toList();

        shell.end();

        assertFalse(shell.alive());
        assertTrue(TestComputer.within(SOON, () -> started.stream().noneMatch(ProcessHandle::isAlive)),
                () -> "still running: " + started.stream().filter(ProcessHandle::isAlive).toList());
        assertNothingIsLeft();
    }

    @Test
    void endingTheShellEndsWhatItStartedOutsideItsConsole() throws Exception {
        start(TerminalOptions.defaults());
        assertTrue(shell.contained());

        ProcessHandle detached = startDetachedPing();
        shell.end();

        assertTrue(TestComputer.within(SOON, () -> !detached.isAlive()), () -> "still running: " + detached.pid());
        assertNothingIsLeft();
    }

    @Test
    void whatAShellThatExitedLeftRunningEndsWithIt() throws Exception {
        start(TerminalOptions.defaults());
        ProcessHandle detached = startDetachedPing();

        type("exit\r");
        assertEquals(0, shell.exit().get(PATIENCE.toSeconds(), TimeUnit.SECONDS));
        assertTrue(detached.isAlive(), "a program started with Start-Process outlives the shell until the end");
        shell.end();

        assertTrue(TestComputer.within(SOON, () -> !detached.isAlive()), () -> "still running: " + detached.pid());
        assertNothingIsLeft();
    }

    @Test
    void theNativeFilesOfThePseudoConsoleStayInOneFolder() throws Exception {
        start(TerminalOptions.defaults());

        Path natives = Path.of(System.getProperty("pty4j.tmpdir"));

        assertEquals(Path.of(System.getProperty("terrascope.home"), "native").toAbsolutePath(), natives);
        assertTrue(Files.isDirectory(natives));
    }

    @Test
    void aShellInAFolderWithBlanksAndGreekLettersStarts() throws Exception {
        Path cmd = Path.of(System.getenv("SystemRoot"), "System32", "cmd.exe");
        Path folderWithBlanks = Files.createDirectories(folder.resolve("Program Files Ωμέγα"));
        Path copy = Files.copy(cmd, folderWithBlanks.resolve("cmd.exe"));
        shell = ShellProcess.start(ShellLaunch.plan(Shell.at(copy), TerminalOptions.defaults(), System.getenv(), folder));
        startReading();

        type("set /a 6*7*1000+42\r");

        assertTrue(shows("42042"), output::toString);
        shell.end();
        assertNothingIsLeft();
    }

    @Test
    void endingTwiceAndAfterTheEndIsHarmless() throws Exception {
        start(TerminalOptions.defaults());
        type("exit\r");
        shell.exit().get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        shell.end();
        shell.end();

        assertFalse(shell.alive());
        assertNothingIsLeft();
    }

    @Test
    void aFolderThatDoesNotExistIsReported() throws TerminalException {
        Path gone = folder.resolve("gone");
        ShellLaunch launch = ShellLaunch.plan(powerShell(), new TerminalOptions("", gone, Map.of(), ""),
                System.getenv(), folder);

        TerminalException failure = assertThrows(TerminalException.class, () -> ShellProcess.start(launch));

        assertEquals("The folder " + gone + " does not exist", failure.getMessage());
        assertFalse(failure.advice().isBlank());
        assertNothingIsLeft();
    }

    @Test
    void aFileThatIsNoProgramIsReported() throws Exception {
        Path text = Files.writeString(folder.resolve("notes.exe"), "not a program");
        ShellLaunch launch = ShellLaunch.plan(Shell.at(text), TerminalOptions.defaults(), System.getenv(), folder);

        TerminalException failure = assertThrows(TerminalException.class, () -> ShellProcess.start(launch));

        assertEquals(text + " could not be started", failure.getMessage());
        assertNothingIsLeft();
    }

    /** A ping of 127.0.0.1 in a hidden console of its own, a child of the shell but not in its console. */
    private ProcessHandle startDetachedPing() throws IOException {
        type("'DETACHED_' + (Start-Process -PassThru -WindowStyle Hidden -FilePath \"$env:SystemRoot\\System32\\PING.EXE\""
                + " -ArgumentList '-n','60','127.0.0.1').Id + '_PID'\r");
        assertTrue(TestComputer.within(PATIENCE, () -> DETACHED_PID.matcher(output).find()), output::toString);
        Matcher pid = DETACHED_PID.matcher(output);
        assertTrue(pid.find());
        return ProcessHandle.of(Long.parseLong(pid.group(1))).orElseThrow();
    }

    private void start(TerminalOptions options) throws TerminalException {
        shell = ShellProcess.start(ShellLaunch.plan(powerShell(), options, System.getenv(), folder));
        startReading();
    }

    private void startReading() {
        Thread reader = new Thread(this::read, "test-shell-output");
        reader.setDaemon(true);
        reader.start();
    }

    private static Shell powerShell() {
        return assertInstanceOf(Found.class, ShellLocator.ofThisComputer().locate("", "")).shell();
    }

    private void read() {
        char[] characters = new char[4096];
        try {
            for (int count = shell.connector().read(characters, 0, characters.length); count >= 0;
                 count = shell.connector().read(characters, 0, characters.length)) {
                output.append(characters, 0, count);
            }
        } catch (IOException endOfShell) {
            output.append("\n[output ended: ").append(endOfShell.getMessage()).append(']');
        }
    }

    private void type(String text) throws IOException {
        shell.connector().write(text);
    }

    private boolean shows(String text) {
        return TestComputer.within(PATIENCE, () -> output.indexOf(text) >= 0);
    }

    private void assertNothingIsLeft() {
        assertTrue(TestComputer.within(SOON, () -> TestComputer.startedSince(runningBefore).isEmpty()),
                () -> "left behind: " + TestComputer.startedSince(runningBefore));
    }
}
