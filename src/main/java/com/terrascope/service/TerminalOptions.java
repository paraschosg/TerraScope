package com.terrascope.service;

import java.nio.file.Path;
import java.util.Map;

/**
 * How to open a terminal.
 *
 * @param shell            path of the shell; blank = the shell from the settings, else Windows PowerShell
 * @param workingDirectory null = the user's home directory
 * @param environment      variables added to the inherited environment; PATH is appended to the
 *                         inherited search path; ComSpec, SystemRoot, windir, PATHEXT and
 *                         PSModulePath cannot be changed (open throws TerminalException)
 * @param title            tab title; blank = derived from the shell
 */
public record TerminalOptions(String shell, Path workingDirectory, Map<String, String> environment, String title) {

    public TerminalOptions {
        shell = shell == null ? "" : shell.trim();
        environment = environment == null ? Map.of() : Map.copyOf(environment);
        title = title == null ? "" : title.trim();
    }

    public static TerminalOptions defaults() {
        return new TerminalOptions("", null, Map.of(), "");
    }
}
