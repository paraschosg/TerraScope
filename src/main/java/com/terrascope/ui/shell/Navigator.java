package com.terrascope.ui.shell;

/** Moves between screens. Call on the JavaFX thread. */
public interface Navigator {

    /** @param viewId one of {@link ViewIds} */
    void show(String viewId);

    /** Shows the screen and hands it the request. */
    void show(String viewId, NavRequest request);

    String current();
}
