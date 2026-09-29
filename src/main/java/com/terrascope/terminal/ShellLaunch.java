package com.terrascope.terminal;

import com.terrascope.service.TerminalException;
import com.terrascope.service.TerminalOptions;

import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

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
     * Combines the options of one terminal with what the app inherited. Touches no file.
     *
     * @param inherited the environment of this process
     * @param home      the user's home directory, used when the options name no folder
     * @throws TerminalException when the options carry an environment variable Windows cannot hold
     */
    static ShellLaunch plan(Shell shell, TerminalOptions options, Map<String, String> inherited, Path home)
            throws TerminalException {
        Map<String, String> environment = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        environment.putAll(inherited);
        environment.put("TERM", TERM);
        for (Map.Entry<String, String> variable : options.environment().entrySet()) {
            requireStorable(variable.getKey(), variable.getValue());
            environment.put(variable.getKey(), variable.getValue());
        }
        Path folder = options.workingDirectory() == null ? home : options.workingDirectory();
        String title = options.title().isBlank() ? shell.name() : options.title();
        return new ShellLaunch(shell, folder.toAbsolutePath().normalize(),
                Collections.unmodifiableMap(environment), title);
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
