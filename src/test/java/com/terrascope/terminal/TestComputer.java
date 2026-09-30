package com.terrascope.terminal;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/** What the tests of the terminal need from the computer they run on. */
final class TestComputer {

    private TestComputer() {
    }

    /**
     * Keeps the files of the app out of the user's profile: unless the build says otherwise,
     * TerraScope's home is a folder under {@code target}. Call before the first shell starts.
     */
    static void keepFilesInTarget() {
        if (System.getProperty("terrascope.home") == null) {
            System.setProperty("terrascope.home",
                    Path.of("target", "terminal-test-home").toAbsolutePath().toString());
        }
    }

    /** The processes this JVM has started, directly or not, that are running now. */
    static Set<Long> startedProcesses() {
        return ProcessHandle.current().descendants()
                .filter(ProcessHandle::isAlive)
                .map(ProcessHandle::pid)
                .collect(Collectors.toSet());
    }

    /** The processes running now that were not running {@code before}, with their program. */
    static List<String> startedSince(Set<Long> before) {
        return ProcessHandle.current().descendants()
                .filter(ProcessHandle::isAlive)
                .filter(process -> !before.contains(process.pid()))
                .map(process -> process.pid() + " " + process.info().command().orElse("?"))
                .toList();
    }

    /**
     * Starts {@code main} in a JVM of its own with the class path of this one, native access
     * enabled and TerraScope's home under {@code target}. Output and errors are merged.
     */
    static Process startJava(Class<?> main, String... arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(),
                "--enable-native-access=ALL-UNNAMED",
                "-Dterrascope.home=" + Path.of("target", "terminal-test-home").toAbsolutePath(),
                "-cp", System.getProperty("java.class.path"),
                main.getName()));
        command.addAll(List.of(arguments));
        return new ProcessBuilder(command).redirectErrorStream(true).start();
    }

    /** Polls until the condition holds. */
    static boolean within(Duration patience, BooleanSupplier condition) {
        long deadline = System.nanoTime() + patience.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return condition.getAsBoolean();
    }
}
