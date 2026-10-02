package com.terrascope.terminal;

import com.terrascope.service.TerminalException;
import com.terrascope.service.TerminalOptions;

import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Everything needed to start a shell.
 *
 * @param shell            the program and its arguments
 * @param workingDirectory absolute path of the folder the shell starts in
 * @param environment      the complete environment of the shell, names compared without regard to
 *                         case as Windows does
 * @param title            tab title
 */
record ShellLaunch(Shell shell, Path workingDirectory, Map<String, String> environment, String title) {

    /** Tells programs in the shell that the terminal understands xterm sequences and 256 colours. */
    static final String TERM = "xterm-256color";

    /**
     * Variables that decide which program Windows or PowerShell runs for a name. The options of
     * a terminal cannot replace them, so that a command typed in the terminal runs the program
     * it runs everywhere else.
     */
    static final Set<String> DECIDE_WHAT_RUNS = Set.of("ComSpec", "SystemRoot", "windir", "PATHEXT", "PSModulePath");

    private static final String PATH = "Path";

    /**
     * Combines the options of one terminal with what the app inherited. Touches no file.
     *
     * <p>Variables of the options are added to the inherited ones and replace them, names
     * compared without regard to case. Two exceptions: folders given as {@code PATH} are
     * appended to the inherited search path, behind the folders of Windows, and the variables of
     * {@link #DECIDE_WHAT_RUNS} are refused.
     *
     * @param inherited the environment of this process
     * @param home      the user's home directory, used when the options name no folder
     * @throws TerminalException when the options carry an environment variable Windows cannot
     *                           hold or one of {@link #DECIDE_WHAT_RUNS}
     */
    static ShellLaunch plan(Shell shell, TerminalOptions options, Map<String, String> inherited, Path home)
            throws TerminalException {
        Map<String, String> environment = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        environment.putAll(inherited);
        environment.put("TERM", TERM);
        for (Map.Entry<String, String> variable : options.environment().entrySet()) {
            requireStorable(variable.getKey(), variable.getValue());
            requireReplaceable(variable.getKey());
            if (variable.getKey().equalsIgnoreCase(PATH)) {
                environment.merge(PATH, variable.getValue(), ShellLaunch::appendFolders);
            } else {
                environment.put(variable.getKey(), variable.getValue());
            }
        }
        Path folder = options.workingDirectory() == null ? home : options.workingDirectory();
        String title = options.title().isBlank() ? shell.name() : options.title();
        return new ShellLaunch(shell, folder.toAbsolutePath().normalize(),
                Collections.unmodifiableMap(environment), title);
    }

    private static void requireReplaceable(String name) throws TerminalException {
        if (DECIDE_WHAT_RUNS.stream().anyMatch(name::equalsIgnoreCase)) {
            throw new TerminalException("The terminal does not change the environment variable \"" + name + "\"",
                    "It decides which program runs for a command; start programs by their full path instead.");
        }
    }

    /** The folders of {@code searchPath}, then those of {@code added} it does not have yet. */
    private static String appendFolders(String searchPath, String added) {
        Set<String> known = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        StringJoiner folders = new StringJoiner(";");
        for (String folder : (searchPath + ";" + added).split(";")) {
            String trimmed = folder.strip();
            if (!trimmed.isEmpty() && known.add(trimmed)) {
                folders.add(trimmed);
            }
        }
        return folders.toString();
    }

    private static void requireStorable(String name, String value) throws TerminalException {
        if (name.isBlank() || name.indexOf('=') >= 0 || name.indexOf('\0') >= 0) {
            throw new TerminalException("The terminal cannot set the environment variable \"" + name + "\"",
                    "A variable name must not be empty and must not contain \"=\".");
        }
        if (value.indexOf('\0') >= 0) {
            throw new TerminalException("The terminal cannot set the environment variable \"" + name + "\"",
                    "Its value contains a character that Windows does not accept.");
        }
    }
}
