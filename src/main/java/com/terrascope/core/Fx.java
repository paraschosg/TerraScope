package com.terrascope.core;

import javafx.application.Platform;

import java.util.function.Consumer;

/** Hops to the JavaFX Application Thread. */
public final class Fx {

    private Fx() {
    }

    /** Runs now when already on the JavaFX thread, otherwise queues it. */
    public static void run(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            Platform.runLater(action);
        }
    }

    /** Always queues, even when called on the JavaFX thread. */
    public static void later(Runnable action) {
        Platform.runLater(action);
    }

    /** Wraps a handler so that it always runs on the JavaFX thread; use for listeners and events. */
    public static <T> Consumer<T> on(Consumer<? super T> handler) {
        return value -> run(() -> handler.accept(value));
    }

    public static void requireFxThread() {
        if (!Platform.isFxApplicationThread()) {
            throw new IllegalStateException("Must run on the JavaFX thread, was " + Thread.currentThread().getName());
        }
    }

    /** Guards blocking work: throws when called on the JavaFX thread. */
    public static void requireBackgroundThread() {
        if (Platform.isFxApplicationThread()) {
            throw new IllegalStateException("Blocking work must not run on the JavaFX thread");
        }
    }
}
