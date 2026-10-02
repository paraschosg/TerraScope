package com.terrascope.terminal;

import com.terrascope.service.TerminalOptions;
import com.terrascope.terminal.ShellSearch.Found;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A program that hosts Windows PowerShell behind a pseudo console, lets it start a ping of
 * 127.0.0.1 attached to its console and another one detached from it, prints the process ids
 * and waits to be killed. {@link HardKillTest} kills it.
 *
 * <p>Prints {@code PID <pid>} for every process it started, directly or not, then {@code READY}.
 * Ends by itself after the number of seconds given as the only argument.
 */
public final class ShellHostMain {

    private static final Pattern DETACHED_PID = Pattern.compile("DETACHED_(\\d+)_PID");

    private ShellHostMain() {
    }

    public static void main(String[] args) throws Exception {
        Duration life = Duration.ofSeconds(Long.parseLong(args[0]));
        TestComputer.keepFilesInTarget();
        Shell powerShell = ((Found) ShellLocator.ofThisComputer().locate("", "")).shell();
        ShellProcess shell = ShellProcess.start(ShellLaunch.plan(powerShell, TerminalOptions.defaults(),
                System.getenv(), Path.of(System.getProperty("user.home"))));
        StringBuffer output = new StringBuffer();
        Thread reader = new Thread(() -> read(shell, output), "shell-output");
        reader.setDaemon(true);
        reader.start();

        shell.connector().write("'DETACHED_' + (Start-Process -PassThru -WindowStyle Hidden -FilePath "
                + "\"$env:SystemRoot\\System32\\PING.EXE\" -ArgumentList '-n','60','127.0.0.1').Id + '_PID'\r");
        TestComputer.within(Duration.ofSeconds(30), () -> DETACHED_PID.matcher(output).find());
        Matcher detached = DETACHED_PID.matcher(output);
        if (detached.find()) {
            System.out.println("PID " + detached.group(1));
        }
        shell.connector().write("cmd.exe /c \"ping -n 60 127.0.0.1\"\r");
        ProcessHandle shellProcess = ProcessHandle.of(shell.pid()).orElseThrow();
        TestComputer.within(Duration.ofSeconds(30), () -> shellProcess.descendants().count() >= 3);
        ProcessHandle.current().descendants().forEach(process -> System.out.println("PID " + process.pid()));
        System.out.println("READY");
        System.out.flush();

        Thread.sleep(life.toMillis());
        shell.end();
    }

    private static void read(ShellProcess shell, StringBuffer output) {
        char[] characters = new char[4096];
        try {
            for (int count = shell.connector().read(characters, 0, characters.length); count >= 0;
                 count = shell.connector().read(characters, 0, characters.length)) {
                output.append(characters, 0, count);
            }
        } catch (IOException endOfShell) {
            output.append("[output ended]");
        }
    }
}
