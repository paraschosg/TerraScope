package com.terrascope.terminal;

import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.windows.conpty.WinConPtyProcess;
import com.terrascope.core.AppPaths;
import com.terrascope.service.TerminalException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A shell running behind a Windows pseudo console (ConPTY).
 *
 * <p>Starting and ending block and belong on a background thread. Nothing here touches JavaFX or
 * Swing, so a shell can be driven without any window.
 */
final class ShellProcess {

    static final int INITIAL_COLUMNS = 120;
    static final int INITIAL_ROWS = 30;

    private static final Duration PATIENCE_WHEN_ENDING = Duration.ofSeconds(3);
    private static final Set<String> CONSOLE_HOSTS = Set.of("OpenConsole.exe", "conhost.exe");
    private static final Object ONE_START_AT_A_TIME = new Object();

    private final PtyProcess process;
    private final Optional<ProcessHandle> handle;
    private final Optional<ProcessJob> job;
    private final PtyTtyConnector connector;

    private ShellProcess(PtyProcess process, ShellLaunch launch) {
        this.process = process;
        this.handle = ProcessHandle.of(process.pid());
        this.job = ProcessJob.containing(process.pid());
        this.connector = new PtyTtyConnector(process, launch.shell().commandLine(), launch.shell().program());
    }

    /**
     * Starts the shell from its argument list. Blocks while Windows creates the process.
     *
     * @throws TerminalException when the folder does not exist, the pseudo console cannot be
     *                           created or Windows refuses to start the program
     */
    static ShellProcess start(ShellLaunch launch) throws TerminalException {
        if (!Files.isDirectory(launch.workingDirectory())) {
            throw new TerminalException("The folder " + launch.workingDirectory() + " does not exist",
                    "Open the terminal in a folder that exists.");
        }
        synchronized (ONE_START_AT_A_TIME) {
            keepNativeFilesInOnePlace();
            WindowsConsole.letChildrenReceiveCtrlC();
            Set<Long> hostsBefore = consoleHosts().map(ProcessHandle::pid).collect(Collectors.toSet());
            PtyProcess process;
            try {
                process = new PtyProcessBuilder(launch.shell().commandLine().toArray(String[]::new))
                        .setDirectory(launch.workingDirectory().toString())
                        .setEnvironment(launch.environment())
                        .setInitialColumns(INITIAL_COLUMNS)
                        .setInitialRows(INITIAL_ROWS)
                        .setConsole(false)
                        .setUseWinConPty(true)
                        .start();
            } catch (IOException | RuntimeException | LinkageError e) {
                consoleHosts().filter(host -> !hostsBefore.contains(host.pid()))
                        .forEach(ProcessHandle::destroyForcibly);
                throw new TerminalException(launch.shell().executable() + " could not be started",
                        "Check the shell path in Settings, Engines.", e);
            }
            if (!(process instanceof WinConPtyProcess)) {
                process.destroyForcibly();
                throw new TerminalException("Windows offered no pseudo console for the terminal",
                        "The terminal needs Windows 10 version 1809 or newer.");
            }
            return new ShellProcess(process, launch);
        }
    }

    /**
     * The console hosts this process has started. pty4j creates the pseudo console, and with it
     * a console host, before it asks Windows for the shell, and leaves the host running when
     * Windows refuses. Because shells are started one at a time, a host that appeared during a
     * failed start belongs to that start.
     */
    private static Stream<ProcessHandle> consoleHosts() {
        return ProcessHandle.current().children().filter(child -> child.info().command()
                .map(command -> Path.of(command).getFileName().toString())
                .filter(CONSOLE_HOSTS::contains)
                .isPresent());
    }

    /**
     * pty4j unpacks its pseudo console files into a new temporary folder on every start of the
     * app unless it is given a fixed one, where it reuses files whose checksum still matches.
     */
    private static void keepNativeFilesInOnePlace() throws TerminalException {
        if (System.getProperty("pty4j.tmpdir") != null
                || System.getProperty("pty4j.preferred.native.folder") != null) {
            return;
        }
        try {
            Path folder = AppPaths.fromSystem().home().resolve("native");
            Files.createDirectories(folder);
            System.setProperty("pty4j.tmpdir", folder.toString());
        } catch (IOException | UncheckedIOException e) {
            throw new TerminalException("The terminal could not prepare its files",
                    "Check that TerraScope may write to its folder in your user profile.", e);
        }
    }

    PtyTtyConnector connector() {
        return connector;
    }

    long pid() {
        return process.pid();
    }

    boolean alive() {
        return process.isAlive();
    }

    /** Completes with the exit code once the shell has ended, however it ended. */
    CompletableFuture<Integer> exit() {
        return process.onExit().thenApply(Process::exitValue);
    }

    /**
     * Ends the shell and what it started, and waits until the shell is gone. Closing the pseudo
     * console afterwards ends the console host and whatever is still attached to it. Also ends
     * what a shell that has ended by itself left running, e.g. a program started with
     * {@code Start-Process}. Harmless when called again.
     *
     * <p>Processes that outlive the JVM are prevented by the job ({@link ProcessJob}); where
     * Windows refused the job, the descendants of the running shell are ended one by one.
     */
    void end() {
        job.ifPresentOrElse(ProcessJob::terminate, this::endOneByOne);
        try {
            if (!process.waitFor(PATIENCE_WHEN_ENDING.toMillis(), TimeUnit.MILLISECONDS)) {
                endOneByOne();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            job.ifPresent(ProcessJob::close);
        }
    }

    private void endOneByOne() {
        if (process.isAlive()) {
            handle.map(shell -> shell.descendants().toList()).orElse(List.of())
                    .forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
    }

    /** True when the shell and what it starts are in a job that ends them with this JVM. */
    boolean contained() {
        return job.isPresent();
    }
}
