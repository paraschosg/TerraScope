package com.terrascope.scan.nmap;

import com.terrascope.scan.Fixtures;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * Stands in for nmap.exe in the engine tests: prints a recorded XML output and error output and
 * exits with a given code. It sends nothing anywhere and always ends by itself.
 *
 * <p>Arguments: the XML fixture ("-" for none, "garbage" for text that is no XML), the error
 * output fixture ("-" for none, "flood" for a megabyte of it), the exit code, and how many
 * milliseconds to pause before the first {@code <host>} element (at most 30 seconds).
 */
public final class FakeNmap {

    private FakeNmap() {
    }

    public static void main(String[] args) throws Exception {
        String xml = switch (args[0]) {
            case "-" -> "";
            case "garbage" -> "Starting Nmap 7.99 ( https://nmap.org )\nsomething went wrong\n";
            default -> Fixtures.utf8(args[0]);
        };
        String errors = switch (args[1]) {
            case "-" -> "";
            case "flood" -> ("\u001b[31mnoise " + "x".repeat(1_000) + "\n").repeat(1_000);
            default -> Fixtures.utf8(args[1]);
        };
        int exitCode = Integer.parseInt(args[2]);
        long pause = Math.min(30_000, Long.parseLong(args[3]));
        PrintStream out = new PrintStream(System.out, false, StandardCharsets.UTF_8);
        int host = xml.indexOf("<host");
        if (pause > 0 && host > 0) {
            out.print(xml.substring(0, host));
            out.flush();
            Thread.sleep(pause);
            out.print(xml.substring(host));
        } else {
            out.print(xml);
        }
        out.flush();
        System.err.print(errors);
        System.err.flush();
        System.exit(exitCode);
    }
}
