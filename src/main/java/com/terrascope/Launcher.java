package com.terrascope;

import javafx.application.Application;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Plain entry point: starts the JavaFX application. A classpath app must not use an
 * {@code Application} subclass as its main class. When the window has closed and
 * {@link App#stop()} has released everything, the JVM is ended here, so that a stray non-daemon
 * thread (Swing, a library) can never keep a closed app alive.
 *
 * <p>System properties: {@code terrascope.demo=true} runs on sample data;
 * {@code terrascope.demo.signedIn=true} additionally signs in the sample user;
 * {@code terrascope.exitAfter=<seconds>} closes the window by itself (scripts, smoke tests);
 * {@code terrascope.home=<folder>} moves the data folder.
 *
 * <p>The portable build (USB stick, see {@code tools/portable.ps1}) points {@code terrascope.home},
 * {@code java.io.tmpdir} and {@code javafx.cachedir} at a {@code data} folder next to the program, so
 * nothing is written to the computer it runs on; the temporary folder is created here when missing,
 * because libraries that unpack native code there need it to exist.
 */
public final class Launcher {

    private Launcher() {
    }

    public static void main(String[] args) {
        ensureTemporaryFolder();
        Application.launch(App.class, args);
        System.exit(0);
    }

    private static void ensureTemporaryFolder() {
        String temporary = System.getProperty("java.io.tmpdir");
        if (temporary == null || temporary.isBlank()) {
            return;
        }
        try {
            Files.createDirectories(Path.of(temporary));
        } catch (IOException | RuntimeException e) {
            // The default temporary folder always exists; a portable one on a read-only stick cannot be helped.
        }
    }
}
