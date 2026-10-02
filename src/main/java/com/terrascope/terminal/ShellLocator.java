package com.terrascope.terminal;

import com.terrascope.terminal.ShellSearch.Found;
import com.terrascope.terminal.ShellSearch.Missing;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.function.UnaryOperator;

/**
 * Decides which shell a terminal runs: the one asked for, else the one from the settings, else
 * Windows PowerShell.
 *
 * <p>A shell is only ever addressed by its full path. Windows PowerShell is looked up under
 * {@code %SystemRoot%}, never through {@code PATH}, so that a program named powershell.exe in
 * some other folder cannot take its place. A path that was asked for and does not lead to a file
 * is reported; it is never silently replaced by another shell.
 *
 * <p>{@link #locate} reads file attributes and therefore may block on a slow drive.
 */
final class ShellLocator {

    private static final String WHERE_TO_SET = "Settings, Engines";

    private final UnaryOperator<String> environment;

    /** @param environment returns the value of an environment variable, or null when it is not set */
    ShellLocator(UnaryOperator<String> environment) {
        this.environment = environment;
    }

    static ShellLocator ofThisComputer() {
        return new ShellLocator(System::getenv);
    }

    /**
     * @param requested  shell path from the terminal options; blank = not given
     * @param configured shell path from the settings; blank = not given
     */
    ShellSearch locate(String requested, String configured) {
        if (!requested.isBlank()) {
            return atPath(requested.trim());
        }
        if (!configured.isBlank()) {
            return atPath(configured.trim());
        }
        return windowsPowerShell();
    }

    private ShellSearch atPath(String text) {
        Path path;
        try {
            path = Path.of(text);
        } catch (InvalidPathException e) {
            return new Missing("The shell path is not valid",
                    "\"" + text + "\" cannot be read as a path.",
                    "Correct the shell path in " + WHERE_TO_SET + ", or clear it to use Windows PowerShell.");
        }
        if (!path.isAbsolute()) {
            return new Missing("The shell path is not a full path",
                    "\"" + text + "\" does not say in which folder the shell is.",
                    "Enter the full path of the shell in " + WHERE_TO_SET + ", or clear it to use Windows PowerShell.");
        }
        Path normalized = path.normalize();
        if (!Files.isRegularFile(normalized)) {
            return new Missing("The shell was not found",
                    "There is no file " + normalized + ".",
                    "Correct the shell path in " + WHERE_TO_SET + ", or clear it to use Windows PowerShell.");
        }
        return new Found(Shell.at(normalized));
    }

    private ShellSearch windowsPowerShell() {
        String systemRoot = systemRoot();
        if (systemRoot.isBlank()) {
            return new Missing("PowerShell was not found",
                    "This computer does not say where Windows is installed.",
                    "Set the path of a shell in " + WHERE_TO_SET + ".");
        }
        Path windows;
        try {
            windows = Path.of(systemRoot);
        } catch (InvalidPathException e) {
            windows = Path.of("");
        }
        if (!windows.isAbsolute()) {
            return new Missing("PowerShell was not found",
                    "The Windows folder \"" + systemRoot + "\" is not a full path.",
                    "Set the path of a shell in " + WHERE_TO_SET + ".");
        }
        Path powerShell = windows.resolve(Path.of("System32", "WindowsPowerShell", "v1.0", "powershell.exe"))
                .normalize();
        if (!Files.isRegularFile(powerShell)) {
            return new Missing("PowerShell was not found",
                    "TerraScope looked for " + powerShell + ".",
                    "Set the path of a shell in " + WHERE_TO_SET + ".");
        }
        return new Found(Shell.at(powerShell));
    }

    private String systemRoot() {
        String systemRoot = environment.apply("SystemRoot");
        if (systemRoot == null || systemRoot.isBlank()) {
            systemRoot = environment.apply("windir");
        }
        return systemRoot == null ? "" : systemRoot.trim();
    }
}
