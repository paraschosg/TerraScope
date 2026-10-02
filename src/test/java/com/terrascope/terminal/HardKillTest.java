package com.terrascope.terminal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A JVM that is killed while its shell runs leaves nothing behind: not the shell, not the console
 * host, not what runs in the shell's console, and not what the shell started outside of it.
 */
@EnabledOnOs(OS.WINDOWS)
@Timeout(value = 90, unit = TimeUnit.SECONDS)
class HardKillTest {

    private static final Duration AFTER_THE_KILL = Duration.ofSeconds(10);

    @Test
    void killingTheJvmEndsEverythingItsShellStarted() throws Exception {
        Process host = TestComputer.startJava(ShellHostMain.class, "45");
        List<ProcessHandle> started = new ArrayList<>();
        StringBuilder printed = new StringBuilder();
        try (BufferedReader lines = new BufferedReader(
                new InputStreamReader(host.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line = lines.readLine(); line != null && !line.equals("READY"); line = lines.readLine()) {
                printed.append(line).append('\n');
                if (line.startsWith("PID ")) {
                    ProcessHandle.of(Long.parseLong(line.substring(4))).ifPresent(started::add);
                }
            }
            assertTrue(started.size() >= 5, () -> "expected shell, console host, cmd, two pings: " + printed);

            host.destroyForcibly();
            assertTrue(host.waitFor(AFTER_THE_KILL.toSeconds(), TimeUnit.SECONDS));

            assertTrue(TestComputer.within(AFTER_THE_KILL, () -> started.stream().noneMatch(ProcessHandle::isAlive)),
                    () -> "left behind: " + describe(started));
        } finally {
            host.destroyForcibly();
            started.forEach(ProcessHandle::destroyForcibly);
        }
    }

    private static List<String> describe(List<ProcessHandle> processes) {
        return processes.stream().filter(ProcessHandle::isAlive)
                .map(process -> process.pid() + " " + process.info().command().orElse("?"))
                .toList();
    }
}
