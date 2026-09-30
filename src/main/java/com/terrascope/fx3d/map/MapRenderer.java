package com.terrascope.fx3d.map;

import com.terrascope.fx3d.kit.LabelRequest;
import com.terrascope.fx3d.kit.SceneView;
import com.terrascope.model.capture.ProtocolFamily;

import java.util.List;

/**
 * Draws a map. {@link MapScene} decides what is shown; a renderer only knows how. There is one
 * for 3D and one for the view from above.
 */
public interface MapRenderer extends SceneView {

    /** Who hears what the user does; one listener, set once. */
    void listen(MapPointer pointer);

    /** True = the view reports hover, clicks, drags and the wheel; false = it lets the mouse through. */
    void setPointerEnabled(boolean enabled);

    void show(MapPicture picture);

    /** @param node the selected node of the picture shown, or null */
    void select(MapNode node);

    /** @param node the hovered node of the picture shown, or null */
    void hover(MapNode node);

    /** The labels wanted from now on; the renderer places them again whenever its view changes. */
    void label(List<LabelRequest> requests);

    /**
     * The pulses of this frame.
     *
     * @param positions x, y and z of each pulse
     * @param families  family of each pulse
     * @param count     number of pulses; 0 shows none
     */
    void pulses(double[] positions, ProtocolFamily[] families, int count);

    /**
     * The beacon ring on the ground.
     *
     * @param strength 1 = as it leaves the gateway, 0 = gone
     */
    void beacon(double x, double z, double radius, double strength);

    /** The camera has a new pose. */
    void cameraMoved();

    /** Width of the view in logical pixels; 0 before the first layout. */
    double width();

    /** Height of the view in logical pixels; 0 before the first layout. */
    double height();
}
