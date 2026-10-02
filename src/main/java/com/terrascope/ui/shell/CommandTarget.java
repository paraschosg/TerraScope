package com.terrascope.ui.shell;

/**
 * Optional for a {@link View}: receives the window-wide shortcuts of {@link Command}. Called on the
 * JavaFX thread after the screen was shown.
 */
public interface CommandTarget {

    /** @return true when the screen did something with it (the key is then consumed) */
    boolean handle(Command command);
}
