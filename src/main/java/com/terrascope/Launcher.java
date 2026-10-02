package com.terrascope;

import javafx.application.Application;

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
 */
public final class Launcher {

    private Launcher() {
    }

    public static void main(String[] args) {
        Application.launch(App.class, args);
        System.exit(0);
    }
}
