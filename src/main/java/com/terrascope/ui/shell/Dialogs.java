package com.terrascope.ui.shell;

import com.terrascope.core.Subscription;
import javafx.scene.Node;

/** In-scene modal dialogs over the whole window. Call on the JavaFX thread. */
public interface Dialogs {

    /**
     * Shows {@code content} (a {@code ts-dialog}) centred over the scrim and traps focus inside it.
     *
     * @param closeOnEscape true = Esc and a click on the scrim dismiss it
     * @return closing the handle dismisses the dialog and restores focus; closing twice is harmless
     */
    Subscription show(Node content, boolean closeOnEscape);
}
