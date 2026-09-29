package com.terrascope.scan.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs a short-lived Windows command with an argument list (never a shell string), closed
 * standard input, drained output and a hard time limit. When the limit is reached the process and
 * everything it started are ended.
 */
public final class CommandRunner {

    /** @param exitCode -1 when the command did not finish in time */
    public record Result(int exitCode, String output, String errors, boolean timedOut) {

        public boolean succeeded() {
            return !timedOut && exitCode == 0;
        }
    }

    private CommandRunner() {
    }

    /** The full path of a program in {@code System32}, so that nothing else can be picked up from the path. */
    public static String system32(String relativePath) {
        String root = System.getenv().getOrDefault("SystemRoot", "C:\\Windows");
        return Path.of(root, "System32").resolve(relativePath).toString();
    }

    public static Result run(List<String> command, Duration limit, Charset charset) throws IOException {
        Process process = new ProcessBuilder(command).redirectErrorStream(false).start();
        process.getOutputStream().close();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        Thread outputReader = Thread.ofVirtual().start(() -> drain(process.getInputStream(), output));
        Thread errorReader = Thread.ofVirtual().start(() -> drain(process.getErrorStream(), errors));
        boolean finished = false;
        try {
            finished = process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                endTree(process);
            }
            outputReader.join(2_000);
            errorReader.join(2_000);
        } catch (InterruptedException e) {
            endTree(process);
            Thread.currentThread().interrupt();
        }
        synchronized (output) {
            synchronized (errors) {
                return new Result(finished ? process.exitValue() : -1, output.toString(charset),
                        errors.toString(charset), !finished);
            }
        }
    }

    /** Ends what the process started, then the process. On Windows every way of ending is forcible. */
    public static void endTree(Process process) {
        process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private static void drain(InputStream stream, ByteArrayOutputStream sink) {
        try (stream) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = stream.read(buffer)) >= 0) {
                synchronized (sink) {
                    sink.write(buffer, 0, read);
                }
            }
        } catch (IOException e) {
            // The process was ended; what was read so far is the result.
        }
    }
}
