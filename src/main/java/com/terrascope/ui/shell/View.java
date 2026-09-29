package com.terrascope.ui.shell;

import javafx.scene.Node;

/**
 * A screen. Created once per signed-in session, on the JavaFX thread, with a public constructor
 * taking a {@link UiContext}. All methods are called on the JavaFX thread.
 */
public interface View {

    /** One of {@link ViewIds}. */
    String id();

    String title();

    /** The screen's content; always the same node. Fills the space it is given. */
    Node node();

    /** The screen became visible: load data, start timers and animations. */
    default void onShown() {
    }

    /** The screen was hidden: pause animations and polling. Running scans and captures continue. */
    default void onHidden() {
    }

    /** Called after {@link #onShown()} when navigation carried a request. Ignore what does not apply. */
    default void accept(NavRequest request) {
    }

    /** The user signed out or the app closes: stop everything and release resources. */
    default void dispose() {
    }
}
