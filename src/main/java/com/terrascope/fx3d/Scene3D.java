package com.terrascope.fx3d;

import javafx.scene.Node;

/**
 * A self-contained 3D visual. Created and used on the JavaFX thread. Scenes start paused.
 * When 3D is not available on this computer a scene shows its 2D alternative by itself.
 */
public interface Scene3D {

    /** The visual; always the same node. Resizable to any size. */
    Node node();

    /** Starts idle motion and animation. */
    void play();

    /** Stops all timers; the scene keeps showing its last frame. */
    void pause();

    /** True = no idle motion and no animated transitions; state changes apply instantly. */
    void setReducedMotion(boolean reduced);

    /** Stops everything and releases resources. The scene cannot be used afterwards. */
    void dispose();
}
