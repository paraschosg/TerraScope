package com.terrascope.scan.nmap;

import com.terrascope.core.Threads;
import com.terrascope.scan.net.CommandRunner;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * One running nmap. Its XML output is parsed while it runs; a bounded copy of what it writes to
 * standard error is kept. Thread-safe.
 *
 * <p>The output is read on two daemon platform threads, because reads from a process block in
 * native code for as long as nmap is silent.
 */
public final class NmapProcess {

    /** How a run ended. */
    public enum Ending {
        COMPLETED,
        /** {@link #cancel()} was called. */
        CANCELLED,
        /** nmap refused because this user may not send raw packets. */
        NEEDS_PRIVILEGES,
        /** nmap did not understand its command line. */
        BAD_ARGUMENTS,
        /** nmap reported an error or ended with a failure code. */
        FAILED,
        /** The time limit was reached and nmap was ended. */
        TIMED_OUT
    }

    /**
     * @param exitCode       -1 when nmap did not exit by itself in time
     * @param outputComplete whether the XML document was complete
     * @param errorOutput    what nmap wrote to standard error, trimmed, at most 16 kB
     * @param errorMessage   the error nmap reported in its XML, or null
     */
    public record Outcome(Ending ending, int exitCode, boolean outputComplete, String errorOutput,
                          String errorMessage) {
    }

    private static final int MAX_ERROR_OUTPUT_CHARS = 16 * 1024;
    private static final Duration EXIT_GRACE = Duration.ofSeconds(10);
    private static final ThreadFactory READERS = Threads.daemon("terrascope-nmap-");

    private final Process process;
    private final CompletableFuture<Outcome> outcome = new CompletableFuture<>();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicBoolean timedOut = new AtomicBoolean();
    private final StringBuilder errorOutput = new StringBuilder();
    private volatile String reportedError;

    private NmapProcess(Process process) {
        this.process = process;
    }

    /**
     * Starts nmap with an argument list, never through a shell.
     *
     * @param command the complete list from {@link NmapCommand#build}
     * @param sink    receives the events on a reader thread, in document order
     * @throws IOException when the program cannot be started
     */
    public static NmapProcess start(List<String> command, NmapXmlStreamParser parser, Consumer<NmapEvent> sink)
            throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(false);
        builder.environment().remove("NMAPDIR");
        builder.environment().remove("NMAP_ARGS");
        NmapProcess nmap = new NmapProcess(builder.start());
        nmap.process.getOutputStream().close();
        Thread errorReader = READERS.newThread(nmap::readErrorOutput);
        errorReader.start();
        READERS.newThread(() -> nmap.readOutput(parser, sink, errorReader)).start();
        return nmap;
    }

    /**
     * Ends nmap and everything it started. Windows has no gentle way to do that for a process
     * without a console, so the XML simply stops and the parser reports it as cut off.
     */
    public void cancel() {
        if (cancelled.compareAndSet(false, true)) {
            CommandRunner.endTree(process);
        }
    }

    /** Waits for the end of the run; ends nmap when it takes longer than {@code limit}. */
    public Outcome await(Duration limit) throws InterruptedException {
        try {
            return outcome.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            timedOut.set(true);
            CommandRunner.endTree(process);
            return awaitAfterEnding();
        } catch (ExecutionException e) {
            return new Outcome(Ending.FAILED, -1, false, String.valueOf(e.getCause()), null);
        }
    }

    private Outcome awaitAfterEnding() throws InterruptedException {
        try {
            return outcome.get(EXIT_GRACE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException e) {
            return new Outcome(Ending.TIMED_OUT, -1, false, "", null);
        }
    }

    public boolean isAlive() {
        return process.isAlive();
    }

    private void readErrorOutput() {
        try (InputStream in = process.getErrorStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                synchronized (errorOutput) {
                    if (errorOutput.length() < MAX_ERROR_OUTPUT_CHARS) {
                        errorOutput.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
                    }
                }
            }
        } catch (IOException e) {
            // nmap was ended; what was read so far is kept.
        }
    }

    private void readOutput(NmapXmlStreamParser parser, Consumer<NmapEvent> sink, Thread errorReader) {
        boolean complete = false;
        try (InputStream in = process.getInputStream()) {
            complete = parser.parse(in, event -> {
                if (event instanceof NmapEvent.RunFinished finished && finished.failed()) {
                    reportedError = finished.errorMessage() == null ? "" : finished.errorMessage();
                }
                sink.accept(event);
            });
        } catch (IOException | RuntimeException e) {
            // The stream was closed by ending nmap, or the sink failed; the run is over either way.
        }
        int exitCode = -1;
        try {
            if (process.waitFor(EXIT_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
                exitCode = process.exitValue();
            } else {
                CommandRunner.endTree(process);
            }
            errorReader.join(2_000);
        } catch (InterruptedException e) {
            CommandRunner.endTree(process);
            Thread.currentThread().interrupt();
        }
        String errors;
        synchronized (errorOutput) {
            errors = errorOutput.toString().trim();
        }
        Ending ending = classify(exitCode, errors, cancelled.get(), timedOut.get(), reportedError != null);
        outcome.complete(new Outcome(ending, exitCode, complete, errors, reportedError));
    }

    /**
     * Decides from the exit code, the error output and the XML together. nmap's messages are not
     * translated: they read the same whatever the display language of Windows is.
     */
    static Ending classify(int exitCode, String errorOutput, boolean cancelled, boolean timedOut,
                           boolean errorInOutput) {
        if (timedOut) {
            return Ending.TIMED_OUT;
        }
        if (cancelled) {
            return Ending.CANCELLED;
        }
        String errors = errorOutput.toLowerCase(Locale.ROOT);
        if (errors.contains("requires root privileges") || errors.contains("requires npcap")
                || errors.contains("npcap, which was not detected") || errors.contains("only works if you are root")) {
            return Ending.NEEDS_PRIVILEGES;
        }
        if (errors.contains("unrecognized option") || errors.contains("illegal option")
                || errors.contains("requires an argument") || errors.contains("see the output of nmap -h")) {
            return Ending.BAD_ARGUMENTS;
        }
        return exitCode != 0 || errorInOutput ? Ending.FAILED : Ending.COMPLETED;
    }
}
