package com.terrascope.terminal;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A shell program to run in a terminal.
 *
 * @param executable absolute path of the program
 * @param arguments  arguments the terminal always passes, never user text
 * @param name       what to call it in a tab title, e.g. "PowerShell"
 */
record Shell(Path executable, List<String> arguments, String name) {

    Shell {
        arguments = List.copyOf(arguments);
    }

    /** The shell at {@code executable}, with the arguments and the name that fit its file name. */
    static Shell at(Path executable) {
        String program = programName(executable);
        return switch (program) {
            case "powershell", "pwsh" -> new Shell(executable, List.of("-NoLogo"), "PowerShell");
            case "cmd" -> new Shell(executable, List.of(), "Command Prompt");
            default -> new Shell(executable, List.of(), program);
        };
    }

    /** The executable followed by its arguments, ready to be started as an argument list. */
    List<String> commandLine() {
        List<String> commandLine = new ArrayList<>();
        commandLine.add(executable.toString());
        commandLine.addAll(arguments);
        return List.copyOf(commandLine);
    }

    /** File name in lower case without ".exe", e.g. "powershell". */
    String program() {
        return programName(executable);
    }

    private static String programName(Path executable) {
        String fileName = executable.getFileName().toString().toLowerCase(Locale.ROOT);
        return fileName.endsWith(".exe") ? fileName.substring(0, fileName.length() - ".exe".length()) : fileName;
    }
}
