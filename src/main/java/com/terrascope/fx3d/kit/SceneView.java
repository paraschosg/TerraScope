package com.terrascope.fx3d.kit;

import javafx.scene.layout.Region;

/** The part of a scene that is on screen, in 3D or in 2D. */
public interface SceneView {

    /** What goes on screen; always the same region, resizable to any size. */
    Region content();

    /** See {@link SubScenePane#setRenderScale}. */
    void setRenderScale(double scale);

    /** Removes handlers and lets go of everything the view holds. */
    void dispose();
}
