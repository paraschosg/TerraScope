package com.terrascope.fx3d.radar;

import com.terrascope.fx3d.kit.Motion;
import com.terrascope.fx3d.kit.SceneView;

/** Draws the scan radar, in 3D or from above. */
public interface RadarView extends SceneView {

    /** What the user does on the radar. Called on the JavaFX thread. */
    interface Pointer {

        /** @param blipKey the blip under the pointer, or null */
        void hovered(String blipKey);

        /** @param blipKey the blip clicked, or null for a click beside every blip */
        void clicked(String blipKey);
    }

    /** One listener, set once. */
    void listen(Pointer pointer);

    /**
     * Brings the picture up to date. Cheap when nothing changed: shapes are rebuilt only when the
     * model's version or the hovered blip changed; the sweep, growing blips and ripples follow the time.
     *
     * @param hoveredKey the blip under the pointer, or null
     */
    void draw(RadarModel model, double time, Motion motion, String hoveredKey);

    /** True while something on the picture still changes with time alone. */
    boolean animating(RadarModel model, double time, Motion motion);
}
