package com.terrascope.service;

import javafx.scene.Node;

import java.util.function.IntConsumer;

/**
 * One embedded terminal. Unlike other services this is a UI component: {@link #node()},
 * {@link #requestFocus()} and {@link #dispose()} are called on the JavaFX thread.
 */
public interface TerminalSession {

    /** Unique across runs of the app and across accounts: a random UUID. */
    String id();

    String title();

    /** The terminal, resizable to any size. Always the same node. */
    Node node();

    /**
     * Types text into the shell as if the user had typed it. End with {@code "\r"} to submit.
     * Text sent before the shell is ready is kept and typed once it is. May be called from any thread.
     */
    void sendText(String text);

    void requestFocus();

    /** True while the shell process runs. */
    boolean alive();

    /**
     * Called once on the JavaFX thread with the exit code when the shell ends; -1 when the shell
     * could not start. Not called when the terminal is disposed while its shell runs (also at
     * sign-out): screens close their tabs on {@code SignedOut} themselves.
     */
    void onExit(IntConsumer handler);

    /** Ends the shell and everything it started, and releases the terminal. Idempotent. */
    void dispose();
}
