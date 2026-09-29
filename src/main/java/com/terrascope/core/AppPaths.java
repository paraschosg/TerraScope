package com.terrascope.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Where TerraScope keeps its files. Default is {@code %USERPROFILE%\.terrascope};
 * override with {@code -Dterrascope.home=C:\some\folder}. Directories are created on first use.
 */
public final class AppPaths {

    private final Path home;

    public AppPaths(Path home) {
        this.home = home.toAbsolutePath().normalize();
    }

    public static AppPaths fromSystem() {
        String override = System.getProperty("terrascope.home");
        Path home = (override != null && !override.isBlank())
                ? Path.of(override)
                : Path.of(System.getProperty("user.home"), ".terrascope");
        return new AppPaths(home);
    }

    public Path home() {
        return ensure(home);
    }

    /** The SQLite database file. */
    public Path database() {
        return home().resolve("terrascope.db");
    }

    /** Working files of running captures. Emptied when a capture session is closed. */
    public Path captures() {
        return ensure(home.resolve("captures"));
    }

    public Path exports() {
        return ensure(home.resolve("exports"));
    }

    public Path logs() {
        return ensure(home.resolve("logs"));
    }

    private static Path ensure(Path directory) {
        try {
            return Files.createDirectories(directory);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create " + directory, e);
        }
    }
}
